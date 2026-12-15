package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.exposed.core.dao.id.SnowflakeIdTable
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntity
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntityClass

/** Snowflake `Long` 값을 사용하는 R2DBC DAO `EntityID` 별칭입니다. */
@ExperimentalR2dbcDaoApi
public typealias SnowflakeIdEntityID = EntityID<Long>

/** [SnowflakeIdTable]의 Snowflake ID를 사용하는 R2DBC DAO 엔티티입니다. */
@ExperimentalR2dbcDaoApi
public open class SnowflakeIdEntity(id: SnowflakeIdEntityID) : LongEntity(id)

/** [SnowflakeIdTable] 기반 Snowflake 엔티티를 관리하는 R2DBC DAO `EntityClass`입니다. */
@ExperimentalR2dbcDaoApi
public abstract class SnowflakeIdEntityClass<out E : SnowflakeIdEntity>(
    table: SnowflakeIdTable,
    entityType: Class<E>? = null,
    entityCtor: ((SnowflakeIdEntityID) -> E)? = null,
) : LongEntityClass<E>(table, entityType, entityCtor)
