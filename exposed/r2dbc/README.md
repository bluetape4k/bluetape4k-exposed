# Module exposed-r2dbc

English | [한국어](./README.ko.md)

Provides extension functions and the Repository pattern for use with Exposed in R2DBC environments.

## Opt-in multi-row VALUES

Existing `batchInsert` calls keep the legacy path. Exposed 1.5.0 multi-row SQL is available through an additional overload with a required `useMultiRowValues` argument:

```kotlin
// Inside the caller's suspendTransaction {}:
repository.batchInsert(items, useMultiRowValues = true) { item ->
    this[Items.name] = item.name
}
```

`false` delegates to the existing overload, including its `ignore` and generated-value settings. The repository rejects `true` combined with `ignore=true` before consuming input or executing SQL, even for empty input: Exposed 1.5.0 cannot reliably map partially ignored multi-row results. Use the legacy path when ignoring conflicts.

For multi-row input, collection is bounded to the allowed row count plus one. The estimate `rows × table.columns.size` must not exceed 65,535 (SQLite: 32,766). This is not an exact bind count or a guarantee for every driver; use smaller chunks for expressions with multiple binds or lower driver limits. Valid empty input is a no-op. Oversized input is rejected before the binder/INSERT, without rolling back earlier work in the caller's transaction. On SQL failure, the caller must roll back.

H2/PostgreSQL tests cover ordinary inserts, nullable values, generated IDs and input order. MySQL/Oracle generated-key combinations are not verified; use `false` when reliable generated-ID mapping is required. With `shouldReturnGeneratedValues=false`, the mapper must not require DB-generated values. `saveAll` is unchanged. SQL tuple/parameter-set observations do not establish network round-trips or a speedup.

## Overview

`exposed-r2dbc` builds on the JetBrains Exposed R2DBC (Reactive Relational Database Connectivity) driver to deliver extensions for asynchronous, reactive database operations. Fully compatible with Kotlin Coroutines.

### Key Features

- **Repository
  pattern**: `R2dbcRepository<ID, E>`, `AuditableR2dbcRepository<ID, E, T>`, and `SoftDeletedR2dbcRepository<ID, E, T>` interfaces
- **Flow-based queries**: `findAll`, `findBy`, `findByField`, and others return `Flow<E>`
- **Batch insert support**: `BatchInsertOnConflictDoNothing` pattern
    - For PostgreSQL-compatible databases, uses `ON CONFLICT DO NOTHING` without pinning to a specific `id` column
- **Coroutines-friendly API**: All single-record lookup and mutation operations are `suspend` functions
- **Audit update support**: `AuditableR2dbcRepository` automatically sets `updatedAt` and `updatedBy`
- **Soft delete support**: `SoftDeletedR2dbcRepository`
- **Virtual Thread transactions**: `virtualThreadTransaction` — run R2DBC transactions on Java 21 Virtual Threads
- **R2DBC Readable extensions**: Type-safe column value accessors such as `Readable.getString` and `Readable.getLong`
- **SELECT \* support**: `ImplicitQuery` / `FieldSet.selectImplicitAll()` — generates `SELECT *` SQL
- **CTE SELECT queries**: `withCte()` / `withCtes()` for PostgreSQL/MySQL `WITH` and `WITH RECURSIVE`
- **Async table metadata**: `Table.suspendColumnMetadata()`, `suspendIndexes()`, and other async metadata APIs
- **Optimistic concurrency**: suspend `updateByIdOptimistic` with caller-owned retry and rollback

## Dependency boundary

`bluetape4k-exposed-r2dbc` is the DTO/`ResultRow` R2DBC repository module. Its
published API and runtime graph do not include `bluetape4k-exposed-dao`,
`org.jetbrains.exposed:exposed-dao`, or `org.jetbrains.exposed:exposed-jdbc`.
The module keeps the R2DBC repository path separate from Exposed DAO Entity
consumers.

If an application needs Exposed DAO `Entity`/`EntityClass`, add
`io.github.bluetape4k.exposed:bluetape4k-exposed-r2dbc-dao` explicitly and keep
that experimental API in a separate source set or consumer classpath. See the
[`exposed-r2dbc-dao` README](../r2dbc-dao/README.md) for the
`ExperimentalR2dbcDaoApi` contract.

