@file:Suppress("TooGenericExceptionCaught")

package io.bluetape4k.exposed.tenant.r2dbc

import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.withContext
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.util.Collections
import java.util.IdentityHashMap
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import org.jetbrains.exposed.v1.core.ExperimentalKeywordApi
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import io.r2dbc.spi.Closeable as R2dbcCloseable

/**
 * tenant key별 Exposed R2DBC resource를 조립하고 exact lookup을 제공하는 framework-neutral
 * registry입니다.
 *
 * [createBorrowed]는 입력 connection-factory registry를 종료하지 않고 Exposed database
 * manager만 해제합니다. [createOwned]는 manager 해제 후 입력 registry의 close signal까지
 * 기다립니다. 두 경로 모두 input registry의 entry ownership 정책을 변경하지 않습니다.
 */
public class TenantR2dbcResourceRegistry<K: Any> private constructor(
    private val resources: Map<K, TenantR2dbcResource>,
    configuredTenants: Set<K>,
    private val connectionFactories: R2dbcConnectionFactoryRegistry<K>,
    private val ownsConnectionFactories: Boolean,
): R2dbcCloseable {

    /** 생성 시점에 복사한 tenant key의 변경 불가능한 insertion-order view입니다. */
    public val configuredTenants: Set<K> = configuredTenants

    private val state = AtomicReference<CloseState>(CloseState.Open)
    private val terminalFailure = AtomicReference<Throwable?>(null)
    private val fatalCloseSignal: Mono<Void> = Mono.error<Void>(
        IllegalStateException(FATAL_CLOSE_MESSAGE),
    ).cache()

    /**
     * 열린 registry에서 tenant의 resource를 정확히 조회합니다.
     *
     * 등록되지 않은 key는 고정 메시지의 [UnknownTenantR2dbcResourceException]으로 실패하고,
     * close가 시작된 뒤의 새 lookup은 고정 메시지의 [IllegalStateException]으로 실패합니다.
     */
    public fun resourceFor(tenant: K): TenantR2dbcResource {
        checkOpen()
        return resources[tenant] ?: throw UnknownTenantR2dbcResourceException()
    }

    /** tenant에 연결된 Exposed database를 반환합니다. */
    public fun databaseFor(tenant: K): R2dbcDatabase = resourceFor(tenant).database

    /**
     * 등록한 Exposed database manager를 해제하고, owned 경로라면 입력 registry도 종료합니다.
     * 동시 호출은 동일한 cached Reactor signal을 공유합니다.
     */
    @Suppress("ReturnCount")
    public override fun close(): Mono<Void> {
        while (true) {
            when (val observed = state.get()) {
                CloseState.Open -> {
                    lateinit var signal: Mono<Void>
                    lateinit var closing: CloseState.Closing
                    signal = Mono.defer { closeResources() }
                        .doOnSuccess {
                            state.compareAndSet(closing, CloseState.ClosedSuccess(signal))
                        }
                        .doOnError { failure ->
                            terminalFailure.compareAndSet(null, failure)
                            state.compareAndSet(
                                closing,
                                if (failure.isFatal()) {
                                    CloseState.ClosedFatal
                                } else {
                                    CloseState.ClosedFailure(signal)
                                },
                            )
                        }
                        .cache()
                    closing = CloseState.Closing(signal)
                    if (state.compareAndSet(observed, closing)) return signal
                }

                is CloseState.Closing -> return observed.signal
                is CloseState.ClosedSuccess -> return observed.signal
                is CloseState.ClosedFailure -> return observed.signal
                CloseState.ClosedFatal -> return fatalCloseSignal
            }
        }
    }

    /**
     * [close] signal이 완료될 때까지 coroutine에서 기다립니다.
     *
     * 호출자가 이미 취소되었거나 정리 중 취소되면 정리는 [NonCancellable] 경계에서 계속하고,
     * 호출자의 [CancellationException]을 primary로 재전파하며 cleanup failure는 suppressed로 보존합니다.
     */
    public suspend fun closeSuspending() {
        val callerContext = currentCoroutineContext()
        val callerJob = callerContext[Job]
        val callerCancellation = AtomicReference<CancellationException?>(null)
        runCatching { callerContext.ensureActive() }
            .exceptionOrNull()
            ?.let { failure -> if (failure is CancellationException) callerCancellation.set(failure) }
        val cancellationHandle = callerJob?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                callerCancellation.compareAndSet(null, cause)
            }
        }

        try {
            val signal = close()
            if (callerCancellation.get() != null) {
                withContext(NonCancellable) {
                    signal.onErrorResume { failure ->
                        val cancellation = callerCancellation.get()
                        if (cancellation == null) {
                            Mono.error<Void>(failure)
                        } else {
                            addSuppressedSafely(cancellation, terminalFailure.get() ?: failure)
                            Mono.empty()
                        }
                    }.awaitFirstOrNull()
                }
                callerContext.ensureActive()
            } else {
                awaitCloseSignal(signal, callerContext, callerCancellation, terminalFailure)
                callerContext.ensureActive()
            }
        } finally {
            cancellationHandle?.dispose()
        }
    }

    private fun checkOpen() {
        check(state.get() is CloseState.Open) { CLOSED_MESSAGE }
    }

    private fun closeResources(): Mono<Void> {
        val failures = FailureAccumulator()
        val unregister = Flux.fromIterable(resources.values.toList().asReversed())
            .concatMap { resource ->
                Mono.defer<Void> {
                    try {
                        TransactionManager.closeAndUnregister(resource.database)
                    } catch (failure: Throwable) {
                        failures.record(failure)
                    }
                    Mono.empty()
                }
            }
            .then()

        val sharedRegistryClose = if (ownsConnectionFactories) {
            Mono.defer { connectionFactories.close() }
                .onErrorResume { failure ->
                    failures.record(failure)
                    Mono.empty()
                }
        } else {
            Mono.empty()
        }

        return unregister
            .then(sharedRegistryClose)
            .then(Mono.defer {
                val primary = failures.finish()
                if (primary == null) {
                    Mono.empty<Void>()
                } else {
                    Mono.error<Void>(primary)
                }
            })
    }

    public companion object {
        /** shared connection-factory registry를 빌려 Exposed resource를 조립합니다. */
        public suspend fun <K: Any> createBorrowed(
            connectionFactories: R2dbcConnectionFactoryRegistry<K>,
            databaseConfigFactory: (K) -> R2dbcDatabaseConfig,
        ): TenantR2dbcResourceRegistry<K> = create(
            connectionFactories = connectionFactories,
            databaseConfigFactory = databaseConfigFactory,
            ownsConnectionFactories = false,
        )

        /** Exposed resource와 shared connection-factory registry를 함께 소유하도록 조립합니다. */
        public suspend fun <K: Any> createOwned(
            connectionFactories: R2dbcConnectionFactoryRegistry<K>,
            databaseConfigFactory: (K) -> R2dbcDatabaseConfig,
        ): TenantR2dbcResourceRegistry<K> = create(
            connectionFactories = connectionFactories,
            databaseConfigFactory = databaseConfigFactory,
            ownsConnectionFactories = true,
        )

        private suspend fun <K: Any> create(
            connectionFactories: R2dbcConnectionFactoryRegistry<K>,
            databaseConfigFactory: (K) -> R2dbcDatabaseConfig,
            ownsConnectionFactories: Boolean,
        ): TenantR2dbcResourceRegistry<K> {
            val resources = LinkedHashMap<K, TenantR2dbcResource>(connectionFactories.keys.size)

            try {
                for (tenant in connectionFactories.keys) {
                    val connectionFactory = connectionFactories[tenant]
                    val databaseConfig = databaseConfigFactory(tenant)
                    val database = R2dbcDatabase.connect(
                        connectionFactory = connectionFactory,
                        databaseConfig = databaseConfig.toBuilder(),
                    )
                    resources[tenant] = DefaultTenantR2dbcResource(connectionFactory, database)
                }
            } catch (failure: Throwable) {
                withContext(NonCancellable) {
                    cleanupAssembly(
                        resources = resources.values.toList().asReversed(),
                        connectionFactories = connectionFactories,
                        ownsConnectionFactories = ownsConnectionFactories,
                        primary = failure,
                    )
                }
                throw failure
            }

            val immutableResources = Collections.unmodifiableMap(LinkedHashMap(resources))
            val immutableTenants = Collections.unmodifiableSet(LinkedHashSet(resources.keys))
            return TenantR2dbcResourceRegistry(
                resources = immutableResources,
                configuredTenants = immutableTenants,
                connectionFactories = connectionFactories,
                ownsConnectionFactories = ownsConnectionFactories,
            )
        }

        private suspend fun <K: Any> cleanupAssembly(
            resources: List<TenantR2dbcResource>,
            connectionFactories: R2dbcConnectionFactoryRegistry<K>,
            ownsConnectionFactories: Boolean,
            primary: Throwable,
        ) {
            resources.forEach { resource ->
                try {
                    TransactionManager.closeAndUnregister(resource.database)
                } catch (failure: Throwable) {
                    if (failure !== primary) primary.addSuppressed(failure)
                }
            }
            if (ownsConnectionFactories) {
                try {
                    connectionFactories.close().awaitFirstOrNull()
                } catch (failure: Throwable) {
                    if (failure !== primary) primary.addSuppressed(failure)
                }
            }
        }
    }
}

