# Module exposed-r2dbc-dao

English | [한국어](./README.ko.md)

`bluetape4k-exposed-r2dbc-dao` integrates the experimental R2DBC DAO shipped by JetBrains Exposed 1.6.1. It keeps that DAO dependency path separate from the existing JDBC DAO modules and adds a caller-owned transaction helper. This module targets the `2.2.0` development line and is not included in the stable `2.1.0` release.

## Add the dependency

Use the central Bluetape4k dependencies BOM to select the Bluetape4k version:

```kotlin
dependencies {
    implementation(platform("io.github.bluetape4k:bluetape4k-dependencies:<version>"))
    implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-r2dbc-dao")
    runtimeOnly("org.postgresql:r2dbc-postgresql") // choose the application's R2DBC driver
}
```

The published module exposes `org.jetbrains.exposed:exposed-dao-r2dbc:1.6.1`, Exposed core, and Exposed R2DBC through its API dependencies. The application supplies its R2DBC driver, `ConnectionFactory` or pool, `R2dbcDatabase`, and shutdown lifecycle.

## Use the experimental DAO API

The upstream API requires `ExperimentalR2dbcDaoApi` opt-in. Keep DAO work and relationship `Flow` collection inside the same `withTransaction` block:

```kotlin
@file:OptIn(org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class)

import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntity
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntityClass
import io.github.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcDaoSupport
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.toList

object Users : LongIdTable("users") {
    val name = varchar("name", 100)
}

object Posts : LongIdTable("posts") {
    val user = reference("user_id", Users)
    val title = varchar("title", 200)
}

class User(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<User>(Users)

    var name by Users.name
    val posts by Post referrersOn Posts.user
}

class Post(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Post>(Posts)

    var title by Posts.title
    var user by User referencedOn Posts.user
}

suspend fun createPost(database: R2dbcDatabase) =
    ExposedR2dbcDaoSupport(database).withTransaction {
        SchemaUtils.create(Users, Posts)
        val user = User.newSuspend { name = "Ada" }
        Post.newSuspend {
            title = "Exposed R2DBC DAO"
            this.user.set(user)
        }

        val titles = user.posts.toList().map { it.title }
        val postCount = user.posts.count()
        titles to postCount
    }
```

`newSuspend` returns after the generated ID is available. Relationship collections are `Flow` values; collect them before the transaction closes.

## Use the ID strategy wrappers

The module provides R2DBC DAO `Entity` and `EntityClass` wrappers for the ID tables
owned by `bluetape4k-exposed-core`. Each wrapper is a thin generic pairing: ID
generation, cache, flush, relationship loading, and transaction lifecycle remain
owned by JetBrains Exposed 1.6.1.

| Table | R2DBC DAO types | ID value |
| --- | --- | --- |
| `IdTable<String>` | `StringEntity` / `StringEntityClass` | `String` |
| `KotlinUuidTable` | `KotlinUuidEntity` / `KotlinUuidEntityClass` | `kotlin.uuid.Uuid` |
| `TimebasedUUIDTable` | `JavaUuidEntity` / `JavaUuidEntityClass` | `java.util.UUID` |
| `TimebasedUUIDBase62Table` | `TimebasedUUIDBase62Entity` / `TimebasedUUIDBase62EntityClass` | `String` |
| `TimebasedUUIDBase62TableMySql` | `TimebasedUUIDBase62EntityMySql` / `TimebasedUUIDBase62EntityClassMySql` | `String` |
| `UlidTable` | `UlidEntity` / `UlidEntityClass` | `String` |
| `KsuidTable` | `KsuidEntity` / `KsuidEntityClass` | `String` |
| `KsuidMillisTable` | `KsuidMillisEntity` / `KsuidMillisEntityClass` | `String` |
| `SnowflakeIdTable` | `SnowflakeIdEntity` / `SnowflakeIdEntityClass` | `Long` |

### Kotlin `Uuid`

Use `KotlinUuidTable` with `KotlinUuidEntity`; do not substitute the Java UUID
wrapper. The generated Kotlin `Uuid` value and the R2DBC DAO entity are both
available after `newSuspend` returns.

