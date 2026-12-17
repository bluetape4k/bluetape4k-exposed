# Module exposed-r2dbc

[English](./README.md) | 한국어

Exposed R2DBC 환경에서 사용할 수 있는 확장 함수와 Repository 패턴을 제공합니다.

## Multi-row VALUES 선택

기존 `batchInsert` 호출은 기존 경로를 유지한다. Exposed 1.5.0의 multi-row SQL은 필수 `useMultiRowValues` 인자를 가진 추가 overload로 선택한다.

```kotlin
// 호출자가 연 suspendTransaction {} 내부:
repository.batchInsert(items, useMultiRowValues = true) { item ->
    this[Items.name] = item.name
}
```

`false`는 `ignore`와 생성 값 요청 설정을 포함해 기존 overload에 위임한다. Repository는 `true`와 `ignore=true` 조합을 빈 입력에서도 순회·SQL 실행 전에 거부한다. Exposed 1.5.0의 부분 충돌 반환 결과를 정확히 매핑할 수 없기 때문이다. 충돌 무시가 필요하면 기존 경로를 사용한다.

Multi-row 입력은 허용 행 수 + 1개까지만 수집한다.
`행 수 × table.columns.size` 추정치는 65,535 (SQLite: 32,766)를 넘을 수 없다. 실제 bind 수나 모든 driver의 한도를 보장하는 값은 아니다. 다중 bind 표현식이나 더 작은 driver 한도는 청크 크기를 줄여 처리한다. 허용된 빈 입력은 no-op이다. 초과 입력은 바인더·INSERT 전에 거부하지만 호출자 트랜잭션의 선행 쓰기는 취소하지 않는다. SQL 오류가 발생하면 호출자가 rollback해야 한다.

H2/PostgreSQL 테스트는 일반 삽입, nullable 값, 생성 ID와 입력 순서를 검증한다. MySQL/Oracle의 생성 키 조합은 미검증이며, 정확한 생성 ID 매핑이 필요하면 `false`를 사용한다.
`shouldReturnGeneratedValues=false`일 때 mapper는 DB 생성 값을 요구하면 안 된다.
`saveAll`은 변경하지 않는다. SQL tuple·parameter-set 관찰은 네트워크 round-trip이나 성능 배수의 근거가 아니다.

## 개요

`exposed-r2dbc`는 JetBrains Exposed의 R2DBC (Reactive Relational Database Connectivity) 드라이버를 사용하여 비동기/반응형 데이터베이스 작업을 수행할 수 있는 확장 기능을 제공합니다. Kotlin Coroutines와 완벽하게 호환됩니다.

### 주요 기능

- **Repository 패턴**: `R2dbcRepository<ID, E>`, `AuditableR2dbcRepository<ID, E, T>`,
  `SoftDeletedR2dbcRepository<ID, E, T>` 인터페이스
- **Flow 기반 조회**: `findAll`, `findBy`, `findByField` 등이 `Flow<E>` 반환
- **Batch Insert 지원**: 충돌 무시 배치 삽입 (`BatchInsertOnConflictDoNothing`) 패턴
    - PostgreSQL 계열은 특정 `id` 컬럼에 고정하지 않고 `ON CONFLICT DO NOTHING`으로 동작
- **Coroutines 친화 API**: 모든 단건 조회/변경 연산이 `suspend` 함수
- **감사 UPDATE 지원**: `AuditableR2dbcRepository`가 `updatedAt`, `updatedBy` 자동 설정
- **Soft Delete 지원**: `SoftDeletedR2dbcRepository`
- **가상 스레드 트랜잭션**: `virtualThreadTransaction` — Java 21 Virtual Thread 기반 R2DBC 트랜잭션 실행
- **R2DBC Readable 확장**: `Readable.getString`, `Readable.getLong` 등 타입 안전 컬럼 값 조회 확장 함수
- **SELECT \* 지원**: `ImplicitQuery` / `FieldSet.selectImplicitAll()` — `SELECT *` SQL 생성
- **CTE SELECT 쿼리**: PostgreSQL/MySQL `WITH`, `WITH RECURSIVE`를 위한 `withCte()` / `withCtes()`
- **테이블 메타데이터 조회**: `Table.suspendColumnMetadata()`, `suspendIndexes()` 등 비동기 메타데이터 API
- **낙관적 동시성 제어**: 호출자가 retry와 rollback을 소유하는 suspend `updateByIdOptimistic`

