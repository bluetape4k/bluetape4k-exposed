package io.bluetape4k.exposed.dao.versioned

import io.bluetape4k.exposed.core.auditable.Auditable
import io.bluetape4k.exposed.core.auditable.UserContext
import io.bluetape4k.exposed.core.repository.OptimisticLockConflictException
import io.bluetape4k.exposed.core.repository.OptimisticLockMissingRowException
import io.bluetape4k.exposed.dao.idEquals
import io.bluetape4k.exposed.dao.idHashCode
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IdTable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateStatement
import org.jetbrains.exposed.v1.core.vendors.MysqlDialect
import org.jetbrains.exposed.v1.core.vendors.currentDialect
import org.jetbrains.exposed.v1.dao.Entity
import org.jetbrains.exposed.v1.dao.EntityBatchUpdate
import org.jetbrains.exposed.v1.dao.EntityChangeType
import org.jetbrains.exposed.v1.dao.registerChange
import org.jetbrains.exposed.v1.dao.entityCache
import org.jetbrains.exposed.v1.javatime.CurrentTimestamp
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.time.Instant

/**
 * DAO Entity가 제공하는 낙관적 잠금 version 계약입니다.
 *
 * [version]은 DB에서 읽은 기준 값이며, [nextVersion]은 성공한 UPDATE에 기록할
 * 다음 값입니다. 구현체는 version column을 직접 변경하지 않고, 업무 필드만
 * 평소처럼 Entity property에 대입한 뒤 단건 [Entity.flush]를 호출해야 합니다.
 *
 * `EntityBatchUpdate`에는 행별 version predicate를 표현할 수 없으므로 저장된
 * versioned Entity의 batch flush는 지원하지 않습니다. [VersionedEntityBase]를
 * 사용하면 이 경계가 자동으로 적용됩니다.
 *
 * @param V version 타입
 */
interface VersionedEntity<V: Comparable<V>> {
    /** 조건부 UPDATE에 사용할 version column입니다. nullable column은 지원하지 않습니다. */
    val versionColumn: Column<V>

    /** 호출자가 읽은 기준 version입니다. */
    val version: V

    /** 성공한 update에 기록할 다음 version을 계산합니다. */
    fun nextVersion(currentVersion: V): V
}
/**
 * [VersionedEntity]의 원자적 단건 flush를 제공하는 Exposed DAO 베이스 클래스입니다.
 *
 * 저장된 Entity는 다음 SQL 의미로 갱신됩니다.
 *
 * ```sql
 * UPDATE table
 * SET business_columns = ?, version = nextVersion
 * WHERE id = ? AND version = expectedVersion
 * ```
 *
 * 영향을 받은 행이 없으면 같은 transaction에서 현재 version을 진단해
 * [OptimisticLockConflictException] 또는 [OptimisticLockMissingRowException]을
 * 던집니다. 예외 시 pending [Entity.writeValues]와 기존 version은 보존되며,
 * 호출자가 [Entity.refresh] 또는 rollback/retry를 결정합니다.
 *
 * @param ID 식별자 타입
 * @param V version 타입
 * @param id Entity 식별자
 * @param versionColumn non-null version column
 */
abstract class VersionedEntityBase<ID: Any, V: Comparable<V>>(
    id: EntityID<ID>,
    final override val versionColumn: Column<V>,
): Entity<ID>(id), VersionedEntity<V> {

    /**
     * Entity를 flush합니다.
     *
     * 신규 Entity는 upstream Exposed INSERT 경로를 사용합니다. 저장된 Entity는
     * version 조건부 단건 UPDATE만 사용하며, persisted batch flush는 명시적으로
     * 거부합니다.
     */
    override fun flush(batch: EntityBatchUpdate?): Boolean {
        return when {
            isNewVersionedEntity() -> super.flush(batch)
            writeValues.isEmpty() -> false
            batch != null -> flushVersionedEntity(batch)
            else -> {
                check(isPersistedVersionedEntity()) {
                    "VersionedEntity must be managed by the current EntityCache before flush()"
                }
                flushVersionedEntity()
            }
        }
    }

    /** 신규 INSERT로 위임할 Entity인지 판별합니다. custom ID는 필요하면 override합니다. */
    protected open fun isNewVersionedEntity(): Boolean = id._value == null

    /** 현재 transaction cache에 저장된 Entity인지 확인합니다. */
    protected fun isPersistedVersionedEntity(): Boolean {
        val idValue = id._value ?: return false
        return TransactionManager.current().entityCache.data[klass.table]?.get(idValue) === this
    }

    /**
     * Versioned Entity의 UPDATE body를 확장하는 protected helper입니다.
     *
     * [configure]는 version assignment 뒤가 아니라 business/audit assignment로
     * 사용해야 하며, version column은 helper가 마지막에 소유합니다.
     */
    protected fun flushVersionedEntity(
        batch: EntityBatchUpdate? = null,
        refreshAfterUpdate: Boolean = false,
        configure: IdTable<ID>.(UpdateStatement) -> Unit = {},
    ): Boolean = flushVersionedEntityInternal(
        entity = this,
        versioned = this,
        batch = batch,
        refreshAfterUpdate = refreshAfterUpdate,
        configure = configure,
    )

    override fun equals(other: Any?): Boolean = idEquals(other)
    override fun hashCode(): Int = idHashCode()
}

