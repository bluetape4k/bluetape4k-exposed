package io.bluetape4k.exposed.tenant.r2dbc

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryEntry
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
import kotlinx.coroutines.reactive.awaitFirstOrNull
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import org.junit.jupiter.api.Test
import reactor.core.publisher.Mono
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class TenantR2dbcResourceRegistryLifecycleTest {

    @Test
    fun `borrowed registry close는 shared factory registry와 factory lifecycle을 건드리지 않는다`() = runSuspendIO {
        val key = TenantFixtureKey.ALPHA
        val url = h2Url("borrowed")
        val factory = h2ConnectionFactory(url)
        val closeCalls = AtomicInteger()
        val connectionFactories = R2dbcConnectionFactoryRegistry(
            mapOf(
                key to R2dbcConnectionFactoryEntry.owned(factory) {
                    closeCalls.incrementAndGet()
                    Mono.empty()
                },
            ),
        )
        val registry = TenantR2dbcResourceRegistry.createBorrowed(
            connectionFactories = connectionFactories,
            databaseConfigFactory = { h2DatabaseConfig(url) },
        )

        try {
            registry.closeSuspending()

            connectionFactories[key] shouldBeSameInstanceAs factory
            closeCalls.get() shouldBeEqualTo 0
        } finally {
            connectionFactories.close().awaitFirstOrNull()
        }
    }

    @Test
    fun `owned registry는 Exposed manager를 먼저 unregister한 뒤 shared factory를 종료한다`() = runSuspendIO {
        val key = TenantFixtureKey.ALPHA
        val url = h2Url("owned")
        val factory = h2ConnectionFactory(url)
        val events = CopyOnWriteArrayList<String>()
        val closeCalls = AtomicInteger()
        lateinit var database: R2dbcDatabase
        val connectionFactories = R2dbcConnectionFactoryRegistry(
            mapOf(
                key to R2dbcConnectionFactoryEntry.owned(factory) {
                    closeCalls.incrementAndGet()
                    val managerWasUnregistered = runCatching { TransactionManager.managerFor(database) }.isFailure
                    events += if (managerWasUnregistered) {
                        "unregister-before-factory-close"
                    } else {
                        "factory-close-before-unregister"
                    }
                    Mono.empty()
                },
            ),
        )
        val registry = TenantR2dbcResourceRegistry.createOwned(
            connectionFactories = connectionFactories,
            databaseConfigFactory = { h2DatabaseConfig(url) },
        )
        database = registry.databaseFor(key)

        try {
            registry.closeSuspending()

            events.toList() shouldBeEqualTo listOf("unregister-before-factory-close")
            closeCalls.get() shouldBeEqualTo 1
            assertFailsWith<IllegalStateException> { TransactionManager.managerFor(database) }
        } finally {
            runCatching { registry.closeSuspending() }
        }
    }

    @Test
    fun `close signal은 registry lifetime 동안 동일한 instance를 반환한다`() = runSuspendIO {
        val fixture = tenantR2dbcFixture()
        val registry = TenantR2dbcResourceRegistry.createBorrowed(
            connectionFactories = fixture.connectionFactories,
            databaseConfigFactory = fixture::databaseConfigFor,
        )

        try {
            val first = registry.close()
            val second = registry.close()

            first shouldBeSameInstanceAs second
        } finally {
            runCatching { registry.closeSuspending() }
            fixture.connectionFactories.close().awaitFirstOrNull()
        }
    }

    private fun h2Url(label: String): String =
        "r2dbc:h2:mem:///tenant_${label}_${UUID.randomUUID().toString().replace("-", "")};DB_CLOSE_DELAY=-1;"
}