## 의존성 경계

`bluetape4k-exposed-r2dbc`는 DTO/`ResultRow` 기반 R2DBC repository 모듈이다.
게시 API와 runtime 그래프에는 `bluetape4k-exposed-dao`,
`org.jetbrains.exposed:exposed-dao`, `org.jetbrains.exposed:exposed-jdbc`가
포함되지 않는다. R2DBC repository 경로와 Exposed DAO Entity consumer 경로를
분리한다.

Exposed DAO `Entity`/`EntityClass`가 필요하면
`io.github.bluetape4k.exposed:bluetape4k-exposed-r2dbc-dao`를 명시적으로
추가하고, 실험 API는 별도 source set 또는 consumer classpath에서 사용한다.
`ExperimentalR2dbcDaoApi` 계약은
[`exposed-r2dbc-dao README`](../r2dbc-dao/README.ko.md)에서 확인한다.

기존 consumer가 우회책으로
`bluetape4k-exposed-dao`, `org.jetbrains.exposed:exposed-dao`,
`org.jetbrains.exposed:exposed-jdbc`를 제외했다면, 이 의존성 경계가 포함된
버전으로 업그레이드한 뒤 해당 exclusion을 제거한다.

## 낙관적 동시성 제어

nullable이 아닌 version column으로 lost update를 막아야 할 때 호출자의
`suspendTransaction {}` 안에서 suspend `updateByIdOptimistic`을 사용합니다.
ID와 `expectedVersion`이 일치하는 하나의 조건부 `UPDATE`를 실행하고,
같은 statement에서 `nextVersion`을 기록합니다.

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

Repository가 이미 레코드를 사용한다면 `VersionedRecord` 계약 overload가
레코드에서 읽은 version을 `expectedVersion`으로 사용합니다. 기본 키 추출은
계속 repository의 `extractId`가 담당합니다. 이 계약은 읽은 version만
제공하며, 호출자가 version column과 다음 값을 명시해야 합니다.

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

이 overload는 top-level suspend extension이며 레코드를 변경하거나
`nextVersion`을 추론하지 않습니다. 주변 transaction, rollback,
cancellation 처리와 레코드를 다시 읽은 뒤의 명시적 retry는 호출자가
소유합니다. 이미 `expectedVersion`을 직접 가진 호출자는 기존 ID 기반
overload를 계속 사용할 수 있습니다.

| 결과 | 계약 |
|---|---|
| 성공 | 영향을 받은 행 수(일반적으로 `1`)를 반환하고 `nextVersion`을 저장합니다. |
| `OptimisticLockConflictException` | ID는 있지만 version이 `expectedVersion`과 다릅니다. MySQL은 `SELECT FOR UPDATE`로 transaction에 고정된 조회 결과가 아닌 현재 version을 읽고, 호출자가 transaction을 끝낼 때까지 행 lock을 유지합니다. 다른 dialect는 호출 transaction의 isolation level을 따릅니다. |
| `OptimisticLockMissingRowException` | 현재 transaction에 해당 ID가 없습니다. |
| 잘못된 입력 | `nextVersion <= expectedVersion`이면 SQL 전에 `IllegalArgumentException`이 발생합니다. |

helper는 transaction을 생성하거나 commit, rollback, retry를 자동으로
수행하지 않으며 cancellation을 변환하지 않습니다. 최신 version을 읽은
뒤 rollback과 명시적 재시도는 호출자가 소유합니다. soft-delete predicate도
자동으로 추가하지 않으므로 활성/삭제 행의 가시성은 repository에서
명시적으로 결정해야 합니다.

## 의존성 추가

