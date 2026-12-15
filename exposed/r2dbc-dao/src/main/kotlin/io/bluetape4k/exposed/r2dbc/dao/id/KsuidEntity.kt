package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.exposed.core.dao.id.KsuidTable
import io.bluetape4k.exposed.r2dbc.dao.StringEntity
import io.bluetape4k.exposed.r2dbc.dao.StringEntityClass
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi

/** KSUID 문자열을 사용하는 R2DBC DAO `EntityID` 별칭입니다. */
@ExperimentalR2dbcDaoApi
public typealias KsuidEntityID = EntityID<String>

/** [KsuidTable]의 KSUID를 사용하는 R2DBC DAO 엔티티입니다. */
@ExperimentalR2dbcDaoApi
public open class KsuidEntity(id: KsuidEntityID) : StringEntity(id)

/** [KsuidTable] 기반 KSUID 엔티티를 관리하는 R2DBC DAO `EntityClass`입니다. */
@ExperimentalR2dbcDaoApi
public abstract class KsuidEntityClass<out E : KsuidEntity>(
    table: KsuidTable,
    entityType: Class<E>? = null,
    entityCtor: ((KsuidEntityID) -> E)? = null,
) : StringEntityClass<E>(table, entityType, entityCtor)
