package io.bluetape4k.exposed.r2dbc.repository

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.exposed.core.repository.OptimisticLockConflictException
import io.bluetape4k.exposed.core.repository.OptimisticLockMissingRowException
import io.bluetape4k.exposed.r2dbc.tests.R2dbcTestDbFixture
import io.bluetape4k.exposed.r2dbc.repository.R2dbcOptimisticLockSchema.VersionedRepository
import io.bluetape4k.exposed.r2dbc.repository.R2dbcOptimisticLockSchema.VersionedTable
import io.bluetape4k.exposed.r2dbc.repository.R2dbcOptimisticLockSchema.LongVersionedRepository
import io.bluetape4k.exposed.r2dbc.repository.R2dbcOptimisticLockSchema.LongVersionedTable
import io.bluetape4k.exposed.r2dbc.tests.AbstractExposedR2dbcTest
import io.bluetape4k.exposed.r2dbc.tests.TestDB
import io.bluetape4k.exposed.r2dbc.tests.r2dbcTestDbFixture
import io.bluetape4k.exposed.r2dbc.tests.withDb
import io.bluetape4k.exposed.r2dbc.tests.withTables
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.r2dbc.spi.IsolationLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.update
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class R2dbcRepositoryOptimisticLockingTest: AbstractExposedR2dbcTest() {

    private fun writerFixture(
        testDB: TestDB,
        key: String,
        isolationLevel: IsolationLevel? = null,
    ): R2dbcTestDbFixture<String> =
        r2dbcTestDbFixture(key, createDatabase = {
            testDB.beforeConnection()
            R2dbcDatabase.connect(
                databaseConfig = R2dbcDatabaseConfig {
                    setUrl(testDB.connection())
                    testDB.dbConfig(this)
                    if (isolationLevel != null) {
                        defaultR2dbcIsolationLevel = isolationLevel
                    }
                }
            )
        })

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `record overload uses the loaded Int version`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            val loaded = VersionedRepository.findById(id)

            val affected = VersionedRepository.updateByIdOptimistic(
                record = loaded,
                versionColumn = VersionedTable.version,
                nextVersion = loaded.version + 1,
            ) {
                it[VersionedTable.title] = "record-overload"
            }

            affected shouldBeEqualTo 1
            VersionedRepository.findById(id).version shouldBeEqualTo 1
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `record overload preserves stale and missing row exceptions`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            val stale = VersionedRepository.findById(id)
            VersionedRepository.updateByIdOptimistic(
                record = stale,
                versionColumn = VersionedTable.version,
                nextVersion = stale.version + 1,
            ) {
                it[VersionedTable.title] = "winner"
            }

            assertFailsWith<OptimisticLockConflictException> {
                VersionedRepository.updateByIdOptimistic(
                    record = stale,
                    versionColumn = VersionedTable.version,
                    nextVersion = stale.version + 1,
                ) {
                    it[VersionedTable.title] = "stale"
                }
            }

            assertFailsWith<OptimisticLockMissingRowException> {
                VersionedRepository.updateByIdOptimistic(
                    record = R2dbcOptimisticLockSchema.VersionedRecord(
                        id = 999L,
                        title = "missing",
                        version = 0,
                    ),
                    versionColumn = VersionedTable.version,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "missing"
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `record overload supports Long versions`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, LongVersionedTable) {
            val id = LongVersionedRepository.insert()
            val loaded = LongVersionedRepository.findById(id)

            LongVersionedRepository.updateByIdOptimistic(
                record = loaded,
                versionColumn = LongVersionedTable.version,
                nextVersion = loaded.version + 1L,
            ) {
                it[LongVersionedTable.title] = "long-record-overload"
            }

            LongVersionedRepository.findById(id).version shouldBeEqualTo 1L
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `optimistic update changes business data and version`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()

            val affected = VersionedRepository.updateByIdOptimistic(
                id = id,
                versionColumn = VersionedTable.version,
                expectedVersion = 0,
                nextVersion = 1,
            ) {
                it[VersionedTable.title] = "updated"
            }

            affected shouldBeEqualTo 1
            val record = VersionedRepository.findById(id)
            record.title shouldBeEqualTo "updated"
            record.version shouldBeEqualTo 1
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `stale optimistic update reports the current version`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            VersionedRepository.updateByIdOptimistic(
                id = id,
                versionColumn = VersionedTable.version,
                expectedVersion = 0,
                nextVersion = 1,
            ) {
                it[VersionedTable.title] = "winner"
            }

            val exception = assertFailsWith<OptimisticLockConflictException> {
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "stale"
                }
            }

            exception.entityId shouldBeEqualTo id
            exception.expectedVersion shouldBeEqualTo 0
            exception.actualVersion shouldBeEqualTo 1
            val record = VersionedRepository.findById(id)
            record.title shouldBeEqualTo "winner"
            record.version shouldBeEqualTo 1
        }
    }

    @Test
    fun `MySQL REPEATABLE_READ conflict reports the latest committed version`() = runSuspendIO {
        assumeTrue(TestDB.MYSQL_V8 in TestDB.enabledDialects())

        withTables(TestDB.MYSQL_V8, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            val staleFixture = writerFixture(
                TestDB.MYSQL_V8,
                "r2dbc-optimistic-repeatable-read-stale",
                IsolationLevel.REPEATABLE_READ,
            )
            val winnerFixture = writerFixture(TestDB.MYSQL_V8, "r2dbc-optimistic-repeatable-read-winner")
            val snapshotRead = CompletableDeferred<Unit>()
            val allowConflictCheck = CompletableDeferred<Unit>()

            val staleTransaction = async(Dispatchers.IO) {
                withDb(staleFixture) {
                    VersionedRepository.findById(id).version shouldBeEqualTo 0
                    snapshotRead.complete(Unit)
                    withTimeout(10.seconds) { allowConflictCheck.await() }

                    val exception = assertFailsWith<OptimisticLockConflictException> {
                        VersionedRepository.updateByIdOptimistic(
                            id = id,
                            versionColumn = VersionedTable.version,
                            expectedVersion = 0,
                            nextVersion = 1,
                        ) {
                            it[VersionedTable.title] = "stale"
                        }
                    }

                    exception.actualVersion shouldBeEqualTo 1
                    rollback()
                }
            }

            withTimeout(10.seconds) { snapshotRead.await() }
            try {
                async(Dispatchers.IO) {
                    withDb(winnerFixture) {
                        VersionedRepository.updateByIdOptimistic(
                            id = id,
                            versionColumn = VersionedTable.version,
                            expectedVersion = 0,
                            nextVersion = 1,
                        ) {
                            it[VersionedTable.title] = "winner"
                        }
                    }
                }.await()
            } finally {
                allowConflictCheck.complete(Unit)
            }
            staleTransaction.await()

            val record = VersionedRepository.findById(id)
            record.title shouldBeEqualTo "winner"
            record.version shouldBeEqualTo 1
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `missing optimistic update target reports a missing row`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val exception = assertFailsWith<OptimisticLockMissingRowException> {
                VersionedRepository.updateByIdOptimistic(
                    id = 999L,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "missing"
                }
            }

            exception.entityId shouldBeEqualTo 999L
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `next version must increase before issuing SQL`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()

            assertFailsWith<IllegalArgumentException> {
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 1,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "invalid"
                }
            }

            val record = VersionedRepository.findById(id)
            record.title shouldBeEqualTo "original"
            record.version shouldBeEqualTo 0
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `two R2DBC writers allow only one update for the same version`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            val firstFixture = writerFixture(testDB, "r2dbc-optimistic-writer-first")
            val secondFixture = writerFixture(testDB, "r2dbc-optimistic-writer-second")
            val firstReady = kotlinx.coroutines.CompletableDeferred<Unit>()
            val secondReady = kotlinx.coroutines.CompletableDeferred<Unit>()

            val outcomes = withTimeout(15.seconds) {
                coroutineScope {
                    listOf(firstFixture, secondFixture).mapIndexed { index, fixture ->
                        async(Dispatchers.IO) {
                            runCatching {
                                withDb(fixture) {
                                    VersionedRepository.findById(id)
                                    if (index == 0) {
                                        firstReady.complete(Unit)
                                        secondReady.await()
                                    } else {
                                        secondReady.complete(Unit)
                                        firstReady.await()
                                    }
                                    VersionedRepository.updateByIdOptimistic(
                                        id = id,
                                        versionColumn = VersionedTable.version,
                                        expectedVersion = 0,
                                        nextVersion = 1,
                                    ) {
                                        it[VersionedTable.title] = "writer-$index"
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
            }

            outcomes.count { it.isSuccess } shouldBeEqualTo 1
            outcomes.count { it.exceptionOrNull() is OptimisticLockConflictException } shouldBeEqualTo 1
            val record = VersionedRepository.findById(id)
            record.version shouldBeEqualTo 1
            (record.title in setOf("writer-0", "writer-1")).shouldBeTrue()
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `caller rollback preserves the committed winner after a conflict`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            withDb(writerFixture(testDB, "r2dbc-optimistic-winner")) {
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "winner"
                }
            }

            withDb(writerFixture(testDB, "r2dbc-optimistic-rollback")) {
                VersionedTable.update({ VersionedTable.id eq id }) {
                    it[VersionedTable.title] = "uncommitted"
                }
                assertFailsWith<OptimisticLockConflictException> {
                    VersionedRepository.updateByIdOptimistic(
                        id = id,
                        versionColumn = VersionedTable.version,
                        expectedVersion = 0,
                        nextVersion = 1,
                    ) {
                        it[VersionedTable.title] = "stale"
                    }
                }
                rollback()
            }

            val record = VersionedRepository.findById(id)
            record.title shouldBeEqualTo "winner"
            record.version shouldBeEqualTo 1
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `caller can retry with the freshly read version`(testDB: TestDB) = runSuspendIO {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            withDb(writerFixture(testDB, "r2dbc-optimistic-retry-winner")) {
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "first"
                }
            }

            withDb(writerFixture(testDB, "r2dbc-optimistic-retry")) {
                val latest = VersionedRepository.findById(id)
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = latest.version,
                    nextVersion = latest.version + 1,
                ) {
                    it[VersionedTable.title] = "retry"
                }
            }

            val record = VersionedRepository.findById(id)
            record.title shouldBeEqualTo "retry"
            record.version shouldBeEqualTo 2
        }
    }

    @Test
    fun `cancellation thrown by the update callback is propagated unchanged`() = runSuspendIO {
        withTables(TestDB.H2, VersionedTable) {
            val id = VersionedRepository.insert()
            val cancellation = CancellationException("optimistic update cancelled")

            val observed = assertFailsWith<CancellationException> {
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                ) {
                    throw cancellation
                }
            }

            observed shouldBeSameInstanceAs cancellation
        }
    }
}