```kotlin
dependencies {
    implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-r2dbc:${version}")

    // R2DBC 드라이버 (예시)
    implementation("org.postgresql:r2dbc-postgresql:1.0.5.RELEASE")
    // 또는
    implementation("io.r2dbc:r2dbc-h2:1.0.0.RELEASE")
}
```

## 고처리량 풀 설정

`exposed-r2dbc`는 `bluetape4k-r2dbc`를 노출하므로 Exposed R2DBC 애플리케이션에서도
`R2dbcPoolConfig.highThroughput()`을 재사용하고 생성된 `ConnectionPool`을 `R2dbcDatabase`에 전달할 수 있습니다.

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

고처리량 서비스에서는 드라이버가 로컬 검증을 지원하지 않는 경우가 아니라면 `validationQuery`를 비워두는 것을 권장합니다. SQL 검증 쿼리는 커넥션 획득 경로마다 데이터베이스 왕복을 추가합니다.

풀 benchmark는 `bluetape4k-r2dbc`에 있습니다. `./gradlew :bluetape4k-r2dbc:benchmarkPoolConfig`,
`./gradlew :bluetape4k-r2dbc:benchmarkH2PoolAcquire`, `./gradlew :bluetape4k-r2dbc:benchmarkPostgresPoolAcquire`,
`./gradlew :bluetape4k-r2dbc:benchmarkMysql8PoolAcquire`,
`./gradlew :bluetape4k-r2dbc:benchmarkH2PoolContention`으로 실행합니다.

로컬 H2/PostgreSQL/MySQL8 실측에서는 순수 acquire/close 처리량은 드라이버마다 달랐지만, 요청이 커넥션을
`1-5 ms` 점유하면 처리량은 점유 시간에 지배되고 기본/고처리량 profile이 수렴했습니다. 별도 `64` threads contention benchmark에서는 동시 요청 수가 풀 크기를 넘을 때
`maxSize` 영향이 뚜렷했습니다. Exposed repository 서비스에서는 부하 상황에서 bounded pending acquire, warmup, 유한한 acquisition timeout이 필요하면 high-throughput 프리셋을 우선하고, 과부하 보호보다 짧은 내부 작업의 순수 처리량이 중요한 경우에만 기본 profile을 우선하세요.

## 다이어그램

### R2dbcRepository 핵심 구조

이 아키텍처 그림은 런타임 계약을 보여줍니다. 애플리케이션 코드는 직접 연 `suspendTransaction` 안에서 repository를 호출하고, repository는 `IdTable` 행을 엔티티로 매핑하며, 읽기 메서드는 `Flow<E>`를 반환하고 쓰기 메서드는 Exposed R2DBC statement로 위임합니다.

![Core R2DBC repository structure diagram](../../docs/images/readme-diagrams/exposed-r2dbc-diagram-01.png)

### Repository 기능 지도

이 기능 지도는 repository CRUD, 상태 확장, SQL 조합 helper, driver utility, virtual-thread 실행 helper를 나눠 보여줍니다. 필요한 API 경계를 가장 낮은 수준에서 고르기 쉽도록 정리했습니다.

![R2DBC repository capability map](../../docs/images/readme-diagrams/exposed-r2dbc-diagram-02.png)

### suspend 트랜잭션 흐름

`suspendTransaction` 블록 내에서 `R2dbcRepository`를 통해 CRUD 연산이 수행되는 흐름입니다.

![R2DBC suspend transaction sequence diagram](../../docs/images/readme-diagrams/exposed-r2dbc-sequence-01.png)

### Soft-delete 가시성 흐름

Soft-delete 연산은 `isDeleted` 플래그만 갱신합니다. 이후 읽기는 `findAll`, `findActive`, `findDeleted` 중 하나를 명시적으로 선택하므로, 어떤 행까지 보일지는 호출자가 정합니다.

![R2DBC soft-delete visibility flow diagram](../../docs/images/readme-diagrams/exposed-r2dbc-sequence-02.png)

## 기본 사용법

