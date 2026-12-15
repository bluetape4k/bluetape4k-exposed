package io.bluetape4k.exposed.tenant.r2dbc

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryEntry
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.cancel
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.junit.jupiter.api.Test
import reactor.core.publisher.Mono
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class TenantR2dbcResourceRegistryFailureTest {

    @Test
    fun `fatal close 후 후속 subscriber는 고정된 fatal lifecycle 오류를 관찰한다`() = runSuspendIO {
        val key = TenantFixtureKey.ALPHA
        val url = h2Url("fatal")
        val fatal = LinkageError("fatal close failure")
        val closeCalls = AtomicInteger()
        val connectionFactories = R2dbcConnectionFactoryRegistry(
            mapOf(
                key to R2dbcConnectionFactoryEntry.owned(h2ConnectionFactory(url)) {
                    closeCalls.incrementAndGet()
                    Mono.error(fatal)
                },
            ),
        )
        val registry = TenantR2dbcResourceRegistry.createOwned(
            connectionFactories = connectionFactories,
            databaseConfigFactory = { h2DatabaseConfig(url) },
        )

        val first = assertFailsWith<LinkageError> { registry.closeSuspending() }
        val second = assertFailsWith<IllegalStateException> { registry.closeSuspending() }

        first shouldBeSameInstanceAs fatal
        second.message shouldBeEqualTo "Tenant R2DBC resource registry closed after a fatal cleanup failure."
        closeCalls.get() shouldBeEqualTo 1
    }

    @Test
    fun `closeSuspending은 caller cancellation을 primary로 유지하고 cleanup failure를 보존한다`() = runSuspendIO {
        val key = TenantFixtureKey.ALPHA
        val url = h2Url("cancel")
        val cleanupFailure = IllegalStateException("factory close failure")
        val closeCalls = AtomicInteger()
        val connectionFactories = R2dbcConnectionFactoryRegistry(
            mapOf(
                key to R2dbcConnectionFactoryEntry.owned(h2ConnectionFactory(url)) {
                    closeCalls.incrementAndGet()
                    Mono.error(cleanupFailure)
                },
            ),
        )
        val registry = TenantR2dbcResourceRegistry.createOwned(
            connectionFactories = connectionFactories,
            databaseConfigFactory = { h2DatabaseConfig(url) },
        )
        val expectedCancellation = CancellationException("caller cancelled")
        var observed: Throwable? = null

        val caller = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                currentCoroutineContext().cancel(expectedCancellation)
                registry.closeSuspending()
            } catch (failure: Throwable) {
                observed = failure
            }
        }
        caller.join()

        caller.isCancelled.shouldBeTrue()
        observed shouldBeSameInstanceAs expectedCancellation
        observed?.suppressed?.single() shouldBeSameInstanceAs cleanupFailure
        closeCalls.get() shouldBeEqualTo 1
    }

    @Test
    fun `shared registry failure는 close signal에 cached error로 남는다`() = runSuspendIO {
        val key = TenantFixtureKey.ALPHA
        val url = h2Url("ordinary")
        val cleanupFailure = IllegalStateException("factory close failure")
        val connectionFactories = R2dbcConnectionFactoryRegistry(
            mapOf(
                key to R2dbcConnectionFactoryEntry.owned(h2ConnectionFactory(url)) {
                    Mono.error(cleanupFailure)
                },
            ),
        )
        val registry = TenantR2dbcResourceRegistry.createOwned(
            connectionFactories = connectionFactories,
            databaseConfigFactory = { h2DatabaseConfig(url) },
        )

        val first = assertFailsWith<IllegalStateException> { registry.closeSuspending() }
        val second = assertFailsWith<IllegalStateException> { registry.closeSuspending() }

        first.message shouldBeEqualTo cleanupFailure.message
        second.message shouldBeEqualTo cleanupFailure.message
    }

    private fun h2DatabaseConfig(url: String): R2dbcDatabaseConfig =
        io.bluetape4k.exposed.tenant.r2dbc.h2DatabaseConfig(url)

    private fun h2Url(label: String): String =
        "r2dbc:h2:mem:///tenant_${label}_${UUID.randomUUID().toString().replace("-", "")};DB_CLOSE_DELAY=-1;"
}
