package io.bluetape4k.exposed.r2dbc.lettuce.repository

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldNotBeSameInstanceAs
import io.bluetape4k.cache.nearcache.LettuceSuspendNearCache
import io.bluetape4k.exposed.r2dbc.lettuce.AbstractR2dbcLettuceTest
import io.bluetape4k.exposed.r2dbc.lettuce.domain.UserSchema.UserRecord
import io.bluetape4k.exposed.r2dbc.lettuce.domain.UserSchema.UserTable
import io.bluetape4k.exposed.r2dbc.tests.TestDB
import io.bluetape4k.redis.lettuce.map.LettuceCacheConfig
import io.lettuce.core.RedisClient
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import kotlinx.coroutines.CancellationException
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.dao.id.IdTable
import org.jetbrains.exposed.v1.core.statements.BatchInsertStatement
import org.jetbrains.exposed.v1.core.statements.UpdateStatement
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class R2dbcLettuceRepositoryCodecSafetyTest: AbstractR2dbcLettuceTest() {

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `r2dbc repository requires explicit lettuce value codec`(testDB: TestDB) {
        assertFailsWith<IllegalArgumentException> {
            object: AbstractR2dbcLettuceRepository<Long, UserRecord>(
                client = mockk<RedisClient>(),
                config = LettuceCacheConfig.READ_WRITE_THROUGH,
            ) {
                override val table: IdTable<Long> = UserTable
                override suspend fun ResultRow.toEntity(): UserRecord = error("not used")
                override fun UpdateStatement.updateEntity(entity: UserRecord) = Unit
                override fun BatchInsertStatement.insertEntity(entity: UserRecord) = Unit
                override fun extractId(entity: UserRecord): Long = entity.id
            }
        }
    }

    @Test
    fun `r2dbc close continues to backing cache when near cache close fails`() {
        val repository = CloseProbeR2dbcLettuceRepository(
            nearCacheFailure = IllegalStateException("planned near-cache close failure")
        )

        repository.close()

        repository.cacheClosed.shouldBeTrue()
    }

    @Test
    fun `r2dbc close rethrows cancellation from near cache close`() {
        val repository = CloseProbeR2dbcLettuceRepository(
            nearCacheFailure = CancellationException("planned cancellation")
        )

        assertFailsWith<CancellationException> {
            repository.close()
        }
        repository.cacheClosed.shouldBeFalse()
    }

    @Test
    fun `r2dbc close runs near cache shutdown outside the caller thread`() {
        val callerThread = AtomicReference<Thread>()
        val closeThread = AtomicReference<Thread>()
        mockkConstructor(LettuceSuspendNearCache::class)

        try {
            coEvery { anyConstructed<LettuceSuspendNearCache<*>>().close() } answers {
                closeThread.set(Thread.currentThread())
            }

            val repository = NearCacheCloseProbeR2dbcLettuceRepository()
            repository.initializeNearCache()
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "r2dbc-close-caller")
            }

            try {
                executor.submit {
                    callerThread.set(Thread.currentThread())
                    repository.close()
                }.get(10, TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
            }

            closeThread.get() shouldNotBeSameInstanceAs callerThread.get()
        } finally {
            unmockkConstructor(LettuceSuspendNearCache::class)
        }
    }

    private class CloseProbeR2dbcLettuceRepository(
        private val nearCacheFailure: Throwable? = null,
    ): AbstractR2dbcLettuceRepository<Long, UserRecord>(
        client = mockk<RedisClient>(),
        config = LettuceCacheConfig.READ_WRITE_THROUGH,
        valueCodec = ExposedR2dbcLettuceCodecs.jackson3(UserRecord::class.java)
    ) {
        var cacheClosed: Boolean = false

        override val table: IdTable<Long> = UserTable
        override suspend fun ResultRow.toEntity(): UserRecord = error("not used")
        override fun UpdateStatement.updateEntity(entity: UserRecord) = Unit
        override fun BatchInsertStatement.insertEntity(entity: UserRecord) = Unit
        override fun extractId(entity: UserRecord): Long = entity.id

        override fun closeNearCacheBlocking() {
            nearCacheFailure?.let { throw it }
        }

        override fun closeCacheResource() {
            cacheClosed = true
        }
    }

    private class NearCacheCloseProbeR2dbcLettuceRepository: AbstractR2dbcLettuceRepository<Long, UserRecord>(
        client = mockk<RedisClient>(relaxed = true),
        config = LettuceCacheConfig.READ_WRITE_THROUGH_WITH_NEAR_CACHE,
        valueCodec = ExposedR2dbcLettuceCodecs.jackson3(UserRecord::class.java)
    ) {
        override val table: IdTable<Long> = UserTable
        override suspend fun ResultRow.toEntity(): UserRecord = error("not used")
        override fun UpdateStatement.updateEntity(entity: UserRecord) = Unit
        override fun BatchInsertStatement.insertEntity(entity: UserRecord) = Unit
        override fun extractId(entity: UserRecord): Long = entity.id

        fun initializeNearCache() {
            nearCache
        }

        override fun closeCacheResource() = Unit
    }
}