/**
 * [VersionedEntityBase]에 [Auditable] 필드와 DB timestamp 갱신을 결합한 베이스입니다.
 *
 * 저장된 Entity의 성공한 UPDATE는 업무 필드, version, `updatedBy`,
 * `updatedAt = CURRENT_TIMESTAMP`를 하나의 SQL 문에 기록합니다. 성공 후
 * [Entity.refresh]를 호출해 DB가 결정한 timestamp와 version을 in-memory cache에
 * 반영합니다. 기존 [AuditableEntity]와 달리 이 클래스는 version column과
 * `updatedAt` column을 생성자에서 명시적으로 받습니다.
 *
 * @param ID 식별자 타입
 * @param V version 타입
 */
abstract class VersionedAuditableEntity<ID: Any, V: Comparable<V>>(
    id: EntityID<ID>,
    versionColumn: Column<V>,
    private val updatedAtColumn: Column<Instant?>,
): VersionedEntityBase<ID, V>(id, versionColumn), Auditable {

    abstract override var createdBy: String
    abstract override var createdAt: Instant?
    abstract override var updatedBy: String?
    abstract override var updatedAt: Instant?

    override fun isNewVersionedEntity(): Boolean = id._value == null || createdAt == null

    override fun flush(batch: EntityBatchUpdate?): Boolean {
        return when {
            isNewVersionedEntity() -> {
                createdBy = UserContext.getCurrentUser()
                super.flush(batch)
            }
            writeValues.isEmpty() -> false
            batch != null -> flushVersionedEntity(batch)
            else -> {
                check(isPersistedVersionedEntity()) {
                    "VersionedAuditableEntity must be managed by the current EntityCache before flush()"
                }
                updatedBy = UserContext.getCurrentUser()
                flushVersionedEntity(
                    refreshAfterUpdate = true,
                    configure = { statement -> statement[updatedAtColumn] = CurrentTimestamp },
                )
            }
        }
    }
}

/**
 * public Entity API만 사용해 version 조건부 UPDATE를 수행합니다.
 *
 * Exposed internal lifecycle guard를 호출하지 않기 위해 pending write를 복사한
 * 뒤 잠시 비우고 statement를 실행합니다. statement interceptor가 같은 Entity를
 * 재귀적으로 batch flush하려 해도 빈 write set만 관찰하며, 성공/실패 후 원래
 * Entity state가 public [Entity.storeWrittenValues] 또는 원본 write 복원으로
 * 정리됩니다.
 */
private fun <ID: Any, V: Comparable<V>, E> flushVersionedEntityInternal(
    entity: E,
    versioned: VersionedEntity<V>,
    batch: EntityBatchUpdate?,
    refreshAfterUpdate: Boolean,
    configure: IdTable<ID>.(UpdateStatement) -> Unit,
): Boolean where E: Entity<ID> = when {
    batch != null -> flushVersionedBatch(entity)
    entity.writeValues.isEmpty() -> false
    else -> flushVersionedEntitySingle(entity, versioned, refreshAfterUpdate, configure)
}

