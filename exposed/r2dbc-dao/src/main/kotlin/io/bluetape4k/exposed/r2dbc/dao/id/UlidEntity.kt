package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.exposed.core.dao.id.UlidTable
import io.bluetape4k.exposed.r2dbc.dao.StringEntity
import io.bluetape4k.exposed.r2dbc.dao.StringEntityClass
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi

/** ULID 문자열을 사용하는 R2DBC DAO `EntityID` 별칭입니다. */
@ExperimentalR2dbcDaoApi
public typealias UlidEntityID = EntityID<String>

/** [UlidTable]의 ULID를 사용하는 R2DBC DAO 엔티티입니다. */
@ExperimentalR2dbcDaoApi
public open class UlidEntity(id: UlidEntityID) : StringEntity(id)

/** [UlidTable] 기반 ULID 엔티티를 관리하는 R2DBC DAO `EntityClass`입니다. */
@ExperimentalR2dbcDaoApi
public abstract class UlidEntityClass<out E : UlidEntity>(
    table: UlidTable,
    entityType: Class<E>? = null,
    entityCtor: ((UlidEntityID) -> E)? = null,
) : StringEntityClass<E>(table, entityType, entityCtor)
