# Module exposed-jdbc

[English](./README.md) | 한국어

JetBrains Exposed JDBC 계층을 위한 Repository 패턴, 트랜잭션 확장, 쿼리 유틸리티를 제공하는 모듈입니다.
`exposed-core`와 `exposed-dao`를 기반으로 JDBC에 특화된 기능을 제공합니다.

## Multi-row VALUES 선택

기존 `batchInsert` 호출은 기존 경로를 유지한다. Exposed 1.5.0의 multi-row SQL은 필수 `useMultiRowValues` 인자를 가진 추가 overload로 선택한다.

```kotlin
// 호출자가 연 transaction {} 내부:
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

`exposed-jdbc`는 다음을 제공합니다:

- **Repository 패턴**: `JdbcRepository<ID, T, E>`, `SoftDeletedJdbcRepository<ID, T, E>` 인터페이스
- **Coroutines 지원**: `SuspendedQuery` — suspend 함수로 JDBC 쿼리 실행
- **Virtual Thread 트랜잭션**: JDK 21+ Virtual Thread 기반 트랜잭션 실행
- **CTE SELECT 쿼리**: PostgreSQL/MySQL `WITH`, `WITH RECURSIVE`를 위한 `withCte()` / `withCtes()`
- **테이블/스키마 확장**: `ImplicitSelectAll`, `TableExtensions`, `SchemaUtilsExtensions`
- **낙관적 동시성 제어**: 호출자가 retry와 rollback을 소유하는 조건부 `updateByIdOptimistic`

## 낙관적 동시성 제어

nullable이 아닌 version column으로 lost update를 막아야 할 때
`updateByIdOptimistic`을 사용합니다. helper는 ID와 `expectedVersion`을
조건으로 하는 하나의 `UPDATE`를 실행하고, 같은 statement에서
`nextVersion`을 기록합니다.

```kotlin
object VersionedUserTable: LongIdTable("versioned_users") {
    val name = varchar("name", 100)
    val version = integer("version").default(0)
}

