package io.bluetape4k.exposed.r2dbc.repository

import io.bluetape4k.exposed.core.auditable.AuditableIdTable
import io.bluetape4k.exposed.core.auditable.AuditableIntIdTable
import io.bluetape4k.exposed.core.auditable.AuditableLongIdTable
import io.bluetape4k.exposed.core.auditable.AuditableUUIDTable
import io.bluetape4k.exposed.core.auditable.UserContext
import io.bluetape4k.exposed.core.repository.VersionedRecord
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateStatement
import org.jetbrains.exposed.v1.javatime.CurrentTimestamp
import org.jetbrains.exposed.v1.r2dbc.update
import java.util.*

/**
 * 감사(Auditing) 기능이 포함된 R2DBC Repository 인터페이스입니다.
 *
 * [auditedUpdateById] 및 [auditedUpdateAll]을 통해 UPDATE 시
 * DB `CURRENT_TIMESTAMP`(UTC)로 [AuditableIdTable.updatedAt]을 설정하고,
 * 호출 시점에 전달된 `updatedBy` 값으로 [AuditableIdTable.updatedBy]를 설정합니다.
 *
 * 일반 [R2dbcRepository.updateById]를 사용하면 감사 필드가 자동 설정되지 않으므로
 * UPDATE 시에는 반드시 [auditedUpdateById] 또는 [auditedUpdateAll]을 사용하세요.
 *
 * ## 사용 예
 *
 * ```kotlin
 * object UserTable : AuditableLongIdTable("users") {
 *     val name = varchar("name", 128)
 *     val email = varchar("email", 256)
 * }
 *
 * data class UserRecord(
 *     val id: Long = 0L,
 *     val name: String,
 *     val email: String,
 * )
 *
 * class UserRepository : LongAuditableR2dbcRepository<UserRecord, UserTable> {
 *     override val table = UserTable
 *
 *     override fun extractId(entity: UserRecord) = entity.id
 *
 *     override suspend fun ResultRow.toEntity() = UserRecord(
 *         id    = this[UserTable.id].value,
 *         name  = this[UserTable.name],
 *         email = this[UserTable.email],
 *     )
 * }
 *
 * suspendTransaction {
 *     repo.auditedUpdateById(1L, updatedBy = "admin") {
 *         it[name] = "Alice"
 *     }
 * }
 * ```
 *
 * @param ID 기본키 타입
 * @param E 엔티티 타입
 * @param T [AuditableIdTable] 구현체
 */
interface AuditableR2dbcRepository<ID: Any, E: Any, T: AuditableIdTable<ID>>: R2dbcRepository<ID, E> {

    override val table: T

    /**
     * ID로 엔티티를 업데이트하고 감사 필드를 자동 설정합니다.
     *
     * `updatedAt`은 DB `CURRENT_TIMESTAMP`(UTC)로, `updatedBy`는 [updatedBy] 인자로 설정됩니다.
     * [updatedBy]를 생략하면 호출 시점의 [UserContext.getCurrentUser] 값이 사용됩니다.
     *
     * @param id 업데이트할 엔티티의 ID
     * @param updatedBy 수정 사용자명
     * @param limit 최대 수정 개수
     * @param updateStatement 수정할 컬럼과 값을 지정하는 람다
     * @return 수정된 행 수
     */
    suspend fun auditedUpdateById(
        id: ID,
        updatedBy: String = UserContext.getCurrentUser(),
        limit: Int? = null,
        updateStatement: T.(UpdateStatement) -> Unit,
    ): Int =
        table.update(where = { table.id eq id }, limit = limit) {
            it[table.updatedAt] = CurrentTimestamp
            it[table.updatedBy] = updatedBy
            updateStatement(table, it)
        }

