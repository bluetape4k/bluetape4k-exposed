@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.exposed.core.dao.id.KotlinUuidTable
import io.bluetape4k.exposed.r2dbc.dao.StringEntity
import io.bluetape4k.exposed.r2dbc.dao.StringEntityClass
import kotlin.uuid.Uuid
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.dao.r2dbc.UuidEntity
import org.jetbrains.exposed.v1.dao.r2dbc.UuidEntityClass

/** Kotlin `Uuid`를 사용하는 R2DBC DAO `EntityID` 별칭입니다. */
@ExperimentalR2dbcDaoApi
public typealias KotlinUuidEntityID = EntityID<Uuid>

/**
 * [KotlinUuidTable]의 Kotlin `Uuid` ID를 사용하는 R2DBC DAO 엔티티입니다.
 *
 * UUID 생성과 `newSuspend` flush는 Exposed upstream [UuidEntity]에 위임합니다.
 */
@ExperimentalR2dbcDaoApi
public open class KotlinUuidEntity(id: KotlinUuidEntityID) : UuidEntity(id)

/**
 * [KotlinUuidTable] 기반 [KotlinUuidEntity]를 관리하는 R2DBC DAO `EntityClass`입니다.
 */
@ExperimentalR2dbcDaoApi
public abstract class KotlinUuidEntityClass<out E : KotlinUuidEntity>(
    table: KotlinUuidTable,
    entityType: Class<E>? = null,
    entityCtor: ((KotlinUuidEntityID) -> E)? = null,
) : UuidEntityClass<E>(table, entityType, entityCtor)