private fun <ID: Any, E> flushVersionedBatch(entity: E): Boolean where E: Entity<ID> {
    if (entity.writeValues.isNotEmpty()) {
        throw UnsupportedOperationException(
            "Persisted VersionedEntity does not support EntityBatchUpdate; call flush() explicitly",
        )
    }
    return false
}

private fun <ID: Any, V: Comparable<V>, E> flushVersionedEntitySingle(
    entity: E,
    versioned: VersionedEntity<V>,
    refreshAfterUpdate: Boolean,
    configure: IdTable<ID>.(UpdateStatement) -> Unit,
): Boolean where E: Entity<ID> {

    @Suppress("UNCHECKED_CAST")
    val versionColumn = versioned.versionColumn as Column<Any?>
    require(versionColumn !in entity.writeValues) {
        "VersionedEntity.version must be read-only; do not assign version directly"
    }

    val expectedVersion = versioned.version
    val nextVersion = versioned.nextVersion(expectedVersion)
    require(nextVersion > expectedVersion) {
        "nextVersion must be greater than expectedVersion: expected=$expectedVersion, next=$nextVersion"
    }

    val pendingWrites = LinkedHashMap(entity.writeValues)
    entity.writeValues.clear()
    val table = entity.klass.table
    var restored = false

    fun restorePendingWrites() {
        if (restored) return
        entity.writeValues.putAll(pendingWrites)
        restored = true
    }

    val affectedRows = executeVersionedUpdate(
        entity = entity,
        versioned = versioned,
        expectedVersion = expectedVersion,
        nextVersion = nextVersion,
        pendingWrites = pendingWrites,
        table = table,
        configure = configure,
        restorePendingWrites = ::restorePendingWrites,
    )

    if (affectedRows == 0) {
        throwOptimisticLockFailure(
            entity = entity,
            versioned = versioned,
            expectedVersion = expectedVersion,
            restorePendingWrites = ::restorePendingWrites,
        )
    }

    if (refreshAfterUpdate) {
        entity.refresh(flush = false)
    } else {
        entity.writeValues.putAll(pendingWrites)
        @Suppress("UNCHECKED_CAST")
        entity.writeValues[versioned.versionColumn as Column<Any?>] = nextVersion
        entity.storeWrittenValues()
    }
    TransactionManager.current().registerChange(entity.klass, entity.id, EntityChangeType.Updated)
    return true
}

@Suppress("TooGenericExceptionCaught")
private fun <ID: Any, V: Comparable<V>, E> executeVersionedUpdate(
    entity: E,
    versioned: VersionedEntity<V>,
    expectedVersion: V,
    nextVersion: V,
    pendingWrites: Map<Column<Any?>, Any?>,
    table: IdTable<ID>,
    configure: IdTable<ID>.(UpdateStatement) -> Unit,
    restorePendingWrites: () -> Unit,
): Int where E: Entity<ID> = try {
    table.update(where = { (table.id eq entity.id) and (versioned.versionColumn eq expectedVersion) }) {
        for ((column, value) in pendingWrites) {
            it[column] = value
        }
        configure(table, it)
        it[versioned.versionColumn] = nextVersion
    }
} catch (cause: Throwable) {
    restorePendingWrites()
    throw cause
}

@Suppress("TooGenericExceptionCaught", "ThrowsCount")
private fun <ID: Any, V: Comparable<V>, E> throwOptimisticLockFailure(
    entity: E,
    versioned: VersionedEntity<V>,
    expectedVersion: V,
    restorePendingWrites: () -> Unit,
): Nothing where E: Entity<ID> {
    val table = entity.klass.table
    val actualVersionQuery = table
        .select(versioned.versionColumn)
        .where { table.id eq entity.id }
    val actualVersion = try {
        if (currentDialect is MysqlDialect) {
            actualVersionQuery.forUpdate().firstOrNull()?.getOrNull(versioned.versionColumn)
        } else {
            actualVersionQuery.firstOrNull()?.getOrNull(versioned.versionColumn)
        }
    } catch (cause: Throwable) {
        restorePendingWrites()
        throw cause
    }

    restorePendingWrites()
    if (actualVersion == null) {
        throw OptimisticLockMissingRowException(entity.id.value)
    }
    throw OptimisticLockConflictException(
        entityId = entity.id.value,
        expectedVersion = expectedVersion,
        actualVersion = actualVersion,
    )
}