### 1. R2dbcRepository 구현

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

// 사용 예시
suspendTransaction {
    val repo = ActorRepository()
    val saved = repo.save(ActorRecord(firstName = "Johnny", lastName = "Depp"))

    val found = repo.findById(saved.id)                              // suspend, 없으면 예외
    val foundOrNull = repo.findByIdOrNull(saved.id)                  // suspend, 없으면 null
    val all = repo.findAll(limit = 10).toList()                      // Flow<E>
    val byName = repo.findBy { ActorTable.lastName eq "Depp" }.toList()
    val page = repo.findPage(pageNumber = 0, pageSize = 20)          // suspend
}
```

### 2. 타입이 있는 커서 페이징

호출자가 소유한 `suspendTransaction` 안에서 suspend `findCursorPage` 확장을 사용합니다. 결과는
`ExposedCursorPage`로 메모리에 완성되어 반환되므로 트랜잭션 경계가 닫히기 전에 행 매핑과 연결 정리가 끝납니다.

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

커서는 null이 아닌 기본 키 원시 값입니다. 한 번의 호출은 `LIMIT pageSize + 1`을 사용하는 제한된 SELECT 하나만 실행하며 count나 offset 쿼리를 실행하지 않습니다. `pageSize`는 1부터 10,000까지이고, 여섯 가지 `SortOrder` 변형을 지원합니다. 오름차순은 엄격한 `>`, 내림차순은 엄격한 `<`를 사용하며 null 배치 변형은 방향만 유지합니다. 토큰 인코딩, 서명, 만료, tenant/권한 범위, 같은 정렬과 predicate의 재사용은 호출자 책임이고 호출 사이의 동일한 조회 기준은 보장하지 않습니다. 기본 predicate가
`Op.TRUE`이므로 논리 삭제 행은 활성 조건을 명시해야 합니다. 취소 시 `CancellationException`을 그대로 다시 던지고 바깥 트랜잭션/pool이 연결을 정리합니다.

### 3. AuditableR2dbcRepository 구현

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

`updatedAt`은 DB `CURRENT_TIMESTAMP`로 설정되고, `updatedBy`는 명시한 `updatedBy` 인자를 사용합니다.
`updatedBy`를 생략하면 호출 시점의 `UserContext.getCurrentUser()` 값을 캡처합니다. 일반 `updateById()`, `updateAll()`은 감사 컬럼을 설정하지 않습니다.

### 4. SoftDeletedR2dbcRepository 구현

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

    // 논리 삭제
    repo.softDeleteById(1L)

    // 활성 레코드만 조회 (isDeleted = false)
    val active = repo.findActive().toList()

    // 삭제된 레코드만 조회
    val deleted = repo.findDeleted().toList()

    // 복원
    repo.restoreById(1L)

    // 활성 레코드 페이징
    val page = repo.findActivePage(pageNumber = 0, pageSize = 20)
}
```

### 5. 배치 삽입 / Upsert

```kotlin
suspendTransaction {
    val repo = ActorRepository()

    // 배치 삽입
    val inserted = repo.batchInsert(actorList) { actor ->
        this[ActorTable.firstName] = actor.firstName
        this[ActorTable.lastName]  = actor.lastName
    }

    // 배치 Upsert
    val upserted = repo.batchUpsert(actorList) { actor ->
        this[ActorTable.firstName] = actor.firstName
        this[ActorTable.lastName]  = actor.lastName
    }
}
```

`BatchInsertOnConflictDoNothing`는 PostgreSQL 계열에서 conflict target을 특정 컬럼으로 고정하지 않으므로,
`id`가 아닌 unique 컬럼 또는 unique index를 사용하는 테이블에도 그대로 적용할 수 있습니다.

### 6. Common Table Expression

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

`withCte()`는 CTE 본문과 최종 SELECT를 같은 Exposed `QueryBuilder`로 렌더링하므로 CTE predicate의 prepared parameter binding 순서를 유지합니다.

## R2dbcRepository 주요 메서드