Consumers that previously excluded
`bluetape4k-exposed-dao`, `org.jetbrains.exposed:exposed-dao`, or
`org.jetbrains.exposed:exposed-jdbc` as a workaround can remove those
exclusions after upgrading to a version containing this dependency boundary.

## Optimistic concurrency

Use the suspend `updateByIdOptimistic` inside the caller's
`suspendTransaction {}` when a non-null version column protects a row from lost
updates. It emits one conditional `UPDATE` matching the ID and
`expectedVersion`, then writes `nextVersion` in that same statement.

```kotlin
object VersionedUserTable: LongIdTable("versioned_users") {
    val name = varchar("name", 100)
    val version = integer("version").default(0)
}

suspendTransaction {
    userRepository.updateByIdOptimistic(
        id = userId,
        versionColumn = VersionedUserTable.version,
        expectedVersion = loadedUser.version,
        nextVersion = loadedUser.version + 1,
    ) {
        it[VersionedUserTable.name] = "Bob"
    }
}
```

When the repository already works with a record, the `VersionedRecord` contract
overload reuses the record's loaded version as `expectedVersion`. The repository
still owns `extractId`; the contract only supplies the read version, and the
caller must provide the version column and the next value explicitly.

```kotlin
data class VersionedUser(
    val id: Long,
    override val version: Int,
    val name: String,
) : VersionedRecord<Int>

suspendTransaction {
    userRepository.updateByIdOptimistic(
        record = loadedUser,
        versionColumn = VersionedUserTable.version,
        nextVersion = loadedUser.version + 1,
    ) {
        it[VersionedUserTable.name] = "Bob"
    }
}
```

This overload is a top-level suspend extension and does not mutate the record or
infer `nextVersion`. The caller still owns the surrounding transaction,
rollback, cancellation handling, and any retry after reloading the record. The
existing ID-based overload remains available when the caller already has an
explicit `expectedVersion`.

| Outcome | Contract |
|---|---|
| Success | Returns the affected row count (normally `1`) and stores `nextVersion`. |
| `OptimisticLockConflictException` | The ID exists, but its version no longer equals `expectedVersion`. MySQL uses `SELECT FOR UPDATE` to read the current `actualVersion` and keeps the row lock until the caller ends the transaction; other dialects follow caller isolation. |
| `OptimisticLockMissingRowException` | The ID does not exist in the current transaction. |
| Invalid input | `nextVersion <= expectedVersion` fails before SQL with `IllegalArgumentException`. |

The helper does not create, commit, rollback, or retry a transaction, and it
does not translate cancellation. The caller owns rollback and any explicit
retry after reading the latest version. No soft-delete predicate is added
automatically; active/deleted visibility remains an explicit repository
concern.

## Adding Dependencies

```kotlin
dependencies {
    implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-r2dbc:${version}")

    // R2DBC driver (examples)
    implementation("org.postgresql:r2dbc-postgresql:1.0.5.RELEASE")
    // or
    implementation("io.r2dbc:r2dbc-h2:1.0.0.RELEASE")
}
```

## High-throughput Pool Setup

`exposed-r2dbc` exposes `bluetape4k-r2dbc`, so Exposed R2DBC applications can reuse
`R2dbcPoolConfig.highThroughput()` and pass the resulting `ConnectionPool` to `R2dbcDatabase`.

```kotlin
import io.bluetape4k.r2dbc.pool.R2dbcPoolConfig
import io.bluetape4k.r2dbc.pool.r2dbcConnectionPool
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig

val url = "r2dbc:postgresql://user:secret@localhost:5432/app"
val pool = r2dbcConnectionPool(url) {
    val preset = R2dbcPoolConfig.highThroughput(
        maxSize = 128,
        poolName = "exposed-r2dbc",
    )

    maxSize = preset.maxSize
    initialSize = preset.initialSize
    minIdle = preset.minIdle
    acquireRetry = preset.acquireRetry
    maxPendingAcquire = preset.maxPendingAcquire
    maxAcquireTime = preset.maxAcquireTime
    maxCreateConnectionTime = preset.maxCreateConnectionTime
    maxValidationTime = preset.maxValidationTime
    validationDepth = preset.validationDepth
    validationQuery = null
    poolName = preset.poolName
}

val database = R2dbcDatabase.connect(
    connectionFactory = pool,
    databaseConfig = R2dbcDatabaseConfig {
        setUrl(url)
    },
)
```

