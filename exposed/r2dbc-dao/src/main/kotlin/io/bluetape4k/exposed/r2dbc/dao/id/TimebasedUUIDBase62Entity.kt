package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDBase62Table
import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDBase62TableMySql
import io.bluetape4k.exposed.r2dbc.dao.StringEntity
import io.bluetape4k.exposed.r2dbc.dao.StringEntityClass
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi

/** UUIDv7 Base62 문자열을 사용하는 R2DBC DAO `EntityID` 별칭입니다. */
@ExperimentalR2dbcDaoApi
public typealias TimebasedUUIDBase62EntityID = EntityID<String>

/** [TimebasedUUIDBase62Table]의 Base62 ID를 사용하는 R2DBC DAO 엔티티입니다. */
@ExperimentalR2dbcDaoApi
public open class TimebasedUUIDBase62Entity(id: TimebasedUUIDBase62EntityID) : StringEntity(id)

/** [TimebasedUUIDBase62Table] 기반 Base62 엔티티를 관리하는 R2DBC DAO `EntityClass`입니다. */
@ExperimentalR2dbcDaoApi
public abstract class TimebasedUUIDBase62EntityClass<out E : TimebasedUUIDBase62Entity>(
    table: TimebasedUUIDBase62Table,
    entityType: Class<E>? = null,
    entityCtor: ((TimebasedUUIDBase62EntityID) -> E)? = null,
) : StringEntityClass<E>(table, entityType, entityCtor)

/** MySQL binary collation Base62 ID를 사용하는 R2DBC DAO 엔티티입니다. */
@ExperimentalR2dbcDaoApi
public open class TimebasedUUIDBase62EntityMySql(id: TimebasedUUIDBase62EntityID) : StringEntity(id)

/** [TimebasedUUIDBase62TableMySql] 기반 Base62 엔티티를 관리하는 R2DBC DAO `EntityClass`입니다. */
@ExperimentalR2dbcDaoApi
public abstract class TimebasedUUIDBase62EntityClassMySql<out E : TimebasedUUIDBase62EntityMySql>(
    table: TimebasedUUIDBase62TableMySql,
    entityType: Class<E>? = null,
    entityCtor: ((TimebasedUUIDBase62EntityID) -> E)? = null,
) : StringEntityClass<E>(table, entityType, entityCtor)