| 메서드                                  | suspend 여부 | 반환 타입                  | 설명                          |
|-----------------------------------------|--------------|----------------------------|-------------------------------|
| `count()`                               | suspend      | `Long`                     | 전체 레코드 수                |
| `countBy(predicate)`                    | suspend      | `Long`                     | 조건에 맞는 레코드 수         |
| `existsById(id)`                        | suspend      | `Boolean`                  | ID로 존재 여부 확인           |
| `existsBy(predicate)`                   | suspend      | `Boolean`                  | 조건으로 존재 여부 확인       |
| `findById(id)`                          | suspend      | `E`                        | ID로 단건 조회 (없으면 예외)  |
| `findByIdOrNull(id)`                    | suspend      | `E?`                       | ID로 단건 조회 (없으면 null)  |
| `findAll(limit, offset, ...)`           | —            | `Flow<E>`                  | 전체 조회 (페이징/정렬 지원)  |
| `findWithFilters(...)`                  | —            | `Flow<E>`                  | 다중 조건 AND 조합 조회       |
| `findBy(...)`                           | —            | `Flow<E>`                  | `findWithFilters`의 alias     |
| `findFirstOrNull(...)`                  | suspend      | `E?`                       | 조건에 맞는 첫 번째 엔티티    |
| `findLastOrNull(...)`                   | suspend      | `E?`                       | 조건에 맞는 마지막 엔티티     |
| `findByField(field, value)`             | —            | `Flow<E>`                  | 특정 컬럼 값으로 조회         |
| `findByFieldOrNull(field, value)`       | suspend      | `E?`                       | 특정 컬럼 값으로 첫 번째 조회 |
| `findAllByIds(ids)`                     | —            | `Flow<E>`                  | 여러 ID로 일괄 조회           |
| `findPage(pageNumber, pageSize, ...)`   | suspend      | `ExposedPage<E>`           | 페이징 조회                   |
| `findCursorPage(pageSize, cursor, ...)` | suspend      | `ExposedCursorPage<E, ID>` | 타입이 있는 기본 키 커서 조회 |
| `deleteById(id)`                        | suspend      | `Int`                      | ID로 삭제                     |
| `deleteAll(op)`                         | suspend      | `Int`                      | 조건에 맞는 레코드 삭제       |
| `deleteAllByIds(ids)`                   | suspend      | `Int`                      | 여러 ID로 일괄 삭제           |
| `updateById(id, ...)`                   | suspend      | `Int`                      | ID로 수정                     |
| `updateAll(predicate, ...)`             | suspend      | `Int`                      | 조건에 맞는 레코드 일괄 수정  |
| `batchInsert(entities, ...)`            | suspend      | `List<E>`                  | 배치 삽입                     |
| `batchUpsert(entities, ...)`            | suspend      | `List<E>`                  | 배치 Upsert                   |

## SoftDeletedR2dbcRepository 추가 메서드

| 메서드                                      | suspend 여부 | 반환 타입        | 설명                              |
|---------------------------------------------|--------------|------------------|-----------------------------------|
| `softDeleteById(id)`                        | suspend      | `Unit`           | ID로 논리 삭제 (`isDeleted=true`) |
| `restoreById(id)`                           | suspend      | `Unit`           | ID로 논리 삭제 복원               |
| `countActive(predicate)`                    | suspend      | `Long`           | 활성 레코드 수                    |
| `countDeleted(predicate)`                   | suspend      | `Long`           | 삭제된 레코드 수                  |
| `findActive(limit, offset, ...)`            | —            | `Flow<E>`        | 활성 레코드만 조회                |
| `findDeleted(limit, offset, ...)`           | —            | `Flow<E>`        | 삭제된 레코드만 조회              |
| `softDeleteAll(predicate)`                  | suspend      | `Int`            | 조건에 맞는 레코드 일괄 논리 삭제 |
| `restoreAll(predicate)`                     | suspend      | `Int`            | 조건에 맞는 레코드 일괄 복원      |
| `findActivePage(pageNumber, pageSize, ...)` | suspend      | `ExposedPage<E>` | 활성 레코드 페이징 조회           |

