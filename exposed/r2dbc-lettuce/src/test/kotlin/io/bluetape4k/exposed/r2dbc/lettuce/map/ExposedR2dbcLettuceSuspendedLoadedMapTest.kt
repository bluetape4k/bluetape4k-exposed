package io.bluetape4k.exposed.r2dbc.lettuce.map

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeGreaterThan
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeNull
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldHaveSize
import io.bluetape4k.assertions.shouldNotContain
import io.bluetape4k.exposed.r2dbc.lettuce.AbstractR2dbcLettuceTest
import io.bluetape4k.junit5.awaitility.untilSuspending
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.logging.coroutines.KLoggingChannel
import io.bluetape4k.redis.lettuce.map.LettuceCacheConfig
import io.bluetape4k.redis.lettuce.map.SuspendedMapLoader
import io.bluetape4k.redis.lettuce.map.SuspendedMapWriter
import io.bluetape4k.redis.lettuce.map.WriteMode
import io.lettuce.core.codec.StringCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.awaitility.kotlin.await
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

class ExposedR2dbcLettuceSuspendedLoadedMapTest: AbstractR2dbcLettuceTest() {

    companion object: KLoggingChannel()

    @Test
    fun `write-behind failure logs omit caller payload and exception message`() = runSuspendIO {
        val sensitiveKey = "email=r2dbc-lettuce-redaction-sentinel@example.com"
        val sensitiveValue = "credential=r2dbc-lettuce-redaction-sentinel"
        val sensitiveMessage = "token=r2dbc-lettuce-redaction-error-sentinel"
        val writer = object: SuspendedMapWriter<String, String> {
            override suspend fun write(map: Map<String, String>) {
                throw IllegalStateException("$sensitiveMessage:$map")
            }

            override suspend fun delete(keys: Collection<String>) = Unit
        }
        val map = newMap(
            prefix = randomName(),
            writer = writer,
            writeMode = WriteMode.WRITE_BEHIND,
            writeBehindBatchSize = 1,
        )

        RecordingLogAppender().use { appender ->
            try {
                map.set(sensitiveKey, sensitiveValue)
                await
                    .atMost(Duration.ofSeconds(5))
                    .pollInterval(Duration.ofMillis(100))
                    .untilSuspending {
                        appender.events.count { it.formattedMessage.contains("Write-behind flush failed") } >= 3
                    }

                appender.rendered shouldNotContain sensitiveKey
                appender.rendered shouldNotContain sensitiveValue
                appender.rendered shouldNotContain sensitiveMessage
                appender.events
                    .filter { it.formattedMessage.contains("Write-behind flush failed") }
                    .all { it.throwableProxy == null }
                    .shouldBeTrue()
            } finally {
                map.suspendClose()
            }
        }
    }

    @Test
    fun `get and getAll load cache misses and pattern invalidation removes cached values`() = runSuspendIO {
        val prefix = randomName()
        val loadCalls = AtomicInteger()
        val loader =
            object: SuspendedMapLoader<String, String> {
                private val values = mapOf("a" to "alpha", "b" to "bravo")

                override suspend fun load(key: String): String? {
                    loadCalls.incrementAndGet()
                    return values[key]
                }

                override suspend fun loadAllKeys(): List<String> = values.keys.toList()
            }

        val map = newMap(prefix = prefix, loader = loader)
        try {
            map.get("a") shouldBeEqualTo "alpha"
            map.get("a") shouldBeEqualTo "alpha"
            loadCalls.get() shouldBeEqualTo 1

            map.getAll(setOf("a", "b", "missing")) shouldBeEqualTo mapOf("a" to "alpha", "b" to "bravo")

            map.invalidateByPattern("*") shouldBeGreaterThan 0L
            map.get("a") shouldBeEqualTo "alpha"

            map.clear()
            map.get("b") shouldBeEqualTo "bravo"
        } finally {
            map.suspendClose()
        }
    }

    @Test
    fun `invalidateByPattern rejects a non-positive scan count`() = runSuspendIO {
        val map = newMap(prefix = randomName())
        try {
            assertFailsWith<IllegalArgumentException> {
                map.invalidateByPattern(patterns = "*", count = 0)
            }
        } finally {
            map.suspendClose()
        }
    }