transaction {
    userRepository.updateByIdOptimistic(
        id = userId,
        versionColumn = VersionedUserTable.version,
        expectedVersion = loadedUser.version,
        nextVersion = loadedUser.version + 1,
    ) {
        it[VersionedUserTable.name] = "Alice"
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

transaction {
    userRepository.updateByIdOptimistic(
        record = loadedUser,
        versionColumn = VersionedUserTable.version,
        nextVersion = loadedUser.version + 1,
    ) {
        it[VersionedUserTable.name] = "Alice"
    }
}
```

이 overload는 top-level extension이며 레코드를 변경하거나 `nextVersion`을
추론하지 않습니다. 주변 transaction, rollback과 레코드를 다시 읽은 뒤의
명시적 retry는 호출자가 소유합니다. 이미 `expectedVersion`을 직접 가진
호출자는 기존 ID 기반 overload를 계속 사용할 수 있습니다.

| 결과 | 계약 |
|---|---|
| 성공 | 영향을 받은 행 수(일반적으로 `1`)를 반환하고 `nextVersion`을 저장합니다. |
| `OptimisticLockConflictException` | ID는 있지만 version이 `expectedVersion`과 다릅니다. MySQL은 `SELECT FOR UPDATE`로 transaction에 고정된 조회 결과가 아닌 현재 version을 읽고, 호출자가 transaction을 끝낼 때까지 행 lock을 유지합니다. 다른 dialect는 호출 transaction의 isolation level을 따릅니다. |
| `OptimisticLockMissingRowException` | 현재 transaction에 해당 ID가 없습니다. |
| 잘못된 입력 | `nextVersion <= expectedVersion`이면 SQL 전에 `IllegalArgumentException`이 발생합니다. |

helper는 transaction을 생성하거나 commit, rollback, retry를 자동으로
수행하지 않습니다. 최신 version을 읽은 뒤 rollback과 명시적 재시도는
호출자가 소유합니다. soft-delete predicate도 자동으로 추가하지 않으므로
활성/삭제 행의 가시성은 repository에서 명시적으로 결정해야 합니다.

## 의존성 추가

```kotlin
dependencies {
    implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-jdbc:${version}")

    // Coroutines 지원 시 (SuspendedQuery)
    implementation("io.github.bluetape4k:bluetape4k-coroutines:${version}")
}
```

## 다이어그램

### JDBC 아키텍처 개요

Repository 계약, 트랜잭션 헬퍼, 런타임 쿼리 유틸리티, Exposed JDBC 실행 경계를 한눈에 분리해 보여줍니다.

![JDBC Architecture Overview diagram](../../docs/images/readme-diagrams/exposed-jdbc-diagram-01.png)

### Repository 계약 지도

Repository를 구현할 때 보는 지도입니다. 테이블 접근, ID 추출, 결과 매핑, 페이징, 논리 삭제 동작이 어떤 계약에서 제공되는지 정리합니다.

![Repository Contract Map diagram](../../docs/images/readme-diagrams/exposed-jdbc-diagram-02.png)

## 시퀀스 다이어그램

### VirtualThread 트랜잭션 헬퍼

![VirtualThread transaction helper diagram](../../docs/images/readme-diagrams/exposed-jdbc-sequence-01.png)

### findById — 단건 조회

![findById — diagram](../../docs/images/readme-diagrams/exposed-jdbc-sequence-02.png)

### save + findPage — 저장 후 페이징 조회

![save + findPage — diagram](../../docs/images/readme-diagrams/exposed-jdbc-sequence-03.png)

### softDeleteById / restoreById — 논리 삭제 및 복원

![softDeleteById / restoreById — diagram](../../docs/images/readme-diagrams/exposed-jdbc-sequence-04.png)

## 기본 사용법

### 1. JdbcRepository 구현

```kotlin
import io.bluetape4k.exposed.jdbc.repository.LongJdbcRepository
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

data class UserRecord(
    val id: Long = 0L,
    val name: String,
    val email: String,
)

object UserTable: LongIdTable("users") {
    val name = varchar("name", 100)
    val email = varchar("email", 200)
}

class UserRepository: LongJdbcRepository<UserTable, UserRecord> {

    override val table = UserTable

    override fun ResultRow.toEntity() = UserRecord(
        id = this[UserTable.id].value,
        name = this[UserTable.name],
        email = this[UserTable.email],
    )

    fun save(user: UserRecord): UserRecord {
        val id = UserTable.insert {
            it[name] = user.name
            it[email] = user.email
        } get UserTable.id
        return user.copy(id = id.value)
    }
}

// 사용
transaction {
    val repo = UserRepository()
    val user = repo.save(UserRecord(name = "홍길동", email = "hong@example.com"))

    val found = repo.findById(user.id)
    val page = repo.findPage(pageNumber = 0, pageSize = 20)
    println("총 레코드: ${page.totalCount}, 총 페이지: ${page.totalPages}")
}
```

### 2. SoftDeletedJdbcRepository 구현

```kotlin
import io.bluetape4k.exposed.core.dao.id.SoftDeletedIdTable
import io.bluetape4k.exposed.jdbc.repository.LongSoftDeletedJdbcRepository

object PostTable: SoftDeletedIdTable<Long>("posts") {
    override val id = long("id").autoIncrement().entityId()
    val title = varchar("title", 255)
    val content = text("content")
    override val primaryKey = PrimaryKey(id)
}

data class PostRecord(
    val id: Long = 0L,
    val title: String,
    val content: String,
    val isDeleted: Boolean = false,
)

class PostRepository: LongSoftDeletedJdbcRepository<PostTable, PostRecord> {
    override val table = PostTable

    override fun ResultRow.toEntity() = PostRecord(
        id = this[PostTable.id].value,
        title = this[PostTable.title],
        content = this[PostTable.content],
        isDeleted = this[PostTable.isDeleted],
    )
}

transaction {
    val repo = PostRepository()

    // 논리 삭제
    repo.softDeleteById(postId)

    // 활성 레코드만 조회
    val activePosts = repo.findActive()

    // 삭제된 레코드만 조회
    val deletedPosts = repo.findDeleted()

    // 복원
    repo.restoreById(postId)
}
```

### 3. Coroutines 기반 배치 조회 (SuspendedQuery)

```kotlin
import io.bluetape4k.exposed.core.fetchBatchedResultFlow
import kotlinx.coroutines.flow.flatMapConcat
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList

// 10개씩 배치로 읽어오는 Flow 기반 쿼리
val allIds = UserTable
    .select(UserTable.id)
    .fetchBatchedResultFlow(batchSize = 10)
    .flatMapConcat { rows -> rows.asFlow() }
    .toList()
```

### 4. Virtual Thread 트랜잭션

```kotlin
import io.bluetape4k.exposed.jdbc.newVirtualThreadJdbcTransaction
import io.bluetape4k.exposed.jdbc.virtualThreadJdbcTransactionAsync

// JDK 21+ Virtual Thread에서 동기 트랜잭션 실행
val count = newVirtualThreadJdbcTransaction {
    UserTable.selectAll().count()
}

// 여러 트랜잭션을 비동기 병렬 실행 후 대기
val futures = List(10) { index ->
    virtualThreadJdbcTransactionAsync {
        UserTable.insert { it[name] = "user-$index" }
        index
    }
}
val results = futures.awaitAll()
```

`executor = null`은 공유 `VirtualThreadExecutor`를 재사용합니다. 커스텀 Executor는 호출자가 소유하며 직접 종료해야 합니다.

### 5. ExposedPage — 페이징 결과

```kotlin
// JdbcRepository.findPage() 사용
transaction {
    val repo = UserRepository()
    val page = repo.findPage(
        pageNumber = 0,
        pageSize = 20,
        sortOrder = SortOrder.ASC
    ) { UserTable.name like "홍%" }

    println("전체 수: ${page.totalCount}")
    println("현재 페이지: ${page.pageNumber}")
    println("전체 페이지: ${page.totalPages}")
    println("마지막 페이지: ${page.isLast}")
    page.content.forEach { println(it) }
}
```

### 6. 타입이 있는 커서 페이징

전체 개수와 offset보다 기본 키 위치를 기준으로 안정적으로 다음 구간을 읽고 싶다면
`findCursorPage`를 사용합니다. 저장소는 계속 호출자가 소유한 JDBC `transaction {}` 안에서 실행됩니다.

```kotlin
import io.bluetape4k.exposed.jdbc.repository.findCursorPage
import org.jetbrains.exposed.v1.core.SortOrder

transaction {
    val first = repo.findCursorPage(
        pageSize = 20,
        predicate = { UserTable.name like "Hong%" },
    )
    val next = repo.findCursorPage(
        pageSize = 20,
        cursor = first.nextCursor,
        sortOrder = SortOrder.ASC,
        predicate = { UserTable.name like "Hong%" },
    )
}
```

이 확장은 `IdTable.id`의 원시 값을 커서로 사용하고 오름차순/내림차순에 따라 엄격한 `>`/`<` 경계를 적용합니다. 여섯 가지 `SortOrder` 변형을 모두 허용하지만 기본 키가 null이 아니므로 null 배치 변형은 방향만 유지합니다. 한 번의 호출은 `LIMIT pageSize + 1`을 사용하는 제한된 SELECT 하나만 실행하며 count나 offset 쿼리를 실행하지 않습니다. `pageSize` 범위는 1부터 10,000까지입니다.
`hasNext`와 `nextCursor`의 불변식은 `ExposedCursorPage` 문서와 같습니다.

커서 토큰의 인코딩, 서명, 만료, tenant/권한 범위, 같은 정렬과 predicate의 재사용은 호출자 책임입니다. 호출 사이에 하나의 기준 데이터는 보장하지 않습니다. 기본 predicate는 `Op.TRUE`이므로 논리 삭제 저장소는 활성 행 조건을 명시해야 합니다. `findPage`와 Spring Batch keyset reader는 별도 계약으로 유지됩니다.

### 7. 배치 삽입 / Upsert

```kotlin
transaction {
    val repo = UserRepository()

    // 배치 삽입
    val inserted = repo.batchInsert(userList) { user ->
        this[UserTable.name] = user.name
        this[UserTable.email] = user.email
    }

    // 배치 Upsert
    val upserted = repo.batchUpsert(userList) { user ->
        this[UserTable.name] = user.name
        this[UserTable.email] = user.email
    }
}
```

### 8. Common Table Expression

```kotlin
import io.bluetape4k.exposed.core.CteTable
import io.bluetape4k.exposed.jdbc.withCte
import org.jetbrains.exposed.v1.jdbc.select

transaction {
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

`withCte()`는 CTE 본문과 최종 SELECT를 같은 Exposed `QueryBuilder`로 렌더링하므로 CTE predicate의 prepared parameter 바인딩 순서가 유지됩니다.

## JdbcRepository 주요 메서드

| 메서드                                  | 설명                          |
|-----------------------------------------|-------------------------------|
| `count()`                               | 전체 레코드 수                |
| `countBy(predicate)`                    | 조건에 맞는 레코드 수         |
| `existsById(id)`                        | ID로 존재 여부 확인           |
| `existsBy(predicate)`                   | 조건으로 존재 여부 확인       |
| `findById(id)`                          | ID로 단건 조회 (없으면 예외)  |
| `findByIdOrNull(id)`                    | ID로 단건 조회 (없으면 null)  |
| `findAll(limit, offset, ...)`           | 전체 조회 (페이징/정렬 지원)  |
| `findWithFilters(...)`                  | 다중 조건 AND 조합 조회       |
| `findBy(...)`                           | `findWithFilters`의 alias     |
| `findFirstOrNull(...)`                  | 조건에 맞는 첫 번째 엔티티    |
| `findLastOrNull(...)`                   | 조건에 맞는 마지막 엔티티     |
| `findByField(field, value)`             | 특정 컬럼 값으로 조회         |
| `findAllByIds(ids)`                     | 여러 ID로 일괄 조회           |
| `findPage(pageNumber, pageSize, ...)`   | 페이징 조회                   |
| `findCursorPage(pageSize, cursor, ...)` | 타입이 있는 기본 키 커서 조회 |
| `deleteById(id)`                        | ID로 삭제                     |
| `deleteByIdIgnore(id)`                  | ID로 삭제 (예외 무시)         |
| `deleteAll(op)`                         | 조건에 맞는 레코드 삭제       |
| `deleteAllByIds(ids)`                   | 여러 ID로 일괄 삭제           |
| `updateById(id, ...)`                   | ID로 수정                     |
| `updateAll(predicate, ...)`             | 조건에 맞는 레코드 일괄 수정  |
| `batchInsert(entities, ...)`            | 배치 삽입                     |
| `batchUpsert(entities, ...)`            | 배치 Upsert                   |

## SoftDeletedJdbcRepository 추가 메서드

| 메서드                                      | 설명                              |
|---------------------------------------------|-----------------------------------|
| `softDeleteById(id)`                        | ID로 논리 삭제 (`isDeleted=true`) |
| `restoreById(id)`                           | ID로 논리 삭제 복원               |
| `countActive(predicate)`                    | 활성 레코드 수                    |
| `countDeleted(predicate)`                   | 삭제된 레코드 수                  |
| `findActive(limit, offset, ...)`            | 활성 레코드만 조회                |
| `findDeleted(limit, offset, ...)`           | 삭제된 레코드만 조회              |
| `softDeleteAll(predicate)`                  | 조건에 맞는 레코드 일괄 논리 삭제 |
| `restoreAll(predicate)`                     | 조건에 맞는 레코드 일괄 복원      |
| `findActivePage(pageNumber, pageSize, ...)` | 활성 레코드 페이징 조회           |

## AuditableJdbcRepository (감사 추적 Repository)

`AuditableJdbcRepository`는 UPDATE 시 `updatedAt`과 `updatedBy`를 자동으로 설정하는 감사 기능을 제공합니다.

### 테이블 정의 (exposed-core)

```kotlin
import io.bluetape4k.exposed.core.auditable.AuditableLongIdTable

object ArticleTable : AuditableLongIdTable("articles") {
    val title = varchar("title", 255)
    val content = text("content")
    // createdBy, createdAt, updatedBy, updatedAt 자동 추가
}
```

### Repository 구현

```kotlin
import io.bluetape4k.exposed.jdbc.repository.LongAuditableJdbcRepository
import org.jetbrains.exposed.v1.core.ResultRow

data class ArticleRecord(
    val id: Long = 0L,
    val title: String,
    val content: String,
)

class ArticleRepository : LongAuditableJdbcRepository<ArticleRecord, ArticleTable> {
    override val table = ArticleTable

    override fun extractId(entity: ArticleRecord) = entity.id

    override fun ResultRow.toEntity() = ArticleRecord(
        id = this[ArticleTable.id].value,
        title = this[ArticleTable.title],
        content = this[ArticleTable.content],
    )
}
```

### auditedUpdateById — ID로 수정

UPDATE 시 `updatedAt`을 DB `CURRENT_TIMESTAMP`(UTC)로, `updatedBy`를 `UserContext.getCurrentUser()`로 자동 설정합니다.

```kotlin
import io.bluetape4k.exposed.core.auditable.UserContext
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

transaction {
    UserContext.withUser("editor@example.com") {
        val repo = ArticleRepository()

        // updatedBy="editor@example.com", updatedAt=DB현재시각 자동 설정
        val rows = repo.auditedUpdateById(1L) {
            it[ArticleTable.title] = "Updated Title"
        }
        println("수정된 행: $rows")
    }
}
```

### auditedUpdateAll — 조건으로 대량 수정

조건에 맞는 모든 레코드를 UPDATE하고 감사 필드를 자동 설정합니다.

```kotlin
transaction {
    UserContext.withUser("batch-job") {
        val repo = ArticleRepository()

        // title이 "Draft"인 모든 레코드 수정
        // updatedBy="batch-job", updatedAt=DB현재시각 자동 설정
        val rows = repo.auditedUpdateAll(predicate = { ArticleTable.title eq "Draft" }) {
            it[ArticleTable.title] = "Published"
        }
        println("수정된 행: $rows")
    }
}
```

### auditedUpdateByIdOptimistic — 감사 필드를 포함한 낙관적 갱신

감사 컬럼과 non-null version 컬럼을 함께 사용하는 테이블은
`auditedUpdateByIdOptimistic`으로 업무 필드와 감사 필드를 같은 compare-and-set
조건으로 갱신합니다. ID, 기준 version, 업무 컬럼, `nextVersion`,
`updatedBy`, DB `CURRENT_TIMESTAMP`가 하나의 `UPDATE` 문으로 실행됩니다.

```kotlin
object VersionedArticleTable : AuditableLongIdTable("versioned_articles") {
    val title = varchar("title", 255)
    val version = integer("version").default(0)
}

data class VersionedArticleRecord(
    val id: Long = 0L,
    val title: String,
    override val version: Int,
    override val createdBy: String = UserContext.DEFAULT_USERNAME,
    override val createdAt: Instant? = null,
    override val updatedBy: String? = null,
    override val updatedAt: Instant? = null,
) : VersionedRecord<Int>, Auditable

transaction {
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

record overload는 `VersionedRecord.version`을 `expectedVersion`으로 사용하지만,
version column과 다음 값은 호출자가 명시합니다. 오래된 record는
`OptimisticLockConflictException`, 없는 ID는 `OptimisticLockMissingRowException`을
발생시키며 compare-and-set 실패 시 업무 필드와 감사 필드는 변경되지 않습니다.
helper는 transaction을 생성하거나 commit, rollback, retry하지 않으므로 호출자가
주변 `transaction {}` 경계와 최신 record 재조회·retry를 소유합니다. callback에서는
version·감사 컬럼을 직접 대입하지 않습니다.

### 전체 사용 예시

```kotlin
import io.bluetape4k.exposed.core.auditable.UserContext
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

transaction {
    val repo = ArticleRepository()

    // 1. INSERT
    UserContext.withUser("alice") {
        val newArticle = ArticleRecord(
            title = "Hello Auditable",
            content = "Tracking changes automatically",
        )
        // INSERT 시 createdBy="alice", createdAt=DB현재시각 자동 설정
        repo.save(newArticle)
    }

    // 2. SELECT
    val article = repo.findByIdOrNull(1L)
    println("생성자: ${article?.createdBy}")  // "alice"
    println("생성일: ${article?.createdAt}")   // DB 타임스탬프

    // 3. UPDATE
    UserContext.withUser("bob") {
        // updatedBy="bob", updatedAt=DB현재시각 자동 설정
        repo.auditedUpdateById(1L) {
            it[ArticleTable.title] = "Updated by Bob"
        }
    }

    // 4. 수정 내역 확인
    val updated = repo.findByIdOrNull(1L)
    println("수정자: ${updated?.updatedBy}")  // "bob"
    println("수정일: ${updated?.updatedAt}")   // DB 타임스탬프 (생성일과 다름)
}
```

### 중요 사항

- `auditedUpdateById()` 또는 `auditedUpdateAll()`을 반드시 사용하세요.
- 일반 `JdbcRepository.updateById()`를 사용하면 감사 필드가 자동 설정되지 않습니다.

### 편의 타입 별칭

| 인터페이스                    | 기본키 타입      |
|-------------------------------|------------------|
| `IntAuditableJdbcRepository`  | `Int`            |
| `LongAuditableJdbcRepository` | `Long`           |
| `UUIDAuditableJdbcRepository` | `java.util.UUID` |

## 편의 타입 별칭 (일반 Repository)

| 인터페이스                            | 기본키 타입        |
|---------------------------------------|--------------------|
| `IntJdbcRepository`                   | `Int`              |
| `LongJdbcRepository`                  | `Long`             |
| `KotlinUuidJdbcRepository`            | `kotlin.uuid.Uuid` |
| `JavaUuidJdbcRepository`              | `java.util.UUID`   |
| `StringJdbcRepository`                | `String`           |
| `IntSoftDeletedJdbcRepository`        | `Int`              |
| `LongSoftDeletedJdbcRepository`       | `Long`             |
| `KotlinUuidSoftDeletedJdbcRepository` | `kotlin.uuid.Uuid` |
| `JavaUuidSoftDeletedJdbcRepository`   | `java.util.UUID`   |
| `StringSoftDeletedJdbcRepository`     | `String`           |

### 2.0 UUID Repository 이름 변경

`kotlin.uuid.Uuid`와 `java.util.UUID` repository 특수화가 파일시스템에 안전한 JVM class 이름을 사용하도록 변경되었습니다. 소스의 import와 구현 상위 타입을 다음과 같이 바꾸세요.

| 1.x 소스 이름                   | 2.0 canonical 이름                    | 바이너리 호환성 |
|---------------------------------|---------------------------------------|-----------------|
| `UuidJdbcRepository`            | `KotlinUuidJdbcRepository`            | 재컴파일 필요   |
| `UUIDJdbcRepository`            | `JavaUuidJdbcRepository`              | 재컴파일 필요   |
| `UuidSoftDeletedJdbcRepository` | `KotlinUuidSoftDeletedJdbcRepository` | 재컴파일 필요   |
| `UUIDSoftDeletedJdbcRepository` | `JavaUuidSoftDeletedJdbcRepository`   | 재컴파일 필요   |

2.0에서는 1.x 이름을 deprecated source-only typealias로 유지합니다. 기존 JVM class는 생성하지 않으므로, 이미 컴파일된 consumer는 canonical 이름으로 다시 빌드해야 합니다.

## 주요 파일/클래스 목록

| 파일                                            | 설명                                    |
|-------------------------------------------------|-----------------------------------------|
| `jdbc/repository/JdbcRepository.kt`             | JDBC Repository 기본 인터페이스         |
| `jdbc/repository/SoftDeletedJdbcRepository.kt`  | Soft Delete 지원 Repository             |
| `repository/ExposedRepository.kt`               | (Deprecated) 구 Repository 인터페이스   |
| `core/SuspendedQuery.kt`                        | 커서 기반 배치 Flow 쿼리                |
| `jdbc/VirtualThreadJdbcTransaction.kt`          | Virtual Thread 기반 JDBC 트랜잭션       |
| `core/transactions/VirtualThreadTransaction.kt` | (Deprecated) 구 Virtual Thread 트랜잭션 |
| `core/ImplicitSelectAll.kt`                     | `SELECT *` 형태의 묵시적 전체 조회      |
| `core/TableExtensions.kt`                       | 테이블 메타데이터 확장 함수             |
| `core/SchemaUtilsExtensions.kt`                 | SchemaUtils 확장 함수                   |

## MySQL 8 JDBC conformance

`MySQLJdbcParallelKeyEnumerationTest`는 MySQL 8 Connector/J, HikariCP, Testcontainers 조합에서 JDBC 병렬 키 열거 경계를 검증합니다. fixture는 테스트 전용이며 production API, pool 설정, 릴리스 매뉴얼을 변경하지 않습니다.

| 계약                                                            | 증거          |
|-----------------------------------------------------------------|---------------|
| Sparse ID와 서로 겹치지 않는 range 순서                         | MySQL 8: PASS |
| overlap/reverse 검증과 빈 range 무-lease 경로                   | MySQL 8: PASS |
| `maxConcurrency=2`에서 Hikari pool 1/2/4의 exact lease peak     | MySQL 8: PASS |
| `READ_COMMITTED`와 `REPEATABLE_READ` 두-SELECT fixture          | MySQL 8: PASS |
| statement rollback, SQLState `23000`, lease retry request count | MySQL 8: PASS |
| cleanup primary/suppressed failure와 caller executor 소유권     | MySQL 8: PASS |

driver 전용 테스트 실행 명령은 다음과 같습니다.

```bash
EXPOSED_TEST_DB=MYSQL_V8 TESTCONTAINERS_RYUK_DISABLED=true \
./gradlew :bluetape4k-exposed-jdbc:test \
  --tests 'io.bluetape4k.exposed.jdbc.MySQLJdbcParallelKeyEnumerationTest' \
  --rerun-tasks --no-build-cache --no-configuration-cache \
  --no-parallel --max-workers=1 --console=plain
```

H2 단위 테스트 baseline은 `JdbcParallelKeyEnumerationTest`로 유지합니다. 기존 `.github/workflows/nightly-tests.yml`의 MySQL nightly job이 Docker 환경을 제공하며, 이 conformance class는 모든 MySQL 배포나 모든 JDBC driver가 동등하다고 주장하지 않습니다. pool size 1은 의도적인 under-provisioned pressure case이며 운영 권고가 아닙니다. isolation callback은 내부 두-SELECT 테스트 seam만 사용하고 public overload의 shared 기준 데이터를 약속하지 않습니다. `SERIALIZABLE`, network fault, cancellation은 이 이슈 범위 밖이며 후속 이슈 #697, #690에서 다룹니다.

## 성능 벤치마크

`ExposedJdbcBenchmark` JMH 측정 결과 (PostgreSQL via Testcontainers, HikariCP pool). 전체 최적화 이력은 [2026-04-21-self-improve.md](./2026-04-21-self-improve.md) 참고.

**환경**: Java 21, Kotlin 2.3, PostgreSQL 16, HikariCP max=24, @Threads (14), @Warmup (3×3s) + @Measurement (5×5s)

| 벤치마크                                     | ops/s       |
|----------------------------------------------|-------------|
| `singleInsert`                               | ~14,400     |
| `singleFindById`                             | ~15,000     |
| `singleUpdate`                               | ~14,300     |
| `joinQuery` (INNER JOIN + WHERE + LIMIT 100) | ~1,510      |
| `batchInsert` (batchSize=100)                | ~217        |
| **합계**                                     | **~45,431** |

![Exposed JDBC benchmark throughput chart](../../docs/images/readme-charts/exposed-jdbc-benchmark-chart-01.png)

> 8 라운드 자동화 최적화: 초기 baseline 대비 **+78.9% 개선** (25,401 → 45,431 ops/s).
> 주요 개선 요인: HikariCP pool 튜닝 (+71%), `bench_orders` 복합 인덱스 추가 (+1.5%), JMH 측정 안정화 (+2.9%).

## 테스트

### 애플리케이션 소유 멱등성 경계

PostgreSQL 통합 fixture인
[`ApplicationOwnedIdempotencyRecordJdbcTest`](src/test/kotlin/io/bluetape4k/exposed/jdbc/idempotency/ApplicationOwnedIdempotencyRecordJdbcTest.kt)는 테스트 전용 멱등성 레코드를 증명하며, 이 모듈은 공개 idempotency repository API를 제공하지 않습니다.

- 데이터베이스는 `(scope, idempotency_key)` 레코드의 단일성과 owner token 기반 종료 처리 및 stale owner 교체를 위한 compare-and-set 갱신을 보장합니다.
- 애플리케이션은 scope 선택, request fingerprint 계산, stale timeout, 재시도 동작, result reference 보존 정책을 소유합니다.
- 원본 payload나 PII 대신 hash와 불투명한 result reference만 저장하고, metric/log label은 state와 policy 같은 제한된 값만 사용합니다.
- 이 경계는 중단된 owner를 진단하고 해소하지만 exactly-once delivery를 보장한다고 주장하지 않으며 outbox를 대체하지 않습니다.

```bash
./gradlew :exposed-jdbc:test
```

## 참고

- [JetBrains Exposed JDBC](https://github.com/JetBrains/Exposed/wiki/DSL)
- [exposed-core](../exposed-core)
- [exposed-dao](../exposed-dao)
