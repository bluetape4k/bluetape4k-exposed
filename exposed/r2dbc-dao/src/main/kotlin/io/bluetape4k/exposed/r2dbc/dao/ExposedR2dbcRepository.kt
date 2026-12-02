package io.bluetape4k.exposed.r2dbc.dao

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.dao.r2dbc.Entity
import org.jetbrains.exposed.v1.dao.r2dbc.EntityClass
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi

/**
 * JetBrains Exposed R2DBC DAO [Entity]를 위한 호출자 소유 repository 계약입니다.
 *
 * 이 인터페이스는 [EntityClass]를 감싸서 JDBC DAO repository와 같은 생성·조회·삭제·존재
 * 확인 진입점을 제공하지만 transaction을 직접 열거나 닫지 않습니다. 호출자는
 * [ExposedR2dbcDaoSupport.withTransaction] 또는 동일한 `suspendTransaction` 경계 안에서
 * 모든 메서드를 호출해야 합니다.
 *
 * [findAll]이 반환하는 [Flow]는 현재 transaction과 연결된 DAO cursor이므로 transaction 안에서
 * 수집해야 합니다. transaction 밖에서 사용할 결과가 필요하면 [findAllAsList]로 수집한
 * materialized 목록을 사용하세요.
 *
 * [save]는 별도의 SQL 저장 명령을 실행하지 않고 Exposed change tracking이 관리하는 동일한
 * entity를 반환합니다. 이전 transaction에서 분리된 entity를 새 transaction에서 수정하려면
 * 먼저 [attach]를 호출해야 합니다.
 *
 * JetBrains Exposed R2DBC DAO 자체가 experimental API이므로 이 계약을 사용하는 코드도
 * [ExperimentalR2dbcDaoApi]에 opt-in해야 합니다.
 */
@Suppress("TooManyFunctions")
@ExperimentalR2dbcDaoApi
public interface ExposedR2dbcRepository<E : Entity<ID>, ID : Any> {

    /** 이 repository가 사용하는 Exposed R2DBC DAO entity class입니다. */
    public val entityClass: EntityClass<ID, E>

    /** 자동 생성 ID를 포함해 entity를 flush한 뒤 반환합니다. */
    public suspend fun newSuspend(init: suspend E.() -> Unit): E = entityClass.newSuspend(init)

    /** [id]를 지정해 entity를 flush한 뒤 반환합니다. `null`이면 데이터베이스가 ID를 생성합니다. */
    public suspend fun newSuspend(id: ID?, init: suspend E.() -> Unit): E = entityClass.newSuspend(id, init)

    /** 현재 transaction에서 [id]의 entity를 조회하고 없으면 `null`을 반환합니다. */
    public suspend fun findById(id: ID): E? = entityClass.findById(id)

    /** [findById]와 같은 nullable ID 조회를 명시적인 이름으로 제공합니다. */
    public suspend fun findByIdOrNull(id: ID): E? = findById(id)

    /** 현재 transaction에 연결된 모든 entity의 cursor-backed [Flow]를 반환합니다. */
    public fun findAll(): Flow<E> = entityClass.all()

    /** 조건에 맞는 entity의 cursor-backed [Flow]를 반환합니다. */
    public fun findAll(op: () -> Op<Boolean>): Flow<E> = entityClass.find(op)

    /** [findAll] 결과를 현재 transaction 안에서 수집해 독립적인 목록으로 반환합니다. */
    public suspend fun findAllAsList(): List<E> = findAll().toList()

    /** 조건 조회 결과를 현재 transaction 안에서 수집해 독립적인 목록으로 반환합니다. */
    public suspend fun findAllAsList(op: () -> Op<Boolean>): List<E> = findAll(op).toList()

    /** 모든 entity의 수를 반환합니다. */
    public suspend fun count(): Long = entityClass.count()

    /** 조건에 맞는 entity의 수를 반환합니다. */
    public suspend fun count(op: () -> Op<Boolean>): Long = entityClass.count(op())

    /** 조건에 맞는 entity가 하나라도 있는지 현재 transaction에서 확인합니다. */
    public suspend fun exists(op: () -> Op<Boolean>): Boolean = findAll(op).firstOrNull() != null

    /** [id]의 entity가 존재하는지 현재 transaction에서 확인합니다. */
    public suspend fun existsById(id: ID): Boolean = findById(id) != null

    /** [entity]를 현재 transaction에서 삭제합니다. */
    public suspend fun delete(entity: E) {
        entity.delete()
    }

    /** [id]의 entity가 있으면 현재 transaction에서 삭제합니다. */
    public suspend fun deleteById(id: ID) {
        findById(id)?.delete()
    }

    /** 분리된 [entity]를 현재 transaction의 DAO cache에 연결합니다. */
    public suspend fun attach(entity: E, force: Boolean = false) {
        entityClass.attach(entity, force)
    }

    /** Exposed change tracking이 관리하는 동일한 [entity]를 반환합니다. */
    public fun save(entity: E): E = entity
}