## AuditableR2dbcRepository 추가 메서드

### 감사 필드를 포함한 낙관적 갱신

non-null version 컬럼으로 감사 대상 행을 보호할 때 suspend
`auditedUpdateByIdOptimistic` overload를 사용합니다. ID/version compare-and-set,
업무 컬럼, `nextVersion`, `updatedBy`, DB `CURRENT_TIMESTAMP`를 하나의
`UPDATE` 문으로 실행합니다.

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

record overload는 `VersionedRecord.version`을 `expectedVersion`으로 사용하며,
version column과 다음 값은 호출자가 제공합니다. 오래된 record는
`OptimisticLockConflictException`, 없는 ID는 `OptimisticLockMissingRowException`을
발생시키고 compare-and-set 실패 시 업무 필드와 감사 필드는 그대로 유지됩니다.
helper는 transaction을 생성하거나 commit, rollback, retry하지 않으며 cancellation도
가로채지 않습니다. 호출자가 `suspendTransaction {}` 경계와 최신 record 재조회·retry를
소유합니다. callback에서는 version·감사 컬럼을 직접 대입하지 않습니다.

| 메서드                                        | suspend 여부 | 반환 타입 | 설명                                     |
|-----------------------------------------------|--------------|-----------|------------------------------------------|
| `auditedUpdateById(id, updatedBy, ...)`       | suspend      | `Int`     | ID로 수정하고 감사 컬럼 설정             |
| `auditedUpdateAll(updatedBy, predicate, ...)` | suspend      | `Int`     | 조건에 맞게 일괄 수정하고 감사 컬럼 설정 |
| `auditedUpdateByIdOptimistic(id, ...)`        | suspend      | `Int`     | version과 감사 컬럼을 함께 조건부 수정   |
| `auditedUpdateByIdOptimistic(record, ...)`   | suspend      | `Int`     | record version을 사용하는 overload      |

## 편의 타입 별칭

| 인터페이스                             | 기본키 타입        |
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

### 2.0 UUID Repository 이름 변경

`kotlin.uuid.Uuid`와 `java.util.UUID` repository 특수화가 파일시스템에 안전한 JVM class 이름을 사용하도록 변경되었습니다. 소스의 import와 구현 상위 타입을 다음과 같이 바꾸세요.

| 1.x 소스 이름                    | 2.0 canonical 이름                     | 바이너리 호환성 |
|----------------------------------|----------------------------------------|-----------------|
| `UuidR2dbcRepository`            | `KotlinUuidR2dbcRepository`            | 재컴파일 필요   |
| `UUIDR2dbcRepository`            | `JavaUuidR2dbcRepository`              | 재컴파일 필요   |
| `UuidSoftDeletedR2dbcRepository` | `KotlinUuidSoftDeletedR2dbcRepository` | 재컴파일 필요   |
| `UUIDSoftDeletedR2dbcRepository` | `JavaUuidSoftDeletedR2dbcRepository`   | 재컴파일 필요   |

2.0에서는 1.x 이름을 deprecated source-only typealias로 유지합니다. 기존 JVM class는 생성하지 않으므로, 이미 컴파일된 consumer는 canonical 이름으로 다시 빌드해야 합니다.

## 가상 스레드 트랜잭션

Java 21 Virtual Thread 기반으로 R2DBC 트랜잭션을 실행합니다.

```kotlin
import io.bluetape4k.exposed.r2dbc.virtualThreadTransaction

// 기본 VirtualThreadExecutor 사용
val count = virtualThreadTransaction(db = database) {
    UserTable.selectAll().count()
}

// 커스텀 Executor 사용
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

커스텀 Executor는 호출자가 소유합니다. 트랜잭션 헬퍼는 활성 상태만 검증하고, 실행 후 자동으로 종료하지 않습니다.

## R2DBC Readable 컬럼 값 조회

`io.r2dbc.spi.Readable`에 대해 타입 안전 컬럼 값 조회 확장 함수를 제공합니다.

```kotlin
import io.bluetape4k.exposed.r2dbc.getString
import io.bluetape4k.exposed.r2dbc.getLong
import io.bluetape4k.exposed.r2dbc.getLocalDate

