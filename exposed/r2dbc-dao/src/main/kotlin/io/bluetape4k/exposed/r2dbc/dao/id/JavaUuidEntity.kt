package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDTable
import java.util.UUID
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.dao.r2dbc.java.UUIDEntity
import org.jetbrains.exposed.v1.dao.r2dbc.java.UUIDEntityClass

/** `java.util.UUID`를 사용하는 R2DBC DAO `EntityID` 별칭입니다. */
@ExperimentalR2dbcDaoApi
public typealias JavaUuidEntityID = EntityID<UUID>

/**
 * [TimebasedUUIDTable]의 Java `UUID` ID를 사용하는 R2DBC DAO 엔티티입니다.
 *
 * time-based UUID 생성과 `newSuspend` flush는 Exposed upstream [UUIDEntity]에
 * 위임합니다. Kotlin `Uuid` wrapper와 JVM owner 이름을 공유하지 않습니다.
 */
@ExperimentalR2dbcDaoApi
public open class JavaUuidEntity(id: JavaUuidEntityID) : UUIDEntity(id)

/**
 * [TimebasedUUIDTable] 기반 [JavaUuidEntity]를 관리하는 R2DBC DAO `EntityClass`입니다.
 */
@ExperimentalR2dbcDaoApi
public abstract class JavaUuidEntityClass<out E : JavaUuidEntity>(
    table: TimebasedUUIDTable,
    entityType: Class<E>? = null,
    entityCtor: ((JavaUuidEntityID) -> E)? = null,
) : UUIDEntityClass<E>(table, entityType, entityCtor)
