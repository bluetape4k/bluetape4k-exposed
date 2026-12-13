package io.bluetape4k.exposed.jdbc.repository

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.exposed.core.repository.OptimisticLockConflictException
import io.bluetape4k.exposed.core.repository.OptimisticLockMissingRowException
import io.bluetape4k.exposed.jdbc.repository.JdbcOptimisticLockSchema.VersionedRepository
import io.bluetape4k.exposed.jdbc.repository.JdbcOptimisticLockSchema.VersionedTable
import io.bluetape4k.exposed.tests.AbstractExposedTest
import io.bluetape4k.exposed.tests.TestDB
import io.bluetape4k.exposed.tests.withTables
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class JdbcRepositoryOptimisticLockingTest: AbstractExposedTest() {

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
}
