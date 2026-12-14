package io.bluetape4k.exposed.tenant.r2dbc

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryEntry
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.insert
import org.jetbrains.exposed.v1.r2dbc.selectAll
import org.junit.jupiter.api.Test
import java.util.UUID

class TenantR2dbcResourceRegistryTest {

    private object TenantMarkers: Table("tenant_markers") {
        val marker = varchar("marker", 64)
    }

    private data class CollidingKey(val value: String) {
        override fun hashCode(): Int = 17
    }

    @Test
    fun `registry는 tenant key와 Exposed resource를 exact match로 보존한다`() = runSuspendIO {
        val fixture = tenantR2dbcFixture()
        val registry = TenantR2dbcResourceRegistry.createBorrowed(
            connectionFactories = fixture.connectionFactories,
            databaseConfigFactory = fixture::databaseConfigFor,
        )

        try {
            registry.configuredTenants shouldBeEqualTo setOf(TenantFixtureKey.ALPHA, TenantFixtureKey.BETA)

            val alpha = registry.resourceFor(TenantFixtureKey.ALPHA)
            registry.resourceFor(TenantFixtureKey.ALPHA) shouldBeSameInstanceAs alpha
            registry.databaseFor(TenantFixtureKey.ALPHA) shouldBeSameInstanceAs alpha.database

            val failure = assertFailsWith<UnknownTenantR2dbcResourceException> {
                registry.resourceFor(TenantFixtureKey.UNKNOWN)
            }
            failure.message shouldBeEqualTo "Unknown tenant R2DBC resource."
        } finally {
            registry.closeSuspending()
        }
    }

    @Test
    fun `registry 종료 후 lookup은 closed 상태로 fail closed 한다`() = runSuspendIO {
        val fixture = tenantR2dbcFixture()
        val registry = TenantR2dbcResourceRegistry.createBorrowed(
            connectionFactories = fixture.connectionFactories,
            databaseConfigFactory = fixture::databaseConfigFor,
        )

        registry.closeSuspending()

        val failure = assertFailsWith<IllegalStateException> {
            registry.databaseFor(TenantFixtureKey.ALPHA)
        }
        failure.message shouldBeEqualTo "Tenant R2DBC resource registry is closed."
    }

    @Test
    fun `registry는 hash collision이 있는 서로 다른 tenant key를 구분한다`() = runSuspendIO {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val urls = mapOf(
            CollidingKey("alpha") to "r2dbc:h2:mem:///collision_alpha_$suffix;DB_CLOSE_DELAY=-1;",
            CollidingKey("beta") to "r2dbc:h2:mem:///collision_beta_$suffix;DB_CLOSE_DELAY=-1;",
        )
        val connectionFactories = R2dbcConnectionFactoryRegistry(
            urls.mapValues { (_, url) ->
                R2dbcConnectionFactoryEntry.borrowed(h2ConnectionFactory(url))
            },
        )
        val registry = TenantR2dbcResourceRegistry.createBorrowed(
            connectionFactories = connectionFactories,
            databaseConfigFactory = { key -> h2DatabaseConfig(urls.getValue(key)) },
        )

        try {
            registry.configuredTenants shouldBeEqualTo urls.keys
            registry.resourceFor(CollidingKey("alpha")) shouldBeSameInstanceAs
                registry.resourceFor(CollidingKey("alpha"))
            assertFailsWith<UnknownTenantR2dbcResourceException> {
                registry.resourceFor(CollidingKey("gamma"))
            }
        } finally {
            registry.closeSuspending()
        }
    }

    @Test
    fun `withTenantTransaction은 각 tenant의 명시적 database에서 격리된다`() = runSuspendIO {
        val fixture = tenantR2dbcFixture()
        val registry = TenantR2dbcResourceRegistry.createBorrowed(
            connectionFactories = fixture.connectionFactories,
            databaseConfigFactory = fixture::databaseConfigFor,
        )

        try {
            registry.withTenantTransaction(TenantFixtureKey.ALPHA) {
                SchemaUtils.create(TenantMarkers)
                TenantMarkers.insert { it[marker] = "alpha" }
            }
            registry.withTenantTransaction(TenantFixtureKey.BETA) {
                SchemaUtils.create(TenantMarkers)
                TenantMarkers.insert { it[marker] = "beta" }
            }

            val alphaRows = registry.withTenantTransaction(TenantFixtureKey.ALPHA) {
                TenantMarkers.selectAll().toList().map { it[TenantMarkers.marker] }
            }
            val betaRows = registry.withTenantTransaction(TenantFixtureKey.BETA) {
                TenantMarkers.selectAll().toList().map { it[TenantMarkers.marker] }
            }

            alphaRows shouldBeEqualTo listOf("alpha")
            betaRows shouldBeEqualTo listOf("beta")
        } finally {
            registry.closeSuspending()
        }
    }
}