For high-throughput services, keep
`validationQuery` unset unless the driver cannot validate locally. A SQL validation query adds a database round trip to the connection acquisition path.

Pool benchmarks live in `bluetape4k-r2dbc`: run `./gradlew :bluetape4k-r2dbc:benchmarkPoolConfig`,
`./gradlew :bluetape4k-r2dbc:benchmarkH2PoolAcquire`, `./gradlew :bluetape4k-r2dbc:benchmarkPostgresPoolAcquire`,
`./gradlew :bluetape4k-r2dbc:benchmarkMysql8PoolAcquire`, and `./gradlew :bluetape4k-r2dbc:benchmarkH2PoolContention`.

Measured local H2/PostgreSQL/MySQL8 benchmarks showed that pure acquire/close throughput is driver-specific, but once a request holds a connection for
`1-5 ms`, throughput is dominated by hold time and the default/high-throughput profiles converge. A separate contention benchmark with
`64` threads showed that
`maxSize` matters when concurrent requests exceed pool size. For Exposed repositories, prefer the high-throughput preset when the service needs bounded pending acquire, warmup, and finite acquisition timeout under load; prefer the default profile only for very short-lived internal jobs where overload protection is less important.

## Diagrams

### Core R2dbcRepository Structure

This architecture view shows the runtime contract: application code enters a caller-owned `suspendTransaction`, the repository maps `IdTable` rows to entities, read methods expose `Flow<E>`, and writes delegate to Exposed R2DBC statements.

![Core R2DBC repository structure diagram](../../docs/images/readme-diagrams/exposed-r2dbc-diagram-01.png)

### Repository Capability Map

This capability map separates repository CRUD, state extensions, SQL composition helpers, driver utilities, and virtual-thread execution helpers so readers can choose the lowest API boundary they need.

![R2DBC repository capability map](../../docs/images/readme-diagrams/exposed-r2dbc-diagram-02.png)

### suspend Transaction Flow

How CRUD operations are executed through `R2dbcRepository` inside a `suspendTransaction` block.

![R2DBC suspend transaction sequence diagram](../../docs/images/readme-diagrams/exposed-r2dbc-sequence-01.png)

### Soft-delete Visibility Flow

Soft-delete operations update the `isDeleted` flag. Later reads choose `findAll`, `findActive`, or `findDeleted`
explicitly, so the visibility boundary stays under caller control.

![R2DBC soft-delete visibility flow diagram](../../docs/images/readme-diagrams/exposed-r2dbc-sequence-02.png)

## Basic Usage

### 1. Implementing R2dbcRepository

```kotlin
import io.bluetape4k.exposed.r2dbc.repository.LongR2dbcRepository
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.r2dbc.insertAndGetId
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction

data class ActorRecord(
    val id: Long = 0L,
    val firstName: String,
    val lastName: String,
)

object ActorTable: LongIdTable("actors") {
    val firstName = varchar("first_name", 50)
  val lastName = varchar("last_name", 50)
}

class ActorRepository: LongR2dbcRepository<ActorRecord> {
    override val table = ActorTable
    override fun extractId(entity: ActorRecord) = entity.id

    override suspend fun ResultRow.toEntity() = ActorRecord(
      id = this[ActorTable.id].value,
        firstName = this[ActorTable.firstName],
      lastName = this[ActorTable.lastName],
    )

    suspend fun save(record: ActorRecord): ActorRecord {
        val id = ActorTable.insertAndGetId {
            it[firstName] = record.firstName
          it[lastName] = record.lastName
        }
        return record.copy(id = id.value)
    }
}

// Usage
suspendTransaction {
    val repo = ActorRepository()
    val saved = repo.save(ActorRecord(firstName = "Johnny", lastName = "Depp"))

    val found = repo.findById(saved.id)                              // suspend, throws if not found
    val foundOrNull = repo.findByIdOrNull(saved.id)                  // suspend, returns null if not found
    val all = repo.findAll(limit = 10).toList()                      // Flow<E>
    val byName = repo.findBy { ActorTable.lastName eq "Depp" }.toList()
    val page = repo.findPage(pageNumber = 0, pageSize = 20)          // suspend
}
```

### 2. Typed cursor pagination

Use the suspending `findCursorPage` extension inside the caller-owned `suspendTransaction`. It returns a materialized `ExposedCursorPage`, so the row mapping and connection release complete before the transaction boundary closes.

