package io.bluetape4k.exposed.r2dbc.lettuce.map

import io.bluetape4k.logging.coroutines.KLoggingChannel
import io.bluetape4k.logging.error
import io.bluetape4k.logging.warn
import io.bluetape4k.redis.lettuce.map.LettuceCacheConfig
import io.bluetape4k.redis.lettuce.map.SuspendedMapLoader
import io.bluetape4k.redis.lettuce.map.SuspendedMapWriter
import io.bluetape4k.redis.lettuce.map.WriteMode
import io.bluetape4k.redis.lettuce.sequence
import io.bluetape4k.support.closeSafe
import io.bluetape4k.support.requirePositiveNumber
import io.lettuce.core.RedisClient
import io.lettuce.core.ScanArgs
import io.lettuce.core.ScanCursor
import io.lettuce.core.SetArgs
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.api.async.RedisAsyncCommands
import io.lettuce.core.codec.RedisCodec
import io.lettuce.core.codec.StringCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.time.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import kotlin.time.toKotlinDuration

/**
 * Exposed R2DBC 엔티티를 위한 coroutine-native Redis loaded map.
 *
 * 읽기 작업은 Redis를 먼저 조회하고 [loader]가 있으면 cache miss를 DB에서 보충합니다.
 * [config]가 [WriteMode.WRITE_THROUGH]이면 [writer]를 먼저 호출하고,
 * [WriteMode.WRITE_BEHIND]이면 승인된 항목을 내부 worker가 비동기적으로 기록합니다.
 * [warmAll]은 DB writer를 호출하지 않고 Redis만 채우며, 모든 공개 suspend API는
 * 취소를 삼키지 않고 호출자에게 재전파합니다.
 *
 * [suspendClose]는 write-behind queue를 설정된 timeout까지 drain한 뒤 소유한 Redis
 * connection과 worker를 정리하는 coroutine-native 종료 경계입니다. 동기 호출자는
 * [close]를 사용해야 하며, event-loop에서는 blocking 경계를 직접 호출하지 마세요.
 *
 * @param K cache key 타입
 * @param V cache value 타입
 * @param client 소유 connection을 생성할 Lettuce [RedisClient]
 * @param loader cache miss 시 값을 로드하는 선택적 DB loader
 * @param writer write-through/write-behind 모드에서 DB를 갱신하는 선택적 writer
 * @param config cache key prefix, TTL, write mode와 write-behind timeout 설정
 * @param keySerializer K를 Redis key 문자열로 변환하는 함수
 * @param scope write-behind worker의 lifecycle parent scope
 * @param valueCodec Redis value codec; map이 connection을 소유하고 종료한다
 */
