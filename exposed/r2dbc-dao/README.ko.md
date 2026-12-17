# Module exposed-r2dbc-dao

[English](./README.md) | 한국어

`bluetape4k-exposed-r2dbc-dao`는 JetBrains Exposed 1.6.1의 실험 R2DBC DAO를 연동하는 모듈이다. 기존 JDBC DAO 모듈과 의존 경로를 분리하고, 호출자가 소유한 데이터베이스를 사용하는 transaction helper를 제공한다. 이 모듈은 `2.2.0` 개발 버전 계열 대상이며 안정판 `2.1.0`에는 포함되지 않는다.

## 의존성 추가

중앙 Bluetape4k dependencies BOM에서 Bluetape4k 버전을 선택한다.

```kotlin
dependencies {
    implementation(platform("io.github.bluetape4k:bluetape4k-dependencies:<version>"))
    implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-r2dbc-dao")
    runtimeOnly("org.postgresql:r2dbc-postgresql") // 애플리케이션에 맞는 R2DBC 드라이버를 선택
}
```

배포 모듈은 API 의존성으로 `org.jetbrains.exposed:exposed-dao-r2dbc:1.6.1`, Exposed core와 Exposed R2DBC를 노출한다. R2DBC 드라이버, `ConnectionFactory` 또는 pool, `R2dbcDatabase`와 자원 종료는 애플리케이션이 맡는다.

## 실험 DAO API 사용

JetBrains의 API를 사용하려면 `ExperimentalR2dbcDaoApi` 옵트인을 선언한다. DAO 작업과 관계 `Flow` 수집은 같은 `withTransaction` 블록 안에서 끝낸다.