```kotlin
import io.bluetape4k.exposed.r2dbc.repository.findCursorPage
import org.jetbrains.exposed.v1.core.SortOrder

suspendTransaction {
    val first = repo.findCursorPage(
        pageSize = 20,
        predicate = { ActorTable.lastName eq "Depp" },
    )
    val next = repo.findCursorPage(
        pageSize = 20,
        cursor = first.nextCursor,
        sortOrder = SortOrder.ASC,
        predicate = { ActorTable.lastName eq "Depp" },
    )
}
```

The cursor is the raw non-null primary-key value. Each call issues one bounded `SELECT` with
`LIMIT pageSize + 1`, never a count or offset query, and accepts `pageSize` from 1 through 10,000. All six `SortOrder` variants are supported; ascending variants use strict `>`, descending variants use strict `<`, and null-placement variants only preserve direction. The caller owns token encoding, signing, expiry, tenant/authorization scope, and reuse of the same sort and predicate. There is no snapshot guarantee. The default predicate is `Op.TRUE`, so soft-deleted rows require an explicit active predicate. Cancellation rethrows `CancellationException` and releases the connection through the surrounding transaction/pool.

### 3. Implementing AuditableR2dbcRepository

```kotlin
import io.bluetape4k.exposed.core.auditable.AuditableLongIdTable
import io.bluetape4k.exposed.r2dbc.repository.LongAuditableR2dbcRepository

object ArticleTable : AuditableLongIdTable("articles") {
    val title = varchar("title", 100)
    val category = varchar("category", 50)
}

data class ArticleRecord(
    val id: Long = 0L,
    val title: String,
    val category: String,
)

class ArticleRepository : LongAuditableR2dbcRepository<ArticleRecord, ArticleTable> {
    override val table = ArticleTable
    override fun extractId(entity: ArticleRecord) = entity.id

    override suspend fun ResultRow.toEntity() = ArticleRecord(
        id       = this[ArticleTable.id].value,
        title    = this[ArticleTable.title],
        category = this[ArticleTable.category],
    )
}

suspendTransaction {
    val repo = ArticleRepository()

    repo.auditedUpdateById(1L, updatedBy = "editor") {
        it[title] = "Published"
    }

    repo.auditedUpdateAll(
        updatedBy = "batch",
        predicate = { ArticleTable.category eq "draft" },
    ) {
        it[category] = "published"
    }
}
```

`updatedAt` is assigned with the database `CURRENT_TIMESTAMP`, and `updatedBy` uses the explicit
`updatedBy` argument. If `updatedBy` is omitted, the value is captured from `UserContext.getCurrentUser()`. Plain `updateById()` and `updateAll()` do not set audit columns.

### 4. Implementing SoftDeletedR2dbcRepository

```kotlin
import io.bluetape4k.exposed.core.dao.id.SoftDeletedIdTable
import io.bluetape4k.exposed.r2dbc.repository.LongSoftDeletedR2dbcRepository

object ContactTable : SoftDeletedIdTable<Long>("contacts") {
    override val id = long("id").autoIncrement().entityId()
    val name = varchar("name", 100)
    override val primaryKey = PrimaryKey(id)
}

data class ContactRecord(
    val id: Long = 0L,
    val name: String,
    val isDeleted: Boolean = false,
)

class ContactRepository : LongSoftDeletedR2dbcRepository<ContactRecord, ContactTable> {
    override val table = ContactTable
    override fun extractId(entity: ContactRecord) = entity.id

    override suspend fun ResultRow.toEntity() = ContactRecord(
        id        = this[ContactTable.id].value,
        name      = this[ContactTable.name],
        isDeleted = this[ContactTable.isDeleted],
    )
}

suspendTransaction {
    val repo = ContactRepository()

    // Soft delete
    repo.softDeleteById(1L)

    // Query only active records (isDeleted = false)
    val active = repo.findActive().toList()

    // Query only deleted records
    val deleted = repo.findDeleted().toList()

    // Restore
    repo.restoreById(1L)

    // Paginated active records
    val page = repo.findActivePage(pageNumber = 0, pageSize = 20)
}
```

### 5. Batch insert / Upsert

```kotlin
suspendTransaction {
    val repo = ActorRepository()

    // Batch insert
    val inserted = repo.batchInsert(actorList) { actor ->
        this[ActorTable.firstName] = actor.firstName
        this[ActorTable.lastName]  = actor.lastName
    }

    // Batch upsert
    val upserted = repo.batchUpsert(actorList) { actor ->
        this[ActorTable.firstName] = actor.firstName
        this[ActorTable.lastName]  = actor.lastName
    }
}
```