private data class DefaultTenantR2dbcResource(
    override val connectionFactory: ConnectionFactory,
    override val database: R2dbcDatabase,
): TenantR2dbcResource

private sealed interface CloseState {
    data object Open: CloseState

    data class Closing(val signal: Mono<Void>): CloseState

    data class ClosedSuccess(val signal: Mono<Void>): CloseState

    data class ClosedFailure(val signal: Mono<Void>): CloseState

    data object ClosedFatal: CloseState
}

private class FailureAccumulator {
    private val failures = ArrayList<Throwable>()
    private val identities = IdentityHashMap<Throwable, Unit>()
    private var primary: Throwable? = null

    fun record(failure: Throwable) {
        if (identities.put(failure, Unit) != null) return
        failures += failure
        val current = primary
        if (current == null || (!current.isFatal() && failure.isFatal())) {
            primary = failure
        }
    }

    fun finish(): Throwable? {
        val selected = primary ?: return null
        val suppressedIdentities = IdentityHashMap<Throwable, Unit>(selected.suppressed.size + failures.size)
        selected.suppressed.forEach { suppressedIdentities[it] = Unit }
        failures.forEach { failure ->
            if (failure !== selected && suppressedIdentities.put(failure, Unit) == null) {
                selected.addSuppressed(failure)
            }
        }
        return selected
    }
}

