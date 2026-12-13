package io.bluetape4k.exposed.jdbc.repository

import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.statements.BatchInsertStatement
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import java.io.Serializable

object JdbcOptimisticLockSchema {

    object VersionedTable: LongIdTable("jdbc_optimistic_lock_items") {
        val title = varchar("title", 255)
        val version = integer("version").default(0)
    }

    data class VersionedRecord(
        val id: Long = 0L,
        val title: String,
        val version: Int = 0,
    ): Serializable {
        companion object {
            private const val serialVersionUID = 1L
        }
    }

    object VersionedRepository: LongJdbcRepository<VersionedRecord> {
        override val table = VersionedTable

        override fun extractId(entity: VersionedRecord): Long = entity.id

        override fun ResultRow.toEntity(): VersionedRecord = VersionedRecord(
            id = this[VersionedTable.id].value,
            title = this[VersionedTable.title],
            version = this[VersionedTable.version],
        )

        override fun BatchInsertStatement.bindSave(entity: VersionedRecord) {
            this[VersionedTable.title] = entity.title
            this[VersionedTable.version] = entity.version
        }

        fun insert(record: VersionedRecord = VersionedRecord(title = "original")): Long =
            VersionedTable.insertAndGetId {
                it[title] = record.title
                it[version] = record.version
            }.value
    }
}
