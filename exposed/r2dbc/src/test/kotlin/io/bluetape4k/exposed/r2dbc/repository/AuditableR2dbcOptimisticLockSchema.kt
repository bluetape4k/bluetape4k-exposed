package io.bluetape4k.exposed.r2dbc.repository

import io.bluetape4k.exposed.core.auditable.Auditable
import io.bluetape4k.exposed.core.auditable.AuditableLongIdTable
import io.bluetape4k.exposed.core.repository.VersionedRecord as VersionedRecordContract
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.statements.BatchInsertStatement
import org.jetbrains.exposed.v1.r2dbc.insertAndGetId
import java.time.Instant

object AuditableR2dbcOptimisticLockSchema {

    object Table: AuditableLongIdTable("r2dbc_auditable_optimistic_items") {
        val title = varchar("title", 255)
        val version = integer("version").default(0)
    }

    data class Record(
        val id: Long = 0L,
        val title: String,
        override val version: Int = 0,
        override val createdBy: String = "system",
        override val createdAt: Instant? = null,
        override val updatedBy: String? = null,
        override val updatedAt: Instant? = null,
    ): VersionedRecordContract<Int>, Auditable

    object Repository: LongAuditableR2dbcRepository<Record, Table> {
        override val table = Table

        override fun extractId(entity: Record): Long = entity.id

        override suspend fun ResultRow.toEntity(): Record = Record(
            id = this[Table.id].value,
            title = this[Table.title],
            version = this[Table.version],
            createdBy = this[Table.createdBy],
            createdAt = this[Table.createdAt],
            updatedBy = this[Table.updatedBy],
            updatedAt = this[Table.updatedAt],
        )

        override fun BatchInsertStatement.bindSave(entity: Record) {
            this[Table.title] = entity.title
            this[Table.version] = entity.version
        }

        suspend fun insert(title: String = "original", version: Int = 0): Long =
            Table.insertAndGetId {
                it[Table.title] = title
                it[Table.version] = version
            }.value
    }
}