    @Test
    fun `write-through set and evict keep writer and redis state aligned`() = runSuspendIO {
        val prefix = randomName()
        val written = ConcurrentHashMap<String, String>()
        val writer =
            object: SuspendedMapWriter<String, String> {
                override suspend fun write(map: Map<String, String>) {
                    written.putAll(map)
                }

                override suspend fun delete(keys: Collection<String>) {
                    keys.forEach { written.remove(it) }
                }
            }

        val map = newMap(
            prefix = prefix,
            writer = writer,
            writeMode = WriteMode.WRITE_THROUGH
        )
        try {
            map.set("a", "alpha")
            map.set("b", "bravo")
            written shouldBeEqualTo mapOf("a" to "alpha", "b" to "bravo")

            map.evict("a")
            map.get("a").shouldBeNull()

            map.evictAll(listOf("b"))
            map.get("b").shouldBeNull()
        } finally {
            map.suspendClose()
        }
    }

    @Test
    fun `batch APIs preserve empty input and separate writer from cache warming`() = runSuspendIO {
        val written = ConcurrentHashMap<String, String>()
        val map = newMap(
            prefix = randomName(),
            writer = collectingWriter(written),
            writeMode = WriteMode.WRITE_THROUGH,
        )

        try {
            map.putAll(emptyMap(), batchSize = 2)
            map.warmAll(emptyMap(), batchSize = 2)
            map.evictAll(emptyList())
            map.getAll(emptySet()) shouldBeEqualTo emptyMap()
            written shouldBeEqualTo emptyMap()

            map.putAll(mapOf("a" to "alpha", "b" to "bravo"), batchSize = 1)
            written shouldBeEqualTo mapOf("a" to "alpha", "b" to "bravo")

            map.warmAll(mapOf("c" to "charlie"), batchSize = 1)
            map.get("c") shouldBeEqualTo "charlie"
            written.containsKey("c").shouldBeFalse()
        } finally {
            map.suspendClose()
        }
    }

    @Test
    fun `write-behind suspendClose drains queued writes`() = runSuspendIO {
        val written = ConcurrentHashMap<String, String>()
        val map = newMap(
            prefix = randomName(),
            writer = collectingWriter(written),
            writeMode = WriteMode.WRITE_BEHIND
        )

        map.set("a", "alpha")
        map.suspendClose()

        written shouldBeEqualTo mapOf("a" to "alpha")
    }

    @Test
    fun `write-behind close drains queued writes from blocking boundary`() = runSuspendIO {
        val written = ConcurrentHashMap<String, String>()
        val map = newMap(
            prefix = randomName(),
            writer = collectingWriter(written),
            writeMode = WriteMode.WRITE_BEHIND
        )

        map.set("a", "alpha")
        map.close()

        written shouldBeEqualTo mapOf("a" to "alpha")
    }