```kotlin
@file:OptIn(
    kotlin.uuid.ExperimentalUuidApi::class,
    org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class,
)

import io.github.bluetape4k.exposed.core.dao.id.KotlinUuidTable
import io.github.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcDaoSupport
import io.github.bluetape4k.exposed.r2dbc.dao.id.KotlinUuidEntity
import io.github.bluetape4k.exposed.r2dbc.dao.id.KotlinUuidEntityClass
import io.github.bluetape4k.exposed.r2dbc.dao.id.KotlinUuidEntityID
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils

object KotlinUsers : KotlinUuidTable("kotlin_users") {
    val name = varchar("name", 100)
}

class KotlinUser(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
    companion object : KotlinUuidEntityClass<KotlinUser>(KotlinUsers)

    var name by KotlinUsers.name
}

suspend fun createKotlinUser(database: R2dbcDatabase): KotlinUser =
    ExposedR2dbcDaoSupport(database).withTransaction {
        SchemaUtils.create(KotlinUsers)
        KotlinUser.newSuspend { name = "Ada" }
    }
```

### Java `UUID`

Use `TimebasedUUIDTable` with `JavaUuidEntity` when the application contract uses
`java.util.UUID`. Its JVM owner is deliberately separate from
`KotlinUuidEntity`, so the two UUID representations can coexist in different
consumer modules without an ABI name collision.

```kotlin
@file:OptIn(org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class)

import io.github.bluetape4k.exposed.core.dao.id.TimebasedUUIDTable
import io.github.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcDaoSupport
import io.github.bluetape4k.exposed.r2dbc.dao.id.JavaUuidEntity
import io.github.bluetape4k.exposed.r2dbc.dao.id.JavaUuidEntityClass
import io.github.bluetape4k.exposed.r2dbc.dao.id.JavaUuidEntityID
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils

object JavaUsers : TimebasedUUIDTable("java_users") {
    val name = varchar("name", 100)
}

class JavaUser(id: JavaUuidEntityID) : JavaUuidEntity(id) {
    companion object : JavaUuidEntityClass<JavaUser>(JavaUsers)

    var name by JavaUsers.name
}

suspend fun createJavaUser(database: R2dbcDatabase): JavaUser =
    ExposedR2dbcDaoSupport(database).withTransaction {
        SchemaUtils.create(JavaUsers)
        JavaUser.newSuspend { name = "Ada" }
    }
```

These wrappers require the same `ExperimentalR2dbcDaoApi` opt-in as the upstream
DAO. Keep `newSuspend`, `findById`, and relationship `Flow` collection inside the
caller-owned transaction. The wrappers do not add a JDBC DAO dependency or open
and close the application-owned database.

## Use the Entity repository contract

`ExposedR2dbcRepository<E, ID>` is a thin `EntityClass` adapter for DAO Entity consumers. It
does not open a transaction and it is not the same contract as the Spring Boot R2DBC
`ExposedR2dbcRepository<R, ID>` that maps `ResultRow` values to DTOs.

```kotlin
@file:OptIn(org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class)

import io.github.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcRepository

private object UserRepository : ExposedR2dbcRepository<User, Long> {
    override val entityClass = User
}

suspend fun listUsers(database: R2dbcDatabase): List<String> =
    ExposedR2dbcDaoSupport(database).withTransaction {
        val user = UserRepository.newSuspend { name = "Ada" }
        val allNames = UserRepository.findAllAsList().map { it.name }

        check(UserRepository.findByIdOrNull(user.id.value) != null)
        check(UserRepository.existsById(user.id.value))
        check(UserRepository.count() == allNames.size.toLong())
        allNames
    }
```

The repository methods share the following lifecycle contract:

| API | Contract |
| --- | --- |
| `newSuspend`, `findById`, `count`, `exists`, `delete*` | Run inside the caller's active transaction. |
| `findAll`, `findAll(op)` | Return cursor-backed `Flow` values; collect them before the transaction closes. |
| `findAllAsList`, `findAllAsList(op)` | Collect the cursor inside the transaction and return a materialized `List`. |
| `attach(entity, force)` | Reconnect an Entity from another transaction; `force = true` discards a conflicting dirty cache entry. |
| `save(entity)` | Return the same change-tracked Entity; it does not open a transaction or issue an independent SQL save. |

The caller commits the surrounding transaction. A `List` of Entity objects is safe to inspect
after collection, but a relationship `Flow` must not escape the transaction boundary.

## Use the caller-owned transaction helper