    /**
     * ID와 기준 version이 일치할 때 업무 필드와 감사 필드를 하나의 UPDATE로 원자적으로 갱신합니다.
     *
     * 조건부 UPDATE는 [id]와 [expectedVersion]을 함께 검사하고, 성공하면
     * [nextVersion], [AuditableIdTable.updatedBy], [AuditableIdTable.updatedAt]을
     * 같은 SQL 문에 기록합니다. affected row가 0이면 기존
     * [R2dbcRepository.updateByIdOptimistic]과 같은 충돌·행 없음 예외를 던지며,
     * 감사 필드나 업무 필드를 별도로 변경하지 않습니다.
     *
     * 이 함수는 transaction, rollback 또는 retry를 생성하지 않습니다. 호출자가
     * `suspendTransaction {}` 경계와 충돌 후 rollback·최신 version 재조회·retry를 소유합니다.
     * [versionColumn]은 nullable하지 않은 version column이어야 하며 [nextVersion]은
     * [expectedVersion]보다 커야 합니다. callback은 업무 컬럼만 할당하고 version·감사
     * 컬럼은 helper가 소유합니다. 취소는 `CancellationException`으로 변환하지 않습니다.
     *
     * @param id 갱신할 엔티티의 ID
     * @param versionColumn 조건부 갱신에 사용할 non-null version column
     * @param expectedVersion 호출자가 읽은 기준 version
     * @param nextVersion 성공 시 기록할 더 큰 version
     * @param updatedBy 수정 사용자명. 생략하면 [UserContext.getCurrentUser]를 사용합니다.
     * @param updateStatement 업무 컬럼을 지정하는 람다
     * @return 갱신된 행 수. ID predicate를 사용하므로 정상 결과는 `1`입니다.
     * @throws IllegalArgumentException [nextVersion]이 [expectedVersion]보다 크지 않은 경우
     * @throws io.bluetape4k.exposed.core.repository.OptimisticLockConflictException version 충돌
     * @throws io.bluetape4k.exposed.core.repository.OptimisticLockMissingRowException 대상 행 없음
     */
    suspend fun <V: Comparable<V>> auditedUpdateByIdOptimistic(
        id: ID,
        versionColumn: Column<V>,
        expectedVersion: V,
        nextVersion: V,
        updatedBy: String = UserContext.getCurrentUser(),
        updateStatement: T.(UpdateStatement) -> Unit,
    ): Int = updateByIdOptimistic(
        id = id,
        versionColumn = versionColumn,
        expectedVersion = expectedVersion,
        nextVersion = nextVersion,
    ) {
        it[table.updatedAt] = CurrentTimestamp
        it[table.updatedBy] = updatedBy
        updateStatement(table, it)
    }

    /**
     * 조건에 맞는 엔티티들을 업데이트하고 감사 필드를 자동 설정합니다.
     *
     * `updatedAt`은 DB `CURRENT_TIMESTAMP`(UTC)로, `updatedBy`는 [updatedBy] 인자로 설정됩니다.
     * [updatedBy]를 생략하면 호출 시점의 [UserContext.getCurrentUser] 값이 사용됩니다.
     *
     * @param updatedBy 수정 사용자명
     * @param predicate WHERE 절 조건
     * @param limit 최대 수정 개수
     * @param updateStatement 수정할 컬럼과 값을 지정하는 람다
     * @return 수정된 행 수
     */
    suspend fun auditedUpdateAll(
        updatedBy: String = UserContext.getCurrentUser(),
        predicate: () -> Op<Boolean> = { Op.TRUE },
        limit: Int? = null,
        updateStatement: T.(UpdateStatement) -> Unit,
    ): Int =
        table.update(where = predicate, limit = limit) {
            it[table.updatedAt] = CurrentTimestamp
            it[table.updatedBy] = updatedBy
            updateStatement(table, it)
        }
}

/**
 * [VersionedRecord.version]을 기준 version으로 사용하는 감사 optimistic update 편의 함수입니다.
 *
 * 기본 키는 repository의 [R2dbcRepository.extractId]에서 가져오고, version column과
 * [nextVersion]은 호출자가 명시합니다. 실제 갱신은 ID 기반
 * [AuditableR2dbcRepository.auditedUpdateByIdOptimistic]에 위임하므로 동일한 원자성,
 * 예외, transaction·cancellation 소유권 계약을 유지합니다.
 */
suspend fun <ID: Any, V: Comparable<V>, E: VersionedRecord<V>, T: AuditableIdTable<ID>>
    AuditableR2dbcRepository<ID, E, T>.auditedUpdateByIdOptimistic(
        record: E,
        versionColumn: Column<V>,
        nextVersion: V,
        updatedBy: String = UserContext.getCurrentUser(),
        updateStatement: T.(UpdateStatement) -> Unit,
    ): Int = auditedUpdateByIdOptimistic(
    id = extractId(record),
    versionColumn = versionColumn,
    expectedVersion = record.version,
    nextVersion = nextVersion,
    updatedBy = updatedBy,
    updateStatement = updateStatement,
)

/**
 * `Int` 기본키를 사용하는 [AuditableR2dbcRepository]의 편의 인터페이스입니다.
 *
 * @param E 엔티티 타입
 * @param T [AuditableIntIdTable] 구현체
 */
interface IntAuditableR2dbcRepository<E: Any, T: AuditableIntIdTable>: AuditableR2dbcRepository<Int, E, T>

/**
 * `Long` 기본키를 사용하는 [AuditableR2dbcRepository]의 편의 인터페이스입니다.
 *
 * @param E 엔티티 타입
 * @param T [AuditableLongIdTable] 구현체
 */
interface LongAuditableR2dbcRepository<E: Any, T: AuditableLongIdTable>: AuditableR2dbcRepository<Long, E, T>

/**
 * `java.util.UUID` 기본키를 사용하는 [AuditableR2dbcRepository]의 편의 인터페이스입니다.
 *
 * @param E 엔티티 타입
 * @param T [AuditableUUIDTable] 구현체
 */
interface UUIDAuditableR2dbcRepository<E: Any, T: AuditableUUIDTable>: AuditableR2dbcRepository<UUID, E, T>
