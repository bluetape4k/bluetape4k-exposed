package io.bluetape4k.exposed.r2dbc.dao

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.dao.r2dbc.Entity
import org.jetbrains.exposed.v1.dao.r2dbc.EntityClass
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi

/**
 * JetBrains Exposed R2DBC DAO [Entity]를 위한 caller-owned repository 계약입니다.
 *
 * 이 인터페이스는 [EntityClass]를 감싸서 Entity 생성·조회·삭제·존재 확인 진입점을
 * 제공하지만 transaction을 직접 열거나 닫지 않습니다. 호출자는
 * [ExposedR2dbcDaoSupport.withTransaction] 또는 동일한 `suspendTransaction` 경계 안에서
 * 모든 메서드를 호출해야 합니다. 이 계약은 Spring Data의
 * `io.bluetape4k.spring.data.exposed.r2dbc.repository.ExposedR2dbcRepository`가 제공하는
 * `ResultRow`/DTO repository와 다른 DAO Entity API입니다.
 *
 * [findAll]과 조건부 [findAll]이 반환하는 [Flow]는 현재 transaction과 연결된 DAO cursor입니다.
 * transaction 안에서만 수집하고, transaction 밖에서 사용할 결과는 [findAllAsList]로
 * materialize하세요. [count]와 [exists]도 호출 시점의 transaction에서 실행됩니다.
 *
 * [save]는 별도의 SQL 저장 명령을 실행하지 않고 Exposed change tracking이 관리하는 동일한
 * entity를 반환합니다. 이전 transaction에서 분리된 entity를 새 transaction에서 수정하려면
 * 먼저 [attach]를 호출하고, dirty cache 충돌을 무시할 때만 `force = true`를 사용하세요.
 *
 * JetBrains Exposed R2DBC DAO 자체가 experimental API이므로 이 계약을 사용하는 코드도
 * [ExperimentalR2dbcDaoApi]에 opt-in해야 합니다.
 *
 * @param E DAO Entity 타입
 * @param ID Entity 식별자 타입
 */
@Suppress("TooManyFunctions")
@ExperimentalR2dbcDaoApi
public interface ExposedR2dbcRepository<E : Entity<ID>, ID : Any> {

    /** 이 repository가 사용하는 Exposed R2DBC DAO [EntityClass]입니다. */
    public val entityClass: EntityClass<ID, E>

    /**
     * 데이터베이스가 ID를 생성하도록 Entity를 만들고 flush한 뒤 반환합니다.
     *
     * [init]은 현재 transaction 안에서 실행되며, 반환된 Entity는 같은 transaction의 DAO
     * cache에서 관리됩니다.
     *
     * @param init 새 Entity의 속성을 설정하는 suspend initializer
     * @return 생성된 Entity
     */
    public suspend fun newSuspend(init: suspend E.() -> Unit): E = entityClass.newSuspend(init)

    /**
     * [id]를 사용해 Entity를 만들고 flush한 뒤 반환합니다.
     *
     * [id]가 `null`이면 데이터베이스가 ID를 생성합니다. 자동 생성 ID를 사용하려면
     * 인자가 없는 [newSuspend]를 호출해도 됩니다.
     *
     * @param id 사용할 식별자 또는 데이터베이스 생성을 요청하는 `null`
     * @param init 새 Entity의 속성을 설정하는 suspend initializer
     * @return 생성된 Entity
     */
    public suspend fun newSuspend(id: ID?, init: suspend E.() -> Unit): E = entityClass.newSuspend(id, init)

    /** 현재 transaction에서 [id]의 Entity를 조회하고 없으면 `null`을 반환합니다. */
    public suspend fun findById(id: ID): E? = entityClass.findById(id)

    /** [findById]와 같은 nullable ID 조회를 명시적인 이름으로 제공합니다. */
    public suspend fun findByIdOrNull(id: ID): E? = findById(id)

    /**
     * [ids]에 해당하는 Entity를 현재 transaction에서 조회하는 cursor-backed [Flow]를 반환합니다.
     *
     * 빈 ID 목록은 안전하게 수집할 수 있는 빈 Flow가 되고, 비어 있지 않은 목록의 누락 ID와
     * 중복 ID semantics는 upstream `forIds`를 따릅니다. Flow는 transaction이 닫힌 뒤 수집할
     * 수 없습니다.
     */
    public fun findByIds(ids: List<ID>): Flow<E> = if (ids.isEmpty()) emptyFlow() else entityClass.forIds(ids)

    /** Exposed `EntityClass.forIds` 명칭과의 parity를 제공하는 [findByIds] 별칭입니다. */
    public fun forIds(ids: List<ID>): Flow<E> = findByIds(ids)

