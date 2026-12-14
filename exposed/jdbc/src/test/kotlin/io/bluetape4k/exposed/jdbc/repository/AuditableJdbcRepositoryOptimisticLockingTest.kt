package io.bluetape4k.exposed.jdbc.repository

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.exposed.core.repository.OptimisticLockConflictException
import io.bluetape4k.exposed.core.repository.OptimisticLockMissingRowException
import io.bluetape4k.exposed.jdbc.repository.AuditableJdbcOptimisticLockSchema.Repository
import io.bluetape4k.exposed.jdbc.repository.AuditableJdbcOptimisticLockSchema.Table
import io.bluetape4k.exposed.tests.AbstractExposedTest
import io.bluetape4k.exposed.tests.TestDB
import io.bluetape4k.exposed.tests.withTables
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class AuditableJdbcRepositoryOptimisticLockingTest: AbstractExposedTest() {

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `audited optimistic update changes business version and audit fields atomically`(testDB: TestDB) {
        withTables(testDB, Table) {
            val id = Repository.insert()

            val affected = Repository.auditedUpdateByIdOptimistic(
                id = id,
                versionColumn = Table.version,
                expectedVersion = 0,
                nextVersion = 1,
                updatedBy = "editor",
            ) {
                it[Table.title] = "updated"
            }

            affected shouldBeEqualTo 1
            val record = Repository.findById(id)
            record.title shouldBeEqualTo "updated"
            record.version shouldBeEqualTo 1
            record.updatedBy shouldBeEqualTo "editor"
            record.updatedAt.shouldNotBeNull()
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `record overload uses its version and keeps audit fields unchanged after conflict`(testDB: TestDB) {
        withTables(testDB, Table) {
            val id = Repository.insert()
            val stale = Repository.findById(id)

            Repository.auditedUpdateByIdOptimistic(
                record = stale,
                versionColumn = Table.version,
                nextVersion = 1,
                updatedBy = "winner",
            ) {
                it[Table.title] = "winner"
            }
            val winner = Repository.findById(id)
            val winnerUpdatedAt = winner.updatedAt.shouldNotBeNull()

            val exception = assertFailsWith<OptimisticLockConflictException> {
                Repository.auditedUpdateByIdOptimistic(
                    record = stale,
                    versionColumn = Table.version,
                    nextVersion = 1,
                    updatedBy = "stale",
                ) {
                    it[Table.title] = "stale"
                }
            }

            exception.entityId shouldBeEqualTo id
            val unchanged = Repository.findById(id)
            unchanged.title shouldBeEqualTo "winner"
            unchanged.version shouldBeEqualTo 1
            unchanged.updatedBy shouldBeEqualTo "winner"
            unchanged.updatedAt shouldBeEqualTo winnerUpdatedAt
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `audited optimistic update reports a missing row without creating audit state`(testDB: TestDB) {
        withTables(testDB, Table) {
            val exception = assertFailsWith<OptimisticLockMissingRowException> {
                Repository.auditedUpdateByIdOptimistic(
                    id = 999L,
                    versionColumn = Table.version,
                    expectedVersion = 0,
                    nextVersion = 1,
                    updatedBy = "missing",
                ) {
                    it[Table.title] = "missing"
                }
            }

            exception.entityId shouldBeEqualTo 999L
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `audited optimistic update preserves caller rollback boundary`(testDB: TestDB) {
        withTables(testDB, Table) {
            val id = Repository.insert()
            val stale = Repository.findById(id)

            Repository.auditedUpdateByIdOptimistic(
                record = stale,
                versionColumn = Table.version,
                nextVersion = 1,
                updatedBy = "winner",
            ) {
                it[Table.title] = "winner"
            }
            commit()

            assertFailsWith<OptimisticLockConflictException> {
                Repository.auditedUpdateByIdOptimistic(
                    record = stale,
                    versionColumn = Table.version,
                    nextVersion = 1,
                    updatedBy = "stale",
                ) {
                    it[Table.title] = "stale"
                }
            }
            rollback()

            val unchanged = Repository.findById(id)
            unchanged.title shouldBeEqualTo "winner"
            unchanged.version shouldBeEqualTo 1
            unchanged.updatedBy shouldBeEqualTo "winner"
        }
    }
}
