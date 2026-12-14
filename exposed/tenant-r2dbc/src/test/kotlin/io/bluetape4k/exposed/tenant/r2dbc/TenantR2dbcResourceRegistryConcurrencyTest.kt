package io.bluetape4k.exposed.tenant.r2dbc

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryEntry
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.reactive.awaitFirstOrNull
import org.junit.jupiter.api.Test
import reactor.core.publisher.Mono
import reactor.core.publisher.Sinks
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class TenantR2dbcResourceRegistryConcurrencyTest {

    @Test
    fun `동시 close subscriber는 동일 signal을 기다리고 cleanup은 한번만 실행한다`() = runSuspendIO {
        val key = TenantFixtureKey.ALPHA
        val url = h2Url("concurrent")
        val entered = CompletableDeferred<Unit>()
        val release = Sinks.empty<Void>()
        val closeCalls = AtomicInteger()
        val connectionFactories = R2dbcConnectionFactoryRegistry(
            mapOf(
                key to R2dbcConnectionFactoryEntry.owned(h2ConnectionFactory(url)) {
                    closeCalls.incrementAndGet()
                    Mono.defer {
                        entered.complete(Unit)
                        release.asMono()
                    }
                },
            ),
        )
        val registry = TenantR2dbcResourceRegistry.createOwned(
            connectionFactories = connectionFactories,
            databaseConfigFactory = { h2DatabaseConfig(url) },
        )

        try {
            coroutineScope {
                val firstSignal = registry.close()
                val secondSignal = registry.close()
                firstSignal shouldBeSameInstanceAs secondSignal

                val first = async(start = CoroutineStart.UNDISPATCHED) {
                    firstSignal.awaitFirstOrNull()
                }
                entered.await()
                val second = async(start = CoroutineStart.UNDISPATCHED) {
                    secondSignal.awaitFirstOrNull()
                }

                first.isCompleted.shouldBeFalse()
                second.isCompleted.shouldBeFalse()
                assertFailsWith<IllegalStateException> { registry.databaseFor(key) }

                release.tryEmitEmpty().isSuccess.shouldBeTrue()
                first.await()
                second.await()
            }
            closeCalls.get() shouldBeEqualTo 1
        } finally {
            release.tryEmitEmpty()
            runCatching { registry.closeSuspending() }
        }
    }

    private fun h2DatabaseConfig(url: String) = io.bluetape4k.exposed.tenant.r2dbc.h2DatabaseConfig(url)

    private fun h2Url(label: String): String =
        "r2dbc:h2:mem:///tenant_${label}_${UUID.randomUUID().toString().replace("-", "")};DB_CLOSE_DELAY=-1;"
}
