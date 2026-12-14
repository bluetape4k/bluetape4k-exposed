package io.bluetape4k.exposed.tenant.r2dbc

import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryEntry
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
import io.r2dbc.spi.ConnectionFactories
import org.jetbrains.exposed.v1.core.vendors.H2Dialect
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import java.util.UUID

internal enum class TenantFixtureKey {
    ALPHA,
    BETA,
    UNKNOWN,
}

internal data class TenantR2dbcFixture(
    val urls: Map<TenantFixtureKey, String>,
    val connectionFactories: R2dbcConnectionFactoryRegistry<TenantFixtureKey>,
)

internal fun tenantR2dbcFixture(): TenantR2dbcFixture {
    val suffix = UUID.randomUUID().toString().replace("-", "")
    val urls = mapOf(
        TenantFixtureKey.ALPHA to "r2dbc:h2:mem:///tenant_alpha_$suffix;DB_CLOSE_DELAY=-1;",
        TenantFixtureKey.BETA to "r2dbc:h2:mem:///tenant_beta_$suffix;DB_CLOSE_DELAY=-1;",
    )
    val entries = urls.mapValues { (_, url) ->
        R2dbcConnectionFactoryEntry.borrowed(h2ConnectionFactory(url))
    }
    return TenantR2dbcFixture(
        urls = urls,
        connectionFactories = R2dbcConnectionFactoryRegistry(entries),
    )
}

internal fun h2ConnectionFactory(url: String) = ConnectionFactories.get(url)

internal fun TenantR2dbcFixture.databaseConfigFor(key: TenantFixtureKey): R2dbcDatabaseConfig =
    h2DatabaseConfig(urls.getValue(key))

internal fun h2DatabaseConfig(url: String): R2dbcDatabaseConfig = R2dbcDatabaseConfig.Builder().apply {
    setUrl(url)
    explicitDialect = H2Dialect()
    defaultMaxAttempts = 1
}.build()