// 인덱스 기반 조회
val name: String = readable.getString(0)
val id: Long = readable.getLong(1)

// 컬럼명 기반 조회 (null 가능)
val nickname: String? = readable.getStringOrNull("nickname")
val birthday: LocalDate? = readable.getLocalDateOrNull("birthday")

// ExposedBlob 조회 (suspend 함수)
val blob: ExposedBlob = readable.getExposedBlob("data")
val blobOrNull: ExposedBlob? = readable.getExposedBlobOrNull("data")
```

지원 타입: `String`, `Boolean`, `Char`, `Byte`, `Short`, `Int`, `Long`, `Float`, `Double`,
`BigDecimal`, `ByteArray`, `Date`, `Timestamp`, `Instant`, `LocalDate`, `LocalTime`,
`LocalDateTime`, `OffsetDateTime`, `UUID`, `ExposedBlob`

## SELECT * 지원

명시적 컬럼 목록 대신 `SELECT *`을 생성하는 `ImplicitQuery`를 제공합니다.

```kotlin
import io.bluetape4k.exposed.r2dbc.selectImplicitAll

// SELECT * FROM actors WHERE ...
val rows = ActorTable.selectImplicitAll()
    .where { ActorTable.lastName eq "Depp" }
    .toList()
```

## 주요 파일/클래스 목록

| 파일                                           | 설명                                       |
|------------------------------------------------|--------------------------------------------|
| `repository/R2dbcRepository.kt`                | R2DBC Repository 기본 인터페이스           |
| `repository/SoftDeletedR2dbcRepository.kt`     | Soft Delete R2DBC Repository               |
| `TableExtensions.kt`                           | 테이블 메타데이터 비동기 확장 함수         |
| `QueryExtensions.kt`                           | Flow/Query 확장 함수 (`forEach`, `any` 등) |
| `ReadableExtensions.kt`                        | R2DBC Readable 타입 안전 컬럼 값 조회 확장 |
| `ImplicitSelectAll.kt`                         | `SELECT *` Query 구현 (`ImplicitQuery`)    |
| `virtualThreadTransaction.kt`                  | Java 21 Virtual Thread 기반 트랜잭션 실행  |
| `statements/BatchInsertOnConflictDoNothing.kt` | ON CONFLICT DO NOTHING 배치 삽입           |

## 테스트

### 애플리케이션 소유 멱등성 경계

PostgreSQL 통합 fixture인
[`ApplicationOwnedIdempotencyRecordR2dbcTest`](src/test/kotlin/io/bluetape4k/exposed/r2dbc/idempotency/ApplicationOwnedIdempotencyRecordR2dbcTest.kt)는 테스트 전용 멱등성 레코드를 증명하며, 이 모듈은 공개 idempotency repository API를 제공하지 않습니다.

- 데이터베이스는 `(scope, idempotency_key)` 레코드의 단일성과 owner token 기반 종료 처리 및 stale owner 교체를 위한 compare-and-set 갱신을 보장합니다.
- 애플리케이션은 scope 선택, request fingerprint 계산, stale timeout, 재시도 동작, result reference 보존 정책을 소유합니다.
- 원본 payload나 PII 대신 hash와 불투명한 result reference만 저장하고, metric/log label은 state와 policy 같은 제한된 값만 사용합니다.
- 이 경계는 중단된 owner를 진단하고 해소하지만 exactly-once delivery를 보장한다고 주장하지 않으며 outbox를 대체하지 않습니다.

```bash
./gradlew :bluetape4k-exposed-r2dbc:test
```

## 참고

- [JetBrains Exposed R2DBC](https://github.com/JetBrains/Exposed)
- [R2DBC Specification](https://r2dbc.io/)
- [Kotlin Coroutines](https://kotlinlang.org/docs/coroutines-overview.html)