Because
`BatchInsertOnConflictDoNothing` does not pin the conflict target to a specific column on PostgreSQL-compatible databases, it works with tables that use unique columns or indexes other than
`id`.

### 6. Common Table Expressions

```kotlin
import io.bluetape4k.exposed.core.CteTable
import io.bluetape4k.exposed.r2dbc.withCte
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.r2dbc.select

suspendTransaction {
    val activeUsers = CteTable(
        name = "active_users",
        query = UserTable
            .select(UserTable.id, UserTable.name)
            .where { UserTable.active eq true }
    )

    activeUsers
        .select(activeUsers[UserTable.id], activeUsers[UserTable.name])
        .withCte(activeUsers)
        .orderBy(activeUsers[UserTable.id])
        .toList()
}
```

`withCte()` renders the CTE body and the final SELECT through the same Exposed `QueryBuilder`, so prepared parameters from CTE predicates keep their binding order.

## R2dbcRepository Key Methods

| Method                                  | Suspend | Return type                | Description                             |
|-----------------------------------------|---------|----------------------------|-----------------------------------------|
| `count()`                               | yes     | `Long`                     | Total record count                      |
| `countBy(predicate)`                    | yes     | `Long`                     | Count matching records                  |
| `existsById(id)`                        | yes     | `Boolean`                  | Check existence by ID                   |
| `existsBy(predicate)`                   | yes     | `Boolean`                  | Check existence by condition            |
| `findById(id)`                          | yes     | `E`                        | Find by ID (throws if not found)        |
| `findByIdOrNull(id)`                    | yes     | `E?`                       | Find by ID (returns null if not found)  |
| `findAll(limit, offset, ...)`           | no      | `Flow<E>`                  | Find all (supports paging and sorting)  |
| `findWithFilters(...)`                  | no      | `Flow<E>`                  | Find with multiple AND conditions       |
| `findBy(...)`                           | no      | `Flow<E>`                  | Alias for `findWithFilters`             |
| `findFirstOrNull(...)`                  | yes     | `E?`                       | First matching entity                   |
| `findLastOrNull(...)`                   | yes     | `E?`                       | Last matching entity                    |
| `findByField(field, value)`             | no      | `Flow<E>`                  | Find by a specific column value         |
| `findByFieldOrNull(field, value)`       | yes     | `E?`                       | First result matching a specific column |
| `findAllByIds(ids)`                     | no      | `Flow<E>`                  | Find multiple entities by IDs           |
| `findPage(pageNumber, pageSize, ...)`   | yes     | `ExposedPage<E>`           | Paginated query                         |
| `findCursorPage(pageSize, cursor, ...)` | yes     | `ExposedCursorPage<E, ID>` | Typed primary-key cursor page           |
| `deleteById(id)`                        | yes     | `Int`                      | Delete by ID                            |
| `deleteAll(op)`                         | yes     | `Int`                      | Delete matching records                 |
| `deleteAllByIds(ids)`                   | yes     | `Int`                      | Delete multiple records by IDs          |
| `updateById(id, ...)`                   | yes     | `Int`                      | Update by ID                            |
| `updateAll(predicate, ...)`             | yes     | `Int`                      | Bulk update matching records            |
| `batchInsert(entities, ...)`            | yes     | `List<E>`                  | Batch insert                            |
| `batchUpsert(entities, ...)`            | yes     | `List<E>`                  | Batch upsert                            |

## SoftDeletedR2dbcRepository Additional Methods

| Method                                      | Suspend | Return type      | Description                          |
|---------------------------------------------|---------|------------------|--------------------------------------|
| `softDeleteById(id)`                        | yes     | `Unit`           | Soft delete by ID (`isDeleted=true`) |
| `restoreById(id)`                           | yes     | `Unit`           | Restore a soft-deleted record by ID  |
| `countActive(predicate)`                    | yes     | `Long`           | Count active records                 |
| `countDeleted(predicate)`                   | yes     | `Long`           | Count deleted records                |
| `findActive(limit, offset, ...)`            | no      | `Flow<E>`        | Find only active records             |
| `findDeleted(limit, offset, ...)`           | no      | `Flow<E>`        | Find only deleted records            |
| `softDeleteAll(predicate)`                  | yes     | `Int`            | Bulk soft delete matching records    |
| `restoreAll(predicate)`                     | yes     | `Int`            | Bulk restore matching records        |
| `findActivePage(pageNumber, pageSize, ...)` | yes     | `ExposedPage<E>` | Paginated query of active records    |

