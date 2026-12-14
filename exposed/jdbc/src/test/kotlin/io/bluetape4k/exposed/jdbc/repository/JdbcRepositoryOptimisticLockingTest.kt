package io.bluetape4k.exposed.jdbc.repository

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.exposed.core.repository.OptimisticLockConflictException
import io.bluetape4k.exposed.core.repository.OptimisticLockMissingRowException
import io.bluetape4k.exposed.jdbc.repository.JdbcOptimisticLockSchema.VersionedRepository
import io.bluetape4k.exposed.jdbc.repository.JdbcOptimisticLockSchema.VersionedTable
import io.bluetape4k.exposed.jdbc.repository.JdbcOptimisticLockSchema.LongVersionedRepository
import io.bluetape4k.exposed.jdbc.repository.JdbcOptimisticLockSchema.LongVersionedTable
import io.bluetape4k.exposed.tests.AbstractExposedTest
import io.bluetape4k.exposed.tests.JdbcTestDbFixture
import io.bluetape4k.exposed.tests.TestDB
import io.bluetape4k.exposed.tests.jdbcTestDbFixture
import io.bluetape4k.exposed.tests.withDb
import io.bluetape4k.exposed.tests.withTables
import io.bluetape4k.junit5.coroutines.runSuspendIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

class JdbcRepositoryOptimisticLockingTest: AbstractExposedTest() {

    private fun writerFixture(testDB: TestDB, key: String): JdbcTestDbFixture<String> =
        jdbcTestDbFixture(key, createDatabase = { configure ->
            Database.connect(
                url = testDB.connection(),
                databaseConfig = DatabaseConfig {
                    testDB.dbConfig(this)
                    configure(this)
                },
                user = testDB.user,
                password = testDB.pass,
                driver = testDB.driver,
            )
        })

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `record overload uses the loaded Int version`(testDB: TestDB) {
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
    fun `record overload preserves stale and missing row exceptions`(testDB: TestDB) {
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
                    record = JdbcOptimisticLockSchema.VersionedRecord(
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
    fun `record overload supports Long versions`(testDB: TestDB) {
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
    fun `optimistic update changes business data and version`(testDB: TestDB) {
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
    fun `stale optimistic update reports the current version`(testDB: TestDB) {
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
    fun `MySQL REPEATABLE_READ conflict reports the latest committed version`() {
        assumeTrue(TestDB.MYSQL_V8 in TestDB.enabledDialects())

        withTables(TestDB.MYSQL_V8, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            val staleFixture = writerFixture(TestDB.MYSQL_V8, "jdbc-optimistic-repeatable-read-stale")
            val winnerFixture = writerFixture(TestDB.MYSQL_V8, "jdbc-optimistic-repeatable-read-winner")
            val snapshotRead = kotlinx.coroutines.CompletableDeferred<Unit>()
            val allowConflictCheck = CountDownLatch(1)

            runSuspendIO {
                val staleTransaction = async(Dispatchers.IO) {
                    withDb(staleFixture, configure = {
                        defaultIsolationLevel = java.sql.Connection.TRANSACTION_REPEATABLE_READ
                    }) {
                        VersionedRepository.findById(id).version shouldBeEqualTo 0
                        snapshotRead.complete(Unit)
                        check(allowConflictCheck.await(10, TimeUnit.SECONDS)) {
                            "winner did not commit before the stale update"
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
                    allowConflictCheck.countDown()
                }
                staleTransaction.await()
            }

            val record = VersionedRepository.findById(id)
            record.title shouldBeEqualTo "winner"
            record.version shouldBeEqualTo 1
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `missing optimistic update target reports a missing row`(testDB: TestDB) {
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
    fun `next version must increase before issuing SQL`(testDB: TestDB) {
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
    fun `two JDBC writers allow only one update for the same version`(testDB: TestDB) {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            val firstFixture = writerFixture(testDB, "jdbc-optimistic-writer-first")
            val secondFixture = writerFixture(testDB, "jdbc-optimistic-writer-second")
            val barrier = CyclicBarrier(2)

            val outcomes = mutableListOf<Result<Unit>>()
            runSuspendIO {
                outcomes += withTimeout(15.seconds) {
                    coroutineScope {
                        listOf(firstFixture, secondFixture).mapIndexed { index, fixture ->
                            async(Dispatchers.IO) {
                                runCatching {
                                    withDb(fixture) {
                                        VersionedRepository.findById(id)
                                        barrier.await(5, TimeUnit.SECONDS)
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
    fun `caller rollback preserves the committed winner after a conflict`(testDB: TestDB) {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            withDb(writerFixture(testDB, "jdbc-optimistic-winner")) {
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "winner"
                }
            }

            withDb(writerFixture(testDB, "jdbc-optimistic-rollback")) {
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
    fun `caller can retry with the freshly read version`(testDB: TestDB) {
        withTables(testDB, VersionedTable) {
            val id = VersionedRepository.insert()
            commit()

            withDb(writerFixture(testDB, "jdbc-optimistic-retry-winner")) {
                VersionedRepository.updateByIdOptimistic(
                    id = id,
                    versionColumn = VersionedTable.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                ) {
                    it[VersionedTable.title] = "first"
                }
            }

            withDb(writerFixture(testDB, "jdbc-optimistic-retry")) {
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
}