```kotlin
@file:OptIn(org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class)

import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntity
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntityClass
import io.github.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcDaoSupport
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils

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

`newSuspend`는 자동 생성된 ID를 확인할 수 있는 시점에 반환한다. 관계 목록은 `Flow`이므로 트랜잭션이 끝나기 전에 수집한다.

## ID 전략 wrapper 사용

이 모듈은 `bluetape4k-exposed-core`가 소유한 ID Table에 대응하는 R2DBC DAO
`Entity`와 `EntityClass` wrapper를 제공한다. 각 wrapper는 generic 조합만 고정하는
thin wrapper이며 ID 생성, cache, flush, 관계 로딩과 transaction 생명 주기는 JetBrains
Exposed 1.6.1이 계속 소유한다.

| Table | R2DBC DAO 타입 | ID 값 |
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

애플리케이션이 Kotlin `Uuid`를 사용하면 `KotlinUuidTable`과
`KotlinUuidEntity`를 조합한다. Java UUID wrapper로 바꾸지 않는다.
`newSuspend`가 반환된 뒤 생성된 Kotlin `Uuid` 값과 R2DBC DAO Entity를 사용할 수 있다.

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

애플리케이션 계약이 `java.util.UUID`이면 `TimebasedUUIDTable`과
`JavaUuidEntity`를 조합한다. JVM owner는 `KotlinUuidEntity`와 의도적으로 분리되어
서로 다른 UUID 표현을 사용하는 consumer 모듈이 ABI 이름 충돌 없이 공존할 수 있다.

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

이 wrapper들도 upstream DAO와 같은 `ExperimentalR2dbcDaoApi` opt-in이 필요하다.
`newSuspend`, `findById`, 관계 `Flow` 수집은 호출자가 소유한 transaction 안에서
끝낸다. wrapper는 JDBC DAO 의존성을 추가하지 않으며 애플리케이션이 소유한 database를
열거나 닫지 않는다.

## Entity repository 계약 사용

`ExposedR2dbcRepository<E, ID>`는 DAO Entity consumer를 위한 얇은 `EntityClass` adapter다.
직접 transaction을 열지 않으며 `ResultRow`를 DTO로 매핑하는 Spring Boot R2DBC의
`ExposedR2dbcRepository<R, ID>`와 다른 계약이다.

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

repository 메서드는 다음 생명 주기 계약을 따른다.

| API | 계약 |
| --- | --- |
| `newSuspend`, `findById`, `count`, `exists`, `delete*` | 호출자가 연 활성 transaction 안에서 실행한다. |
| `findAll`, `findAll(op)` | cursor-backed `Flow`를 반환하므로 transaction이 끝나기 전에 수집한다. |
| `findAllAsList`, `findAllAsList(op)` | transaction 안에서 cursor를 수집해 materialized `List`를 반환한다. |
| `attach(entity, force)` | 다른 transaction의 Entity를 연결하며 `force = true`는 충돌한 dirty cache 항목을 버린다. |
| `save(entity)` | 동일한 change-tracked Entity를 반환하며 별도 transaction이나 SQL 저장을 실행하지 않는다. |

호출자가 바깥 transaction을 commit한다. 수집한 Entity `List`는 수집 뒤에도 확인할 수 있지만,
관계 `Flow`는 transaction 경계를 넘어 전달하지 않는다.

## caller-owned transaction helper 사용

`ExposedR2dbcDaoSupport`는 애플리케이션이 소유한 `R2dbcDatabase`를 저장하고, `ConnectionFactory`, pool 또는 데이터베이스 등록을 생성하거나 닫지 않은 채 Exposed에 트랜잭션 실행을 위임한다.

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

database와 pool 종료는 호출자가 맡는다. Exposed가 중첩 transaction, retry, rollback, connection 반환과 취소 시 정리를 수행한다. 같은 helper 또는 `R2dbcDatabase`를 후속 transaction에 재사용하고 statement 블록에서 닫지 않는다.

## 다른 트랜잭션에서 Entity 연결

`attach()`는 한 트랜잭션에서 읽은 엔티티를 다른 트랜잭션의 엔티티 캐시에 연결한다.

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

행이 이미 삭제됐거나 현재 캐시에 저장되지 않은 변경이 남은 엔티티가 있으면 `attach()`가 실패한다. `force = true`는 현재 엔티티를 교체하므로 그 변경 내용을 버려도 될 때만 사용한다.

## DTO와 DAO Entity 구현을 분리한다

JDBC DAO와 R2DBC DAO 의존성은 별도 소비 모듈과 소스 세트에 둔다. JetBrains의 두 artifact는 이름이 같은 DAO 타입을 제공한다. Bluetape4k `bluetape4k-exposed-r2dbc` 경로는 DTO/`ResultRow` repository 경로이며 JDBC DAO를 끌어오지 않는다. 이 모듈은 Exposed DAO Entity를 명시적으로 선택하는 경로다. 하나의 consumer classpath에서 두 DAO 경로를 함께 사용하는 구성은 지원하지 않는다. 더 폭넓은 호환성 설계는 [#954](https://github.com/bluetape4k/bluetape4k-exposed/issues/954)에서 추적한다.

이 모듈의 production Entity 계약은 `io.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcRepository`다.
`spring-boot/r2dbc`의 Spring Boot 계약은 DTO/`ResultRow` repository로 계속 분리한다.
두 계약을 의도적으로 선택하고, 이 모듈을 추가해도 기존 Spring Boot repository ABI가 바뀌지
않도록 한다. 상위 delivery 범위와 완료 기준은 [#956](https://github.com/bluetape4k/bluetape4k-exposed/issues/956)에서 추적한다.

## 실험 API와 생명 주기 제약

JetBrains는 R2DBC DAO API를 실험 기능으로 표시한다. patch 버전에서도 호환되지 않는 변경이 생길 수 있으므로 Exposed를 업그레이드할 때 소비 코드를 다시 컴파일하고 테스트한다. `ExposedR2dbcDaoSupport`는 production wrapper API로서 `transactionIsolation`(`null`이면 Exposed 기본값)과 `readOnly`(명시하면 해당 값을 사용하고, 생략하면 `database.transactionManager.defaultReadOnly`를 상속)를 받아 suspend statement와 함께 Exposed에 위임한다. connection factory 또는 pool, `R2dbcDatabase`, 드라이버 설정과 자원 종료는 애플리케이션 책임이다. 취소와 rollback 동작은 선택한 드라이버 및 데이터베이스 조합으로 검증한다.

## 고급 Entity API

repository는 Exposed 1.6.1이 제공하는 고급 Entity 표면 중 transaction 경계를
보존하는 최소 API도 제공한다. 이 메서드들은 transaction을 열거나 commit하지
않는다.

| API | 계약 |
| --- | --- |
| `findByIds(ids)` / `forIds(ids)` | transaction에 묶인 `Flow`를 반환한다. 빈 입력은 안전하게 수집할 수 있는 empty `Flow`로 처리하고, 누락·중복 ID는 Exposed `forIds` semantics를 따른다. |
| `findByIdAndUpdate(id) { ... }` | 한 row를 update lock으로 읽고 non-suspend callback을 실행하거나 `null`을 반환한다. |
| `findSingleByAndUpdate(op) { ... }` | 정확히 하나가 일치할 때만 callback을 실행하며, 0건·다건이면 `null`을 반환한다. |
| `reload(entity, flush)` | 현재 cache에서 Entity를 제거하고 다시 읽는다. `flush = true`이면 pending 변경을 먼저 기록한다. |

반환된 `Flow`는 바깥 transaction이 끝나기 전에 수집해야 한다. callback은
의도적으로 suspend가 아니며 commit, rollback, cancellation, connection pool
생명 주기는 호출자가 계속 소유한다.

```kotlin
suspend fun renameUser(database: R2dbcDatabase, id: Long): String? =
    ExposedR2dbcDaoSupport(database).withTransaction {
        UserRepository.findByIdAndUpdate(id) { name = "Ada Lovelace" }
            ?.let { UserRepository.reload(it, flush = true) }
            ?.name
    }
```