class ExposedR2dbcLettuceSuspendedLoadedMap<K: Any, V: Any>(
    private val client: RedisClient,
    private val loader: SuspendedMapLoader<K, V>? = null,
    private val writer: SuspendedMapWriter<K, V>? = null,
    private val config: LettuceCacheConfig = LettuceCacheConfig.READ_WRITE_THROUGH,
    private val keySerializer: (K) -> String = { it.toString() },
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    valueCodec: RedisCodec<String, V>,
): Closeable {

    companion object: KLoggingChannel() {
        private const val MAX_DEAD_LETTER_RETRY = 3
    }

    private val connection: StatefulRedisConnection<String, V> = client.connect(valueCodec)
    private val asyncCommands: RedisAsyncCommands<String, V> = connection.async()

    private val bulkConnection = lazy { client.connect(valueCodec) }
    private val bulkMutex = Mutex()

    private val lazyStrConnection = lazy { client.connect(StringCodec.UTF8) }
    private val strAsyncCommands by lazy { lazyStrConnection.value.async() }

    private val ttlSeconds = config.ttl.seconds

    private val ownedJob = SupervisorJob(parent = scope.coroutineContext[Job])
    // 호출자 scope는 lifecycle parent로 유지하되 dispatcher는 상속하지 않습니다.
    // 호출자의 유일한 dispatcher 스레드에서 blocking Closeable.close()가 호출되어도
    // 해당 스레드가 대기하는 동안 write-behind worker가 큐를 비울 수 있어야 합니다.
    private val ownedScope = CoroutineScope(scope.coroutineContext + Dispatchers.IO + ownedJob)

    private val writeBehindChannel: Channel<Triple<K, V, Int>>? =
        if (config.writeMode == WriteMode.WRITE_BEHIND) {
            Channel(config.writeBehindQueueCapacity)
        } else {
            null
        }

    private val writeBehindJob = writeBehindChannel?.let { ownedScope.launch { consumeWriteBehindChannel() } }

    private fun redisKey(key: K): String = "${config.keyPrefix}:${keySerializer(key)}"

    /**
     * Redis에서 값을 조회하고 miss이면 [loader]로 보충한다.
     *
     * loader가 반환한 값은 Redis에 TTL과 함께 적재합니다. Redis 오류는 loader
     * fallback을 위해 기록 후 계속하지만, coroutine 취소는 항상 재전파합니다.
     *
     * @param key 조회할 cache key
     * @return cache 또는 loader에서 찾은 값; 없으면 `null`
     */
    suspend fun get(key: K): V? {
        val redisKey = redisKey(key)
        val cached = try {
            asyncCommands.get(redisKey).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "Redis GET failed, loader fallback: errorType=${e::class.simpleName}" }
            null
        }
        if (cached != null) return cached
        val loader = loader ?: return null
        val value = loader.load(key) ?: return null
        try {
            asyncCommands.set(redisKey, value, SetArgs().ex(ttlSeconds)).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "Redis SETEX failed: errorType=${e::class.simpleName}" }
        }
        return value
    }

    /**
     * 값을 Redis에 저장하고 [config]의 write mode에 따라 DB에도 반영한다.
     *
     * `NONE`은 Redis만 갱신하고, `WRITE_THROUGH`는 [writer]를 즉시 호출하며,
     * `WRITE_BEHIND`는 내부 queue에 넣은 뒤 Redis를 갱신합니다. write-behind
     * queue가 가득 차면 예외를 던집니다.
     *
     * @param key 저장할 cache key
     * @param value 저장할 값
     */
    suspend fun set(key: K, value: V): Unit {
        when (config.writeMode) {
            WriteMode.NONE          -> asyncCommands.set(redisKey(key), value, SetArgs().ex(ttlSeconds)).await()
            WriteMode.WRITE_THROUGH -> {
                writer?.write(mapOf(key to value))
                asyncCommands.set(redisKey(key), value, SetArgs().ex(ttlSeconds)).await()
            }
            WriteMode.WRITE_BEHIND  -> {
                val channel = writeBehindChannel ?: return
                val result = channel.trySend(Triple(key, value, 0))
                if (result.isFailure) {
                    error("Write-behind channel is full (capacity=${config.writeBehindQueueCapacity})")
                }
                asyncCommands.set(redisKey(key), value, SetArgs().ex(ttlSeconds)).await()
            }
        }
    }

    /**
     * 여러 엔트리를 [batchSize] 단위로 DB writer와 Redis pipeline에 저장한다.
     *
     * 빈 입력은 외부 I/O 없이 반환합니다. `WRITE_THROUGH`에서는 chunk마다
     * [writer]를 호출하고, `WRITE_BEHIND`에서는 각 항목을 queue에 넣습니다.
     *
     * @param entries 저장할 key/value 항목
     * @param batchSize 한 번에 처리할 chunk 크기; 0 이하는 허용하지 않음
     */
    suspend fun putAll(entries: Map<K, V>, batchSize: Int): Unit {
        batchSize.requirePositiveNumber("batchSize")
        if (entries.isEmpty()) return

        for (chunkEntries in entries.entries.chunked(batchSize)) {
            val chunk = chunkEntries.associate { it.key to it.value }
            when (config.writeMode) {
                WriteMode.NONE          -> Unit
                WriteMode.WRITE_THROUGH -> writer?.write(chunk)
                WriteMode.WRITE_BEHIND  -> enqueueWriteBehind(chunk)
            }
            putCacheOnly(chunk)
        }
    }

    /**
     * DB writer를 호출하지 않고 여러 엔트리를 [batchSize] 단위 Redis pipeline으로 적재한다.
     *
     * 빈 입력은 외부 I/O 없이 반환하며, 이 메서드는 DB 또는 write-behind queue를
     * 변경하지 않습니다.
     *
     * @param entries Redis에 적재할 key/value 항목
     * @param batchSize 한 번에 처리할 pipeline chunk 크기; 0 이하는 허용하지 않음
     */
    suspend fun warmAll(entries: Map<K, V>, batchSize: Int): Unit {
        batchSize.requirePositiveNumber("batchSize")
        if (entries.isEmpty()) return
        for (chunkEntries in entries.entries.chunked(batchSize)) {
            putCacheOnly(chunkEntries.associate { it.key to it.value })
        }
    }

    private fun enqueueWriteBehind(entries: Map<K, V>) {
        val channel = writeBehindChannel ?: return
        entries.forEach { (key, value) ->
            val result = channel.trySend(Triple(key, value, 0))
            if (result.isFailure) {
                error("Write-behind channel is full (capacity=${config.writeBehindQueueCapacity})")
            }
        }
    }

    private suspend fun putCacheOnly(entries: Map<K, V>) {
        if (entries.isEmpty()) return
        bulkMutex.withLock {
            val bulk = bulkConnection.value
            val bulkCommands = bulk.async()
            bulk.setAutoFlushCommands(false)
            try {
                val futures = entries.map { (key, value) ->
                    bulkCommands.set(redisKey(key), value, SetArgs().ex(ttlSeconds))
                }
                bulk.flushCommands()
                futures.sequence().await()
            } finally {
                bulk.setAutoFlushCommands(true)
            }
        }
    }

    /**
     * 여러 key를 한 번에 조회하고 miss는 [loader]로 보충한다.
     *
     * 반환 map에는 실제로 찾은 항목만 포함합니다. 빈 입력은 빈 map을 반환하며,
     * loader로 보충한 값은 Redis에 적재합니다.
     *
     * @param keys 조회할 cache key 집합
     * @return 조회된 key/value 항목
     */
    suspend fun getAll(keys: Set<K>): Map<K, V> {
        if (keys.isEmpty()) return emptyMap()
        val keyList = keys.toList()
        val redisKeys = keyList.map { redisKey(it) }.toTypedArray()

        val mgetResult = try {
            asyncCommands.mget(*redisKeys).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "Redis MGET failed, loader fallback: requested=${keys.size}, errorType=${e::class.simpleName}" }
            null
        }

        val result = mutableMapOf<K, V>()
        val missedKeys = mutableListOf<K>()

        if (mgetResult == null) {
            missedKeys.addAll(keyList)
        } else {
            mgetResult.forEachIndexed { index, value ->
                if (value != null && value.hasValue()) {
                    result[keyList[index]] = value.value
                } else {
                    missedKeys.add(keyList[index])
                }
            }
        }

        if (missedKeys.isNotEmpty() && loader != null) {
            for (key in missedKeys) {
                val value = loader.load(key) ?: continue
                result[key] = value
                try {
                    asyncCommands.set(redisKey(key), value, SetArgs().ex(ttlSeconds)).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "Redis SETEX failed: errorType=${e::class.simpleName}" }
                }
            }
        }
        return result
    }

    /**
     * Redis cache에서 하나의 key만 제거한다. DB writer에는 영향을 주지 않는다.
     *
     * @param key 제거할 cache key
     */
    suspend fun evict(key: K): Unit {
        asyncCommands.del(redisKey(key)).await()
    }

    /**
     * Redis cache에서 여러 key를 제거한다. 빈 입력은 외부 I/O 없이 반환한다.
     *
     * @param keys 제거할 cache key collection
     */
    suspend fun evictAll(keys: Collection<K>): Unit {
        if (keys.isEmpty()) return
        asyncCommands.unlink(*keys.map { redisKey(it) }.toTypedArray()).await()
    }

    /**
     * Redis SCAN으로 namespace 아래의 패턴 key를 찾아 비동기 삭제한다.
     *
     * `patterns`는 [LettuceCacheConfig.keyPrefix] 뒤에 붙는 Redis pattern이고,
     * `count`는 SCAN hint이므로 양수여야 합니다. 이 메서드는 요청한 패턴의
     * 실제 삭제 수를 반환하며, coroutine 취소는 재전파합니다.
     *
     * @param patterns key prefix 아래에서 매칭할 Redis pattern
     * @param count 한 번의 SCAN에서 요청할 key 수; 0 이하는 허용하지 않음
     * @return 삭제된 backing key 수
     */
    suspend fun invalidateByPattern(patterns: String, count: Long = 100L): Long {
        count.requirePositiveNumber("count")
        val keyPattern = "${config.keyPrefix}:$patterns"
        val scanArgs = ScanArgs.Builder.matches(keyPattern).limit(count)
        var cursor: ScanCursor = ScanCursor.INITIAL
        var deleted = 0L
        do {
            val scanResult = asyncCommands.scan(cursor, scanArgs).await()
            if (scanResult.keys.isNotEmpty()) {
                deleted += asyncCommands.unlink(*scanResult.keys.toTypedArray()).await()
            }
            cursor = scanResult
        } while (!cursor.isFinished)
        return deleted
    }

    /**
     * 이 map의 key prefix namespace에 속한 Redis key를 모두 삭제한다.
     *
     * 다른 prefix의 key와 DB writer는 변경하지 않습니다.
     */
    suspend fun clear(): Unit {
        val pattern = "${config.keyPrefix}:*"
        val scanArgs = ScanArgs.Builder.matches(pattern).limit(100)
        var cursor: ScanCursor = ScanCursor.INITIAL
        do {
            val scanResult = asyncCommands.scan(cursor, scanArgs).await()
            if (scanResult.keys.isNotEmpty()) {
                asyncCommands.unlink(*scanResult.keys.toTypedArray()).await()
            }
            cursor = scanResult
        } while (!cursor.isFinished)
    }

    private suspend fun consumeWriteBehindChannel() {
        val channel = writeBehindChannel ?: return
        while (currentCoroutineContext().isActive) {
            val batch = mutableListOf<Triple<K, V, Int>>()
            val first = channel.receiveCatching().getOrNull() ?: break
            batch.add(first)
            while (batch.size < config.writeBehindBatchSize) {
                val next = channel.tryReceive().getOrNull() ?: break
                batch.add(next)
            }
            flushBatch(batch)
            delay(config.writeBehindDelay)
        }
    }

    private suspend fun writeToDeadLetter(batch: Map<K, V>) {
        try {
            val deadLetterKey = "${config.keyPrefix}:dead-letter"
            val deadLetterValuesKey = "${config.keyPrefix}:dead-letter:values"
            val valueMap = batch.entries.associate { (key, value) -> keySerializer(key) to value }
            asyncCommands.hset(deadLetterValuesKey, valueMap).await()
            val serializedKeys = batch.keys.map { keySerializer(it) }
            strAsyncCommands.lpush(deadLetterKey, *serializedKeys.toTypedArray()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error { "Dead letter write failed: entries=${batch.size}, errorType=${e::class.simpleName}" }
        }
    }

    private suspend fun flushBatch(entries: List<Triple<K, V, Int>>) {
        if (entries.isEmpty()) return
        val batch = entries.associate { it.first to it.second }
        try {
            writer?.write(batch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error { "Write-behind flush failed: entries=${batch.size}, errorType=${e::class.simpleName}" }
            val dropped = mutableMapOf<K, V>()
            entries.forEach { (key, value, retryCount) ->
                val nextRetryCount = retryCount + 1
                if (nextRetryCount < MAX_DEAD_LETTER_RETRY) {
                    val result = writeBehindChannel?.trySend(Triple(key, value, nextRetryCount))
                    if (result == null || result.isFailure) dropped[key] = value
                } else {
                    dropped[key] = value
                }
            }
            if (dropped.isNotEmpty()) writeToDeadLetter(dropped)
        }
    }

    /**
     * [suspendClose]를 [Dispatchers.IO] blocking bridge에서 실행한다.
     *
     * 동기적인 [Closeable] 경계가 필요한 경우에만 사용하고, coroutine 내부에서는
     * [suspendClose]를 직접 호출하세요.
     */
    override fun close(): Unit {
        runBlocking(Dispatchers.IO) {
            suspendClose()
        }
    }

    /**
     * write-behind worker를 shutdown timeout 안에서 drain하고 소유 resource를 닫는다.
     *
     * 호출자 취소는 재전파하지만, connection 정리는 [NonCancellable] 영역에서
     * 계속 수행합니다. write-behind queue에 이미 수락된 항목은 drain을 시도하며,
     * timeout 초과 시 경고를 남기고 resource 정리를 진행합니다.
     */
    suspend fun suspendClose(): Unit {
        writeBehindChannel?.close()
        try {
            writeBehindJob?.let { job ->
                val drained = withTimeoutOrNull(config.writeBehindShutdownTimeout.toKotlinDuration()) {
                    job.join()
                    true
                } ?: false
                if (!drained) log.warn { "Write-behind job drain timed out during suspendClose()" }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "Write-behind job drain failed during suspendClose(): errorType=${e::class.simpleName}" }
        } finally {
            withContext(NonCancellable) {
                ownedJob.cancel()
                if (lazyStrConnection.isInitialized()) lazyStrConnection.value.closeSafe()
                if (bulkConnection.isInitialized()) bulkConnection.value.closeSafe()
                connection.closeSafe()
            }
        }
    }
}
