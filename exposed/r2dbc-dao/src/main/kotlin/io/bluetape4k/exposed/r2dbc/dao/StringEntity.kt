package io.bluetape4k.exposed.r2dbc.dao

import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IdTable
import org.jetbrains.exposed.v1.dao.r2dbc.Entity
import org.jetbrains.exposed.v1.dao.r2dbc.EntityClass
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi

/**
 * `EntityID<String>` 식별자를 사용하는 Exposed R2DBC DAO 엔티티의 공통 기반입니다.
 *
 * ID 생성, cache, flush, 관계 Flow와 transaction 수명은 상위 Exposed R2DBC DAO가
 * 소유합니다. 이 타입은 문자열 ID를 사용하는 Table과 Entity의 generic pairing만
 * 고정합니다.
 */
@ExperimentalR2dbcDaoApi
public abstract class StringEntity(id: EntityID<String>) : Entity<String>(id)

/**
 * 문자열 ID를 사용하는 R2DBC DAO 엔티티를 관리하는 공통 `EntityClass`입니다.
 *
 * [table]은 `IdTable<String>`이어야 하며, 나머지 생성자 인자는 upstream
 * `EntityClass`의 reflection/constructor 계약을 그대로 따릅니다.
 */
@ExperimentalR2dbcDaoApi
public abstract class StringEntityClass<out E : StringEntity>(
    table: IdTable<String>,
    entityType: Class<E>? = null,
    entityCtor: ((EntityID<String>) -> E)? = null,
) : EntityClass<String, E>(table, entityType, entityCtor)