## AuditableR2dbcRepository Additional Methods

### Audited optimistic update

Use the suspend `auditedUpdateByIdOptimistic` overload when a non-null version
column protects an auditable row. It combines the ID/version compare-and-set,
business columns, `nextVersion`, `updatedBy`, and DB `CURRENT_TIMESTAMP` in one
`UPDATE` statement.

```kotlin
object VersionedArticleTable : AuditableLongIdTable("versioned_articles") {
    val title = varchar("title", 255)
    val version = integer("version").default(0)
}

suspendTransaction {
    val loaded = repo.findById(articleId)
    repo.auditedUpdateByIdOptimistic(
        record = loaded,
        versionColumn = VersionedArticleTable.version,
        nextVersion = loaded.version + 1,
        updatedBy = "editor",
    ) {
        it[VersionedArticleTable.title] = "Published"
    }
}
```

The record overload reads `expectedVersion` from `VersionedRecord.version`; the
caller supplies the version column and next value. A stale record raises
`OptimisticLockConflictException`, a missing ID raises
`OptimisticLockMissingRowException`, and a failed compare-and-set leaves both
business and audit columns unchanged. The helper does not create, commit,
rollback, or retry a transaction, and it does not intercept cancellation; the
caller owns the surrounding `suspendTransaction {}` boundary and any retry after
reloading the record. Keep version and audit assignments out of the callback.

| Method                                        | Suspend | Return type | Description                        |
|-----------------------------------------------|---------|-------------|------------------------------------|
| `auditedUpdateById(id, updatedBy, ...)`       | yes     | `Int`       | Update by ID and set audit columns |
| `auditedUpdateAll(updatedBy, predicate, ...)` | yes     | `Int`       | Bulk update and set audit columns  |
| `auditedUpdateByIdOptimistic(id, ...)`        | yes     | `Int`       | Conditional update with version and audit columns |
| `auditedUpdateByIdOptimistic(record, ...)`   | yes     | `Int`       | Record-version overload             |

## Convenience Type Aliases

| Interface                              | Primary key type   |
|----------------------------------------|--------------------|
| `IntR2dbcRepository`                   | `Int`              |
| `LongR2dbcRepository`                  | `Long`             |
| `KotlinUuidR2dbcRepository`            | `kotlin.uuid.Uuid` |
| `JavaUuidR2dbcRepository`              | `java.util.UUID`   |
| `StringR2dbcRepository`                | `String`           |
| `IntAuditableR2dbcRepository`          | `Int`              |
| `LongAuditableR2dbcRepository`         | `Long`             |
| `UUIDAuditableR2dbcRepository`         | `java.util.UUID`   |
| `IntSoftDeletedR2dbcRepository`        | `Int`              |
| `LongSoftDeletedR2dbcRepository`       | `Long`             |
| `KotlinUuidSoftDeletedR2dbcRepository` | `kotlin.uuid.Uuid` |
| `JavaUuidSoftDeletedR2dbcRepository`   | `java.util.UUID`   |
| `StringSoftDeletedR2dbcRepository`     | `String`           |

### UUID repository naming in 2.0

`kotlin.uuid.Uuid` and `java.util.UUID` repository specializations now use filesystem-safe JVM class names. Update source imports and implementation supertypes as follows:

| 1.x source name                  | 2.0 canonical name                     | Binary compatibility |
|----------------------------------|----------------------------------------|----------------------|
| `UuidR2dbcRepository`            | `KotlinUuidR2dbcRepository`            | Recompile required   |
| `UUIDR2dbcRepository`            | `JavaUuidR2dbcRepository`              | Recompile required   |
| `UuidSoftDeletedR2dbcRepository` | `KotlinUuidSoftDeletedR2dbcRepository` | Recompile required   |
| `UUIDSoftDeletedR2dbcRepository` | `JavaUuidSoftDeletedR2dbcRepository`   | Recompile required   |

The 1.x names remain deprecated source-only typealiases in 2.0. They do not produce legacy JVM classes, so compiled consumers must be rebuilt against the canonical names.