private fun Throwable.isFatal(): Boolean = this is Error

private fun addSuppressedSafely(primary: Throwable, failure: Throwable) {
    if (primary === failure || primary.suppressed.any { it === failure }) return
    primary.addSuppressed(failure)
}

/** Reactor close subscription이 caller cancellation으로 중단되지 않도록 수동으로 completion을 관찰합니다. */
private suspend fun awaitCloseSignal(
    signal: Mono<Void>,
    callerContext: kotlin.coroutines.CoroutineContext,
    callerCancellation: AtomicReference<CancellationException?>,
    terminalFailure: AtomicReference<Throwable?>,
) {
    suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
        var synchronous = true
        var completed = false
        var synchronousFailure: Throwable? = null
        signal.subscribe(
            {},
            { failure ->
                val cancellation = callerCancellation.get()
                    ?: if (callerContext[Job]?.isActive == false) {
                        runCatching { callerContext.ensureActive() }
                            .exceptionOrNull() as? CancellationException
                    } else {
                        null
                    }
                if (cancellation != null) {
                    callerCancellation.compareAndSet(null, cancellation)
                }
                if (cancellation != null) {
                    addSuppressedSafely(cancellation, terminalFailure.get() ?: failure)
                }
                val terminal = cancellation ?: failure
                if (synchronous) {
                    synchronousFailure = terminal
                } else {
                    continuation.resumeWith(Result.failure(terminal))
                }
            },
            {
                completed = true
                if (!synchronous) {
                    continuation.resumeWith(Result.success(Unit))
                }
            },
        )
        synchronous = false
        synchronousFailure?.let { throw it }
        if (completed) Unit else COROUTINE_SUSPENDED
    }
}

@OptIn(ExperimentalKeywordApi::class)
private fun R2dbcDatabaseConfig.toBuilder(): R2dbcDatabaseConfig.Builder = R2dbcDatabaseConfig.Builder().apply {
    connectionFactoryOptions = this@toBuilder.connectionFactoryOptions
    typeMapping = this@toBuilder.typeMapping
    defaultR2dbcIsolationLevel = this@toBuilder.defaultR2dbcIsolationLevel
    sqlLogger = this@toBuilder.sqlLogger
    useNestedTransactions = this@toBuilder.useNestedTransactions
    defaultFetchSize = this@toBuilder.defaultFetchSize
    defaultMaxAttempts = this@toBuilder.defaultMaxAttempts
    defaultMinRetryDelay = this@toBuilder.defaultMinRetryDelay
    defaultMaxRetryDelay = this@toBuilder.defaultMaxRetryDelay
    defaultReadOnly = this@toBuilder.defaultReadOnly
    defaultQueryTimeout = this@toBuilder.defaultQueryTimeout
    warnLongQueriesDuration = this@toBuilder.warnLongQueriesDuration
    maxEntitiesToStoreInCachePerEntity = this@toBuilder.maxEntitiesToStoreInCachePerEntity
    keepLoadedReferencesOutOfTransaction = this@toBuilder.keepLoadedReferencesOutOfTransaction
    explicitDialect = this@toBuilder.explicitDialect
    defaultSchema = this@toBuilder.defaultSchema
    logTooMuchResultSetsThreshold = this@toBuilder.logTooMuchResultSetsThreshold
    preserveKeywordCasing = this@toBuilder.preserveKeywordCasing
    preserveIdentifierCasing = this@toBuilder.preserveIdentifierCasing
    dispatcher = this@toBuilder.dispatcher
}

private const val CLOSED_MESSAGE = "Tenant R2DBC resource registry is closed."
private const val FATAL_CLOSE_MESSAGE = "Tenant R2DBC resource registry closed after a fatal cleanup failure."
