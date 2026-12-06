package io.bluetape4k.spring.data.exposed.r2dbc.repository.support

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeInstanceOf
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.logging.coroutines.KLoggingChannel
import io.bluetape4k.logging.debug
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction
import org.springframework.dao.InvalidDataAccessApiUsageException
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.util.concurrent.CountDownLatch
import kotlin.test.Test

class R2dbcTransactionLeaseTest {

    companion object: KLoggingChannel()

    @Test
    fun `same lease rejects overlapping terminal and releases after success`() = runSuspendIO {
        val lease = R2dbcTransactionLease()

        lease.withLease {
            assertFailsWith<InvalidDataAccessApiUsageException> {
                lease.withLease { }
            }
        }.shouldBeInstanceOf<InvalidDataAccessApiUsageException>()

        lease.withLease { } shouldBeEqualTo Unit
    }

    @Test
    fun `ordinary failure and cancellation release lease without wrapping`() = runSuspendIO {
        val lease = R2dbcTransactionLease()
        val failure = IllegalStateException("failure")

        assertFailsWith<IllegalStateException> {
            lease.withLease { throw failure }
        } shouldBeSameInstanceAs failure
        lease.withLease { } shouldBeEqualTo Unit

        val cancellation = CancellationException("cancel")
        val thrownCancellation = assertFailsWith<CancellationException> {
            lease.withLease { throw cancellation }
        }

        log.debug { "thrownCancellation=$thrownCancellation" }
        thrownCancellation shouldBeSameInstanceAs cancellation

        lease.withLease { } shouldBeEqualTo Unit
    }

    @Test
    fun `registry uses explicit lock instead of synchronized monitor`() {
        val method = R2dbcTransactionLeaseRegistry::class.java.getDeclaredMethod(
            "leaseFor",
            R2dbcTransaction::class.java,
        )

        Modifier.isSynchronized(method.modifiers).shouldBeFalse()
    }

    @Test
    fun `same transaction keeps identity lease and different transactions do not share`() {
        val firstTransaction = mockk<R2dbcTransaction>()
        val secondTransaction = mockk<R2dbcTransaction>()

        val firstLease = R2dbcTransactionLeaseRegistry.leaseFor(firstTransaction)
        R2dbcTransactionLeaseRegistry.leaseFor(firstTransaction) shouldBeSameInstanceAs firstLease
        (R2dbcTransactionLeaseRegistry.leaseFor(secondTransaction) === firstLease).shouldBeFalse()
    }

    @Test
    fun `concurrent lease lookup returns one identity lease`() = runSuspendIO {
        val transaction = mockk<R2dbcTransaction>()
        val workers = 16
        val ready = CountDownLatch(workers)
        val start = CountDownLatch(1)

        val leases = coroutineScope {
            (0 until workers).map {
                async(IO) {
                    ready.countDown()
                    start.await()
                    R2dbcTransactionLeaseRegistry.leaseFor(transaction)
                }
            }.also {
                ready.await()
                start.countDown()
            }.awaitAll()
        }

        val first = leases.first()
        leases.all { it === first }.shouldBeTrue()
    }

    @Test
    fun `stale weak reference is removed on the next lookup`() {
        val staleTransaction = mockk<R2dbcTransaction>()
        val freshTransaction = mockk<R2dbcTransaction>()
        val before = registryEntries().size

        R2dbcTransactionLeaseRegistry.leaseFor(staleTransaction)
        val afterAdd = registryEntries().size
        afterAdd shouldBeEqualTo before + 1

        clearTransactionReference(staleTransaction)
        R2dbcTransactionLeaseRegistry.leaseFor(freshTransaction)

        registryEntries().size shouldBeEqualTo afterAdd
    }

    private fun registryEntries(): MutableList<Any> {
        val field = R2dbcTransactionLeaseRegistry::class.java.getDeclaredField("entries")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return field.get(R2dbcTransactionLeaseRegistry) as MutableList<Any>
    }

    private fun clearTransactionReference(transaction: R2dbcTransaction) {
        val entry = registryEntries().single { entry ->
            val referenceField = entry.javaClass.getDeclaredField("transaction")
            referenceField.isAccessible = true
            referenceField.get(entry) is WeakReference<*> &&
                (referenceField.get(entry) as WeakReference<*>).get() === transaction
        }
        val referenceField = entry.javaClass.getDeclaredField("transaction")
        referenceField.isAccessible = true
        (referenceField.get(entry) as WeakReference<*>).clear()
    }
}