    /**
     * [id]의 Entity를 `for update`로 조회하고 현재 transaction에서 [block]을 실행합니다.
     *
     * Entity가 없으면 `null`을 반환합니다. [block]은 suspend가 아니며, transaction을
     * 열거나 commit하지 않습니다.
     */
    public suspend fun findByIdAndUpdate(id: ID, block: E.() -> Unit): E? =
        entityClass.findByIdAndUpdate(id) { it.block() }

    /**
     * 조건에 맞는 Entity가 정확히 하나일 때만 [block]을 실행합니다.
     *
     * 결과가 없거나 둘 이상이면 callback을 실행하지 않고 `null`을 반환합니다.
     */
    public suspend fun findSingleByAndUpdate(op: () -> Op<Boolean>, block: E.() -> Unit): E? =
        entityClass.findSingleByAndUpdate(op()) { it.block() }

    /**
     * [entity]를 현재 transaction에서 다시 읽어 반환합니다.
     *
     * [flush]가 `true`이면 pending change를 먼저 flush합니다. 원래 Entity는 cache에서
     * 제거되고, 반환된 Entity는 새로 읽은 instance일 수 있습니다.
     */
    public suspend fun reload(entity: E, flush: Boolean = false): E? = entityClass.reload(entity, flush)

    /**
     * 현재 transaction에 연결된 모든 Entity의 cursor-backed [Flow]를 반환합니다.
     *
     * 반환된 Flow는 transaction이 닫힌 뒤 수집할 수 없습니다. 바깥으로 전달해야 하면
     * [findAllAsList]를 사용하세요.
     */
    public fun findAll(): Flow<E> = entityClass.all()

    /**
     * 조건에 맞는 Entity의 cursor-backed [Flow]를 반환합니다.
     *
     * [op]는 Flow를 수집하는 현재 transaction에서 평가됩니다.
     */
    public fun findAll(op: () -> Op<Boolean>): Flow<E> = entityClass.find(op)

    /** [findAll] 결과를 현재 transaction 안에서 수집해 독립적인 목록으로 반환합니다. */
    public suspend fun findAllAsList(): List<E> = findAll().toList()

    /** 조건 조회 결과를 현재 transaction 안에서 수집해 독립적인 목록으로 반환합니다. */
    public suspend fun findAllAsList(op: () -> Op<Boolean>): List<E> = findAll(op).toList()

    /** 현재 transaction에서 모든 Entity의 수를 반환합니다. */
    public suspend fun count(): Long = entityClass.count()

    /** 현재 transaction에서 조건에 맞는 Entity의 수를 반환합니다. */
    public suspend fun count(op: () -> Op<Boolean>): Long = entityClass.count(op())

    /** 조건에 맞는 Entity가 하나라도 있는지 현재 transaction에서 확인합니다. */
    public suspend fun exists(op: () -> Op<Boolean>): Boolean = findAll(op).firstOrNull() != null

    /** [id]의 Entity가 존재하는지 현재 transaction에서 확인합니다. */
    public suspend fun existsById(id: ID): Boolean = findById(id) != null

    /** [entity]를 현재 transaction에서 삭제하고 Exposed change tracking에 반영합니다. */
    public suspend fun delete(entity: E) {
        entity.delete()
    }

    /** [id]의 Entity가 있으면 현재 transaction에서 삭제합니다. */
    public suspend fun deleteById(id: ID) {
        findById(id)?.delete()
    }

    /**
     * 분리된 [entity]를 현재 transaction의 DAO cache에 연결합니다.
     *
     * 대상 row가 없으면 upstream `EntityNotFoundException`을 전달하고, 현재 cache에 같은
     * ID의 dirty Entity가 있으면 `force = false`에서 충돌을 거부합니다. `force = true`는
     * dirty instance를 버리고 [entity]로 교체하므로 기존 변경을 폐기해도 될 때만 사용하세요.
     *
     * @param entity 다른 transaction에서 읽은 Entity
     * @param force dirty cache 충돌을 무시하고 교체할지 여부
     */
    public suspend fun attach(entity: E, force: Boolean = false) {
        entityClass.attach(entity, force)
    }

    /**
     * Exposed change tracking이 관리하는 동일한 [entity]를 반환합니다.
     *
     * 이 메서드는 별도의 SQL 저장 명령이나 transaction을 실행하지 않습니다. 변경 내용을
     * 다른 transaction에서 이어서 저장하려면 먼저 [attach]하고, 호출자가 transaction을
     * commit해야 합니다.
     */
    public fun save(entity: E): E = entity
}