`ExposedR2dbcDaoSupport` stores the application-owned `R2dbcDatabase` and delegates transaction execution to Exposed without creating or closing the `ConnectionFactory`, pool, or database registration:

```kotlin
@file:OptIn(org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class)

import io.github.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcDaoSupport
import io.r2dbc.spi.IsolationLevel
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase

suspend fun loadPosts(database: R2dbcDatabase): List<String> =
    ExposedR2dbcDaoSupport(database).withTransaction(
        transactionIsolation = IsolationLevel.READ_COMMITTED,
        readOnly = true,
    ) {
        val user = User.all().toList().firstOrNull() ?: return@withTransaction emptyList()
        user.posts.toList().map { it.title }
    }
```

The caller owns database and pool shutdown. Exposed performs nested-transaction handling, retry, rollback, connection return, and cancellation cleanup. Reuse the same helper or `R2dbcDatabase` for later transactions; do not close it from the statement block.

## Attach an entity in another transaction

`attach()` connects an entity loaded by one transaction to the entity cache used by another transaction:

```kotlin
val support = ExposedR2dbcDaoSupport(database)
val detached = support.withTransaction {
    User.newSuspend { name = "Ada" }
}

support.withTransaction {
    User.attach(detached)
    detached.name = "Ada Lovelace"
}
```

`attach()` fails when the row no longer exists or when a conflicting dirty entity is already tracked. `force = true` replaces a dirty tracked instance; use it only when discarding that instance's pending changes is intentional.

## Keep DTO and DAO Entity variants separate

Keep JDBC DAO and R2DBC DAO dependencies in separate consumer modules and source sets. The upstream artifacts define colliding DAO types. The Bluetape4k `bluetape4k-exposed-r2dbc` path is the DTO/`ResultRow` repository path and does not pull JDBC DAO; this module is the explicit Exposed DAO Entity path. Combining both DAO paths in one consumer classpath is unsupported; the broader compatibility design is tracked in [#954](https://github.com/bluetape4k/bluetape4k-exposed/issues/954).

The production Entity contract in this module is `io.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcRepository`.
The Spring Boot contract in `spring-boot/r2dbc` remains a separate DTO/`ResultRow` repository.
Choose one contract deliberately; adding this module must not change the existing Spring Boot
repository ABI. The parent delivery scope and acceptance chain are tracked in [#956](https://github.com/bluetape4k/bluetape4k-exposed/issues/956).

## Experimental API and lifecycle limits

JetBrains marks the R2DBC DAO API experimental. It can change incompatibly in a patch release, so recompile and rerun consumer tests when upgrading Exposed. `ExposedR2dbcDaoSupport` is the production wrapper API: it accepts `transactionIsolation` (`null` uses Exposed's default) and `readOnly` (explicit values override; when omitted, it inherits `database.transactionManager.defaultReadOnly`), then delegates both settings and the suspend statement to Exposed. The application owns the connection factory or pool, `R2dbcDatabase`, driver configuration, and resource shutdown. Cancellation and rollback behavior must be verified with the selected driver and database.

## Advanced Entity API

The repository also exposes the narrow advanced surface already supplied by
Exposed 1.6.1. These methods never open or commit a transaction:

| API | Contract |
| --- | --- |
| `findByIds(ids)` / `forIds(ids)` | Return a transaction-bound `Flow`; an empty input is a safely collectable empty `Flow`, while missing and duplicate IDs follow Exposed `forIds` semantics. |
| `findByIdAndUpdate(id) { ... }` | Lock one row for update and run the non-suspending callback, or return `null`. |
| `findSingleByAndUpdate(op) { ... }` | Run the callback only when exactly one row matches; zero or multiple rows return `null`. |
| `reload(entity, flush)` | Remove the entity from the current cache and reload it; `flush = true` writes pending changes first. |

Collect every returned `Flow` before the surrounding `withTransaction` block
finishes. The callback forms are deliberately non-suspending and the caller
still owns commit, rollback, cancellation, and connection-pool lifecycle.

```kotlin
suspend fun renameUser(database: R2dbcDatabase, id: Long): String? =
    ExposedR2dbcDaoSupport(database).withTransaction {
        UserRepository.findByIdAndUpdate(id) { name = "Ada Lovelace" }
            ?.let { UserRepository.reload(it, flush = true) }
            ?.name
    }
```
