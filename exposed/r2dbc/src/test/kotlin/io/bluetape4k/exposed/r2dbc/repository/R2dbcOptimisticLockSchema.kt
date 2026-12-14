package io.bluetape4k.exposed.r2dbc.repository

import io.bluetape4k.exposed.core.repository.VersionedRecord as VersionedRecordContract
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.statements.BatchInsertStatement
import org.jetbrains.exposed.v1.r2dbc.insertAndGetId
import java.io.Serializable

object R2dbcOptimisticLockSchema {

    object VersionedTable: LongIdTable("r2dbc_optimistic_lock_items") {
        val title = varchar("title", 255)
        val version = integer("version").default(0)
    }

    data class VersionedRecord(
        val id: Long = 0L,
        val title: String,
        override val version: Int = 0,
    ): VersionedRecordContract<Int>, Serializable {
        companion object {
            private const val serialVersionUID = 1L
        }
    }

    object VersionedRepository: LongR2dbcRepository<VersionedRecord> {
        override val table = VersionedTable

        override fun extractId(entity: VersionedRecord): Long = entity.id

        override suspend fun ResultRow.toEntity(): VersionedRecord = VersionedRecord(
            id = this[VersionedTable.id].value,
            title = this[VersionedTable.title],
            version = this[VersionedTable.version],
        )

        override fun BatchInsertStatement.bindSave(entity: VersionedRecord) {
            this[VersionedTable.title] = entity.title
            this[VersionedTable.version] = entity.version
        }

        suspend fun insert(record: VersionedRecord = VersionedRecord(title = "original")): Long =
            VersionedTable.insertAndGetId {
                it[title] = record.title
                it[version] = record.version
            }.value
    }

    object LongVersionedTable: LongIdTable("r2dbc_long_optimistic_lock_items") {
        val title = varchar("title", 255)
        val version = long("version").default(0L)
    }

    data class LongVersionedRecord(
        val id: Long = 0L,
        val title: String,
        override val version: Long = 0L,
    ): VersionedRecordContract<Long>, Serializable {
        companion object {
            private const val serialVersionUID = 1L
        }
    }

    object LongVersionedRepository: LongR2dbcRepository<LongVersionedRecord> {
        override val table = LongVersionedTable

        override fun extractId(entity: LongVersionedRecord): Long = entity.id

        override suspend fun ResultRow.toEntity(): LongVersionedRecord = LongVersionedRecord(
            id = this[LongVersionedTable.id].value,
            title = this[LongVersionedTable.title],
            version = this[LongVersionedTable.version],
        )

        override fun BatchInsertStatement.bindSave(entity: LongVersionedRecord) {
            this[LongVersionedTable.title] = entity.title
            this[LongVersionedTable.version] = entity.version
        }

        suspend fun insert(record: LongVersionedRecord = LongVersionedRecord(title = "original")): Long =
            LongVersionedTable.insertAndGetId {
                it[title] = record.title
                it[version] = record.version
            }.value
    }
}