    @Test
    fun `blocking close from a single-thread scope drains the write-behind worker`() = runSuspendIO {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val writeStarted = CompletableDeferred<Unit>()
            val writeFinished = CompletableDeferred<Unit>()
            val allowWrite = CompletableDeferred<Unit>()
            val written = ConcurrentHashMap<String, String>()
            val map = newMap(
                prefix = randomName(),
                writer = object: SuspendedMapWriter<String, String> {
                    override suspend fun write(map: Map<String, String>) {
                        writeStarted.complete(Unit)
                        allowWrite.await()
                        written.putAll(map)
                        writeFinished.complete(Unit)
                    }

                    override suspend fun delete(keys: Collection<String>) = Unit
                },
                writeMode = WriteMode.WRITE_BEHIND,
                scope = scope,
                writeBehindShutdownTimeout = Duration.ofSeconds(5),
            )
            val setJob = scope.launch { map.set("a", "alpha") }
            val closeStarted = CompletableDeferred<Unit>()
            var closeJob: Job? = null

            try {
                withTimeout(5.seconds) {
                    writeStarted.await()
                    setJob.join()
                }
                closeJob = scope.launch {
                    closeStarted.complete(Unit)
                    map.close()
                }
                withTimeout(5.seconds) { closeStarted.await() }
                allowWrite.complete(Unit)
                withTimeout(2.seconds) { writeFinished.await() }
                withTimeout(5.seconds) { closeJob?.join() }

                written shouldBeEqualTo mapOf("a" to "alpha")
            } finally {
                allowWrite.complete(Unit)
                closeJob?.cancelAndJoin()
                scope.cancel()
                map.suspendClose()
            }
        }
    }

    @Test
    fun `write-behind failure is handled during suspendClose`() = runSuspendIO {
        val map = newMap(
            prefix = randomName(),
            writer =
                object: SuspendedMapWriter<String, String> {
                    override suspend fun write(map: Map<String, String>) {
                        error("planned write failure")
                    }

                    override suspend fun delete(keys: Collection<String>) = Unit
                },
            writeMode = WriteMode.WRITE_BEHIND
        )

        map.set("a", "alpha")
        map.suspendClose()
    }

    @Test
    fun `suspendClose rethrows caller cancellation while cleanup remains owned`() = runSuspendIO {
        val writeStarted = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        val map = newMap(
            prefix = randomName(),
            writer = object: SuspendedMapWriter<String, String> {
                override suspend fun write(map: Map<String, String>) {
                    writeStarted.complete(Unit)
                    releaseWrite.await()
                }

                override suspend fun delete(keys: Collection<String>) = Unit
            },
            writeMode = WriteMode.WRITE_BEHIND,
        )

        try {
            map.set("a", "alpha")
            writeStarted.await()

            val closeJob = launch { map.suspendClose() }
            closeJob.cancelAndJoin()
            closeJob.isCancelled.shouldBeTrue()
        } finally {
            releaseWrite.complete(Unit)
            map.suspendClose()
        }
    }

    @Test
    fun `write-behind mixed retry batch keeps each entry retry count independent`() = runSuspendIO {
        val attempts = AtomicInteger()
        val attemptedBatches = ConcurrentLinkedQueue<Set<String>>()
        val secondAttemptStarted = CompletableDeferred<Unit>()
        val freshEntryRetried = CompletableDeferred<Unit>()

        val writer =
            object: SuspendedMapWriter<String, String> {
                override suspend fun write(map: Map<String, String>) {
                    attemptedBatches += map.keys
                    when (attempts.incrementAndGet()) {
                        1 -> error("planned first write failure")
                        2 -> {
                            secondAttemptStarted.complete(Unit)
                            delay(timeMillis = 100)
                            error("planned second write failure")
                        }
                        3 -> error("planned mixed batch write failure")
                        else -> if ("fresh" in map) freshEntryRetried.complete(Unit)
                    }
                }

                override suspend fun delete(keys: Collection<String>) = Unit
            }
        val map = newMap(
            prefix = randomName(),
            writer = writer,
            writeMode = WriteMode.WRITE_BEHIND,
            writeBehindBatchSize = 2,
            writeBehindDelay = Duration.ofMillis(500)
        )

        try {
            map.set("retried", "old")
            await
                .atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(100))
                .untilSuspending { secondAttemptStarted.isCompleted }

            map.set("fresh", "new")
            await
                .atMost(Duration.ofSeconds(5))
                .pollInterval(Duration.ofMillis(100))
                .untilSuspending { freshEntryRetried.isCompleted }

            attemptedBatches shouldHaveSize 4
            attemptedBatches.toList().also {
                it[2] shouldBeEqualTo setOf("retried", "fresh")
                it[3] shouldBeEqualTo setOf("fresh")
                it[3] shouldNotContain "retried"
            }
        } finally {
            map.suspendClose()
        }
    }

    private fun newMap(
        prefix: String,
        loader: SuspendedMapLoader<String, String>? = null,
        writer: SuspendedMapWriter<String, String>? = null,
        writeMode: WriteMode = WriteMode.NONE,
        writeBehindBatchSize: Int = 10,
        writeBehindDelay: Duration = Duration.ofMillis(10),
        writeBehindShutdownTimeout: Duration = Duration.ofSeconds(5),
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ): ExposedR2dbcLettuceSuspendedLoadedMap<String, String> =
        ExposedR2dbcLettuceSuspendedLoadedMap(
            client = redisClient,
            loader = loader,
            writer = writer,
            config =
                LettuceCacheConfig(
                    keyPrefix = prefix,
                    writeMode = writeMode,
                    writeBehindDelay = writeBehindDelay,
                    writeBehindBatchSize = writeBehindBatchSize,
                    writeBehindShutdownTimeout = writeBehindShutdownTimeout
                ),
            scope = scope,
            valueCodec = StringCodec.UTF8,
        )

    private fun collectingWriter(
        written: ConcurrentHashMap<String, String>,
    ): SuspendedMapWriter<String, String> =
        object: SuspendedMapWriter<String, String> {
            override suspend fun write(map: Map<String, String>) {
                written.putAll(map)
            }

            override suspend fun delete(keys: Collection<String>) {
                keys.forEach { written.remove(it) }
            }
        }
}