## Virtual Thread Transactions

Run R2DBC transactions on Java 21 Virtual Threads.

```kotlin
import io.bluetape4k.exposed.r2dbc.virtualThreadTransaction

// Using the default VirtualThreadExecutor
val count = virtualThreadTransaction(db = database) {
    UserTable.selectAll().count()
}

// Using a custom Executor
val executor = Executors.newSingleThreadExecutor()
try {
    val result = virtualThreadTransaction(executor = executor, db = database) {
        UserTable.insert { it[name] = "Alice" }
        UserTable.selectAll().count()
    }
} finally {
    executor.shutdown()
}
```

Custom executors are caller-owned. The transaction helper validates that they are active, but it does not shut them down after execution.

## R2DBC Readable Column Value Access

Type-safe column value accessor extensions for `io.r2dbc.spi.Readable`.

```kotlin
import io.bluetape4k.exposed.r2dbc.getString
import io.bluetape4k.exposed.r2dbc.getLong
import io.bluetape4k.exposed.r2dbc.getLocalDate

// Index-based access
val name: String = readable.getString(0)
val id: Long = readable.getLong(1)

// Column-name-based access (nullable)
val nickname: String? = readable.getStringOrNull("nickname")
val birthday: LocalDate? = readable.getLocalDateOrNull("birthday")

// ExposedBlob access (suspend function)
val blob: ExposedBlob = readable.getExposedBlob("data")
val blobOrNull: ExposedBlob? = readable.getExposedBlobOrNull("data")
```

Supported types: `String`, `Boolean`, `Char`, `Byte`, `Short`, `Int`, `Long`, `Float`, `Double`,
`BigDecimal`, `ByteArray`, `Date`, `Timestamp`, `Instant`, `LocalDate`, `LocalTime`,
`LocalDateTime`, `OffsetDateTime`, `UUID`, `ExposedBlob`

## SELECT * Support

`ImplicitQuery` generates `SELECT *` instead of an explicit column list.

```kotlin
import io.bluetape4k.exposed.r2dbc.selectImplicitAll

// SELECT * FROM actors WHERE ...
val rows = ActorTable.selectImplicitAll()
    .where { ActorTable.lastName eq "Depp" }
    .toList()
```

## Key Files and Classes

| File                                           | Description                                        |
|------------------------------------------------|----------------------------------------------------|
| `repository/R2dbcRepository.kt`                | R2DBC Repository base interface                    |
| `repository/SoftDeletedR2dbcRepository.kt`     | Soft Delete R2DBC Repository                       |
| `TableExtensions.kt`                           | Async table metadata extension functions           |
| `QueryExtensions.kt`                           | Flow/Query extensions (`forEach`, `any`, etc.)     |
| `ReadableExtensions.kt`                        | Type-safe R2DBC Readable column value accessors    |
| `ImplicitSelectAll.kt`                         | `SELECT *` query (`ImplicitQuery`)                 |
| `virtualThreadTransaction.kt`                  | Java 21 Virtual Thread-based transaction execution |
| `statements/BatchInsertOnConflictDoNothing.kt` | ON CONFLICT DO NOTHING batch insert                |

## Testing

### Application-owned idempotency boundary

The PostgreSQL integration fixture in
[`ApplicationOwnedIdempotencyRecordR2dbcTest`](src/test/kotlin/io/bluetape4k/exposed/r2dbc/idempotency/ApplicationOwnedIdempotencyRecordR2dbcTest.kt)
demonstrates a test-local idempotency record; this module does not expose a public idempotency repository API.

- The database enforces one `(scope, idempotency_key)` record and compare-and-set updates for owner-token finalization and stale-owner replacement.
- The application owns scope selection, request-fingerprint calculation, stale timeout, retry behavior, and result-reference retention.
- Persist hashes and opaque result references rather than raw payloads or PII. Keep metric and log labels bounded to values such as state and policy.
- These boundaries diagnose and resolve interrupted owners; they do not claim exactly-once delivery and do not replace an outbox.

```bash
./gradlew :bluetape4k-exposed-r2dbc:test
```

## References

- [JetBrains Exposed R2DBC](https://github.com/JetBrains/Exposed)
- [R2DBC Specification](https://r2dbc.io/)
- [Kotlin Coroutines](https://kotlinlang.org/docs/coroutines-overview.html)
