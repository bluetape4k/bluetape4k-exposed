# #1008 R2DBC DAO ID 전략 편의 계층 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 기존 `exposed/core` ID Table과 JetBrains Exposed 1.6.1 R2DBC DAO를 재사용해
Kotlin `Uuid`, Java `UUID`, UUIDv7 Base62, ULID, KSUID, KSUID-millis, Snowflake ID를
JDBC DAO와 대응하는 R2DBC `Entity`·`EntityClass` API로 제공한다.

**Architecture:** `exposed/r2dbc-dao`에 R2DBC 전용 `StringEntity`·`StringEntityClass`와
ID 전략별 thin wrapper를 추가한다. wrapper는 upstream `EntityClass`의 `newSuspend`,
조회, 관계 Flow, cache, flush, transaction semantics를 그대로 위임하고 ID 생성기와
transaction boundary를 재구현하지 않는다. `KotlinUuid*`와 `JavaUuid*`를 명시적으로
분리해 JVM ABI 이름 충돌을 막는다.

**Tech Stack:** Kotlin/JVM, Gradle, JetBrains Exposed 1.6.1 `exposed-dao-r2dbc`,
Kotlin Coroutines, H2 R2DBC, PostgreSQL R2DBC contract, `bluetape4k-assertions`,
Kotlin ABI baseline, Detekt, EN/KO README.

---

## 작업 경계와 파일 지도

| 파일 | 책임 | 변경 |
|---|---|---|
| `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/StringEntity.kt` | 문자열 ID R2DBC 공통 기반 | 생성 |
| `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/KotlinUuidEntity.kt` | `KotlinUuidTable`의 Kotlin `Uuid` wrapper | 생성 |
| `.../id/JavaUuidEntity.kt` | `TimebasedUUIDTable`의 `java.util.UUID` wrapper | 생성 |
| `.../id/TimebasedUUIDBase62Entity.kt` | 일반/MySQL Base62 wrapper | 생성 |
| `.../id/UlidEntity.kt` | `UlidTable` wrapper | 생성 |
| `.../id/KsuidEntity.kt` | `KsuidTable` wrapper | 생성 |
| `.../id/KsuidMillisEntity.kt` | `KsuidMillisTable` wrapper | 생성 |
| `.../id/SnowflakeIdEntity.kt` | `SnowflakeIdTable` wrapper | 생성 |
| `exposed/r2dbc-dao/src/test/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/R2dbcDaoIdEntityContractTest.kt` | 모든 전략의 compile/CRUD/관계 계약 | 생성·단계별 확장 |
| `exposed/r2dbc-dao/README.md` | 영문 소비자 API와 lifecycle 문서 | 수정 |
| `exposed/r2dbc-dao/README.ko.md` | 한국어 소비자 API와 lifecycle 문서 | 수정 |
| ABI baseline/generated inventory | 새 public class·constructor·typealias 공개 계약 | Gradle task로 갱신 |

기존 `exposed/core` Table, `exposed/dao` JDBC Entity, `ExposedR2dbcRepository`,
`ExposedR2dbcDaoSupport`, central catalog, workshop 저장소는 이 계획에서 변경하지
않는다. workshop 예제는 `exposed-workshop#287`와 `exposed-r2dbc-workshop#251`의
독립 consumer 작업으로 연결한다.

## 구현 전 고정 계약

- `KotlinUuidTable`은 `KotlinUuidEntity`/`KotlinUuidEntityClass`와만 조합한다.
- `TimebasedUUIDTable`은 `JavaUuidEntity`/`JavaUuidEntityClass`와 조합하고,
  내부 upstream base는 `org.jetbrains.exposed.v1.dao.r2dbc.java.UUIDEntity`다.
- 문자열 Table은 모두 R2DBC `StringEntity`/`StringEntityClass`를 사용한다.
- `SnowflakeIdTable`은 `LongEntity` 기반 wrapper를 사용한다.
- 모든 public 타입은 `@ExperimentalR2dbcDaoApi`를 유지하고 Kotlin `Uuid` 파일은
  `@OptIn(ExperimentalUuidApi::class)`를 선언한다.
- constructor는 `table`, nullable `entityType`, nullable `entityCtor`의 upstream
  순서와 타입을 그대로 유지한다.
- generator, `defaultValueFun`, cache, `newSuspend` flush, 관계 Flow, transaction은
  upstream/기존 support가 소유한다. wrapper에서 SQL·raw connection·JDBC DAO를
  추가하지 않는다.

## Task 1: 공개 ID wrapper 계약을 RED 테스트로 고정

**Files:**

- Create: `exposed/r2dbc-dao/src/test/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/R2dbcDaoIdEntityContractTest.kt`

- [x] **Step 1: 모든 ID 전략의 Table·Entity·EntityClass 선언과 최소 round-trip 테스트를 작성한다.**

테스트 파일은 다음 공개 타입을 실제 소비자처럼 import하고, raw JUnit assertion 대신
`bluetape4k-assertions`를 사용한다.

```kotlin
@file:OptIn(ExperimentalR2dbcDaoApi::class, ExperimentalUuidApi::class)

package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeGreaterThan
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.exposed.core.dao.id.KotlinUuidTable
import io.bluetape4k.exposed.core.dao.id.KsuidMillisTable
import io.bluetape4k.exposed.core.dao.id.KsuidTable
import io.bluetape4k.exposed.core.dao.id.SnowflakeIdTable
import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDBase62Table
import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDBase62TableMySql
import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDTable
import io.bluetape4k.exposed.core.dao.id.UlidTable
import io.bluetape4k.junit5.coroutines.runSuspendIO
import kotlinx.coroutines.flow.toList
import kotlin.uuid.ExperimentalUuidApi
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction
import org.junit.jupiter.api.Test
import java.util.UUID

class R2dbcDaoIdEntityContractTest {
    @Test
    fun `ID 전략별 EntityClass가 H2 R2DBC에서 create find delete를 제공한다`() = runSuspendIO {
        withH2Database { database ->
            suspendTransaction(database) {
                SchemaUtils.create(
                    KotlinUuidRows, JavaUuidRows, Base62Rows, UlidRows,
                    KsuidRows, KsuidMillisRows, SnowflakeRows,
                )

                val kotlinUuid = KotlinUuidRow.newSuspend { name = "kotlin" }
                val javaUuid = JavaUuidRow.newSuspend { name = "java" }
                val base62 = Base62Row.newSuspend { name = "base62" }
                val ulid = UlidRow.newSuspend { name = "ulid" }
                val ksuid = KsuidRow.newSuspend { name = "ksuid" }
                val ksuidMillis = KsuidMillisRow.newSuspend { name = "ksuid-millis" }
                val snowflake = SnowflakeRow.newSuspend { name = "snowflake" }

                KotlinUuidRow.findById(kotlinUuid.id).shouldNotBeNull().name shouldBeEqualTo "kotlin"
                JavaUuidRow.findById(javaUuid.id).shouldNotBeNull().name shouldBeEqualTo "java"
                Base62Row.findById(base62.id).shouldNotBeNull().name shouldBeEqualTo "base62"
                UlidRow.findById(ulid.id).shouldNotBeNull().name shouldBeEqualTo "ulid"
                KsuidRow.findById(ksuid.id).shouldNotBeNull().name shouldBeEqualTo "ksuid"
                KsuidMillisRow.findById(ksuidMillis.id).shouldNotBeNull().name shouldBeEqualTo "ksuid-millis"
                SnowflakeRow.findById(snowflake.id).shouldNotBeNull().name shouldBeEqualTo "snowflake"

                listOf(ulid.id.value, ksuid.id.value, ksuidMillis.id.value).forEach {
                    it.length shouldBeGreaterThan 20
                }
                snowflake.id.value shouldBeGreaterThan 0L
                base62.delete()
                Base62Row.findById(base62.id) shouldBeEqualTo null
            }
        }
    }

    @Test
    fun `Kotlin UUID와 Java UUID wrapper는 서로 다른 EntityID ABI를 유지한다`() {
        KotlinUuidRow.table shouldBeSameInstanceAs KotlinUuidRows
        JavaUuidRow.table shouldBeSameInstanceAs JavaUuidRows
        KotlinUuidRow::class.java.simpleName shouldBeEqualTo "KotlinUuidRow"
        JavaUuidRow::class.java.simpleName shouldBeEqualTo "JavaUuidRow"
    }

    @Test
    fun `Kotlin UUID Entity 관계 Flow는 transaction 안에서 수집된다`() = runSuspendIO {
        withH2Database { database ->
            suspendTransaction(database) {
                SchemaUtils.create(RelationshipParents, RelationshipChildren)
                val parent = RelationshipParent.newSuspend { name = "parent" }
                RelationshipChild.newSuspend {
                    name = "child"
                    this.parent = parent
                }

                parent.children.toList().map { it.name } shouldBeEqualTo listOf("child")
            }
        }
    }

    @Test
    fun `MySQL Base62 wrapper는 전용 Table 타입과만 컴파일된다`() {
        MySqlBase62Row.table shouldBeSameInstanceAs MySqlBase62Rows
    }

    private suspend fun withH2Database(block: suspend (R2dbcDatabase) -> Unit) {
        val database = R2dbcDatabase.connect(
            databaseConfig = R2dbcDatabaseConfig.Builder().apply {
                setUrl("r2dbc:h2:mem:///r2dbc_dao_id_red_${UUID.randomUUID()};DB_CLOSE_DELAY=-1;")
                defaultMaxAttempts = 1
            },
        )
        try {
            block(database)
        } finally {
            TransactionManager.closeAndUnregister(database)
        }
    }

    private object KotlinUuidRows : KotlinUuidTable("r2dbc_dao_kotlin_uuid") {
        val name = varchar("name", 40)
    }
    private class KotlinUuidRow(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
        companion object : KotlinUuidEntityClass<KotlinUuidRow>(KotlinUuidRows)
        var name by KotlinUuidRows.name
    }

    private object JavaUuidRows : TimebasedUUIDTable("r2dbc_dao_java_uuid") {
        val name = varchar("name", 40)
    }
    private class JavaUuidRow(id: JavaUuidEntityID) : JavaUuidEntity(id) {
        companion object : JavaUuidEntityClass<JavaUuidRow>(JavaUuidRows)
        var name by JavaUuidRows.name
    }

    private object Base62Rows : TimebasedUUIDBase62Table("r2dbc_dao_base62") {
        val name = varchar("name", 40)
    }
    private class Base62Row(id: TimebasedUUIDBase62EntityID) : TimebasedUUIDBase62Entity(id) {
        companion object : TimebasedUUIDBase62EntityClass<Base62Row>(Base62Rows)
        var name by Base62Rows.name
    }

    private object MySqlBase62Rows : TimebasedUUIDBase62TableMySql("r2dbc_dao_base62_mysql")
    private class MySqlBase62Row(id: TimebasedUUIDBase62EntityID) : TimebasedUUIDBase62EntityMySql(id) {
        companion object : TimebasedUUIDBase62EntityClassMySql<MySqlBase62Row>(MySqlBase62Rows)
    }

    private object UlidRows : UlidTable("r2dbc_dao_ulid") { val name = varchar("name", 40) }
    private class UlidRow(id: UlidEntityID) : UlidEntity(id) {
        companion object : UlidEntityClass<UlidRow>(UlidRows)
        var name by UlidRows.name
    }

    private object KsuidRows : KsuidTable("r2dbc_dao_ksuid") { val name = varchar("name", 40) }
    private class KsuidRow(id: KsuidEntityID) : KsuidEntity(id) {
        companion object : KsuidEntityClass<KsuidRow>(KsuidRows)
        var name by KsuidRows.name
    }

    private object KsuidMillisRows : KsuidMillisTable("r2dbc_dao_ksuid_millis") { val name = varchar("name", 40) }
    private class KsuidMillisRow(id: KsuidMillisEntityID) : KsuidMillisEntity(id) {
        companion object : KsuidMillisEntityClass<KsuidMillisRow>(KsuidMillisRows)
        var name by KsuidMillisRows.name
    }

    private object SnowflakeRows : SnowflakeIdTable("r2dbc_dao_snowflake") { val name = varchar("name", 40) }
    private class SnowflakeRow(id: SnowflakeIdEntityID) : SnowflakeIdEntity(id) {
        companion object : SnowflakeIdEntityClass<SnowflakeRow>(SnowflakeRows)
        var name by SnowflakeRows.name
    }

    private object RelationshipParents : KotlinUuidTable("r2dbc_dao_id_parents") { val name = varchar("name", 40) }
    private object RelationshipChildren : KotlinUuidTable("r2dbc_dao_id_children") {
        val parent = reference("parent_id", RelationshipParents)
        val name = varchar("name", 40)
    }
    private class RelationshipParent(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
        companion object : KotlinUuidEntityClass<RelationshipParent>(RelationshipParents)
        var name by RelationshipParents.name
        val children by RelationshipChild referrersOn RelationshipChildren.parent
    }
    private class RelationshipChild(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
        companion object : KotlinUuidEntityClass<RelationshipChild>(RelationshipChildren)
        var name by RelationshipChildren.name
        var parent by RelationshipParent referencedOn RelationshipChildren.parent
    }
}
```

- [x] **Step 2: 테스트가 production source 부재로 실패하는지 확인한다.**

```bash
./gradlew :bluetape4k-exposed-r2dbc-dao:test \
  --tests 'io.bluetape4k.exposed.r2dbc.dao.id.R2dbcDaoIdEntityContractTest' \
  --no-build-cache --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

Expected: `compileTestKotlin` 단계에서 `KotlinUuidEntity`, `JavaUuidEntity`,
`StringEntity` 계열 및 ID별 `EntityClass`의 unresolved reference로 실패한다. 테스트 코드
오타나 H2 runtime 오류가 아니라 공개 production API 부재가 첫 실패 원인인지 확인한다.

- [x] **Step 3: RED 증적을 기록하고 테스트만 커밋한다.**

```bash
git diff --check
git add exposed/r2dbc-dao/src/test/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/R2dbcDaoIdEntityContractTest.kt
git commit -m "R2DBC DAO ID 전략 공개 계약을 RED 테스트로 고정한다" -m "Constraint: production API는 failing consumer contract 이후에만 추가한다.\nRejected: 구현 후 테스트 작성 | missing API를 잡는 TDD 증거를 잃는다.\nConfidence: high\nScope-risk: broad\nDirective: ID별 wrapper의 이름과 ABI를 테스트 계약에서 변경하지 않는다.\nTested: targeted Gradle test가 공개 wrapper unresolved reference로 실패함\nNot-tested: production wrapper 및 H2 runtime"
```

Expected: 이 커밋에는 테스트 파일만 포함되고 production `src/main`은 변경되지 않는다.

## Task 2: R2DBC StringEntity와 ID별 thin wrapper로 GREEN 전환

**Files:**

- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/StringEntity.kt`
- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/KotlinUuidEntity.kt`
- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/JavaUuidEntity.kt`
- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/TimebasedUUIDBase62Entity.kt`
- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/UlidEntity.kt`
- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/KsuidEntity.kt`
- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/KsuidMillisEntity.kt`
- Create: `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/SnowflakeIdEntity.kt`

- [x] **Step 1: 문자열 기반 공통 wrapper를 upstream R2DBC DAO에 얇게 위임한다.**

```kotlin
@ExperimentalR2dbcDaoApi
public abstract class StringEntity(id: EntityID<String>) : Entity<String>(id)

@ExperimentalR2dbcDaoApi
public abstract class StringEntityClass<out E : StringEntity>(
    table: IdTable<String>,
    entityType: Class<E>? = null,
    entityCtor: ((EntityID<String>) -> E)? = null,
) : EntityClass<String, E>(table, entityType, entityCtor)
```

- [x] **Step 2: Kotlin/Java UUID wrapper를 서로 다른 이름과 upstream base로 추가한다.**

```kotlin
@OptIn(ExperimentalUuidApi::class)
public typealias KotlinUuidEntityID = EntityID<Uuid>
public typealias JavaUuidEntityID = EntityID<UUID>

@OptIn(ExperimentalUuidApi::class)
@ExperimentalR2dbcDaoApi
public open class KotlinUuidEntity(id: KotlinUuidEntityID) : UuidEntity(id)

@ExperimentalR2dbcDaoApi
public open class JavaUuidEntity(id: JavaUuidEntityID) : UUIDEntity(id)

@OptIn(ExperimentalUuidApi::class)
@ExperimentalR2dbcDaoApi
public abstract class KotlinUuidEntityClass<out E : KotlinUuidEntity>(
    table: KotlinUuidTable,
    entityType: Class<E>? = null,
    entityCtor: ((KotlinUuidEntityID) -> E)? = null,
) : UuidEntityClass<E>(table, entityType, entityCtor)

@ExperimentalR2dbcDaoApi
public abstract class JavaUuidEntityClass<out E : JavaUuidEntity>(
    table: TimebasedUUIDTable,
    entityType: Class<E>? = null,
    entityCtor: ((JavaUuidEntityID) -> E)? = null,
) : UUIDEntityClass<E>(table, entityType, entityCtor)
```

- [x] **Step 3: Base62, ULID, KSUID, KSUID-millis, Snowflake wrapper를 각각의 Table 타입으로 고정한다.**

각 파일은 다음 패턴을 반복하되 Table과 EntityID alias를 해당 전략으로 바꾼다.

```kotlin
public typealias UlidEntityID = EntityID<String>

@ExperimentalR2dbcDaoApi
public open class UlidEntity(id: UlidEntityID) : StringEntity(id)

@ExperimentalR2dbcDaoApi
public abstract class UlidEntityClass<out E : UlidEntity>(
    table: UlidTable,
    entityType: Class<E>? = null,
    entityCtor: ((UlidEntityID) -> E)? = null,
) : StringEntityClass<E>(table, entityType, entityCtor)
```

`TimebasedUUIDBase62EntityClassMySql`는 `TimebasedUUIDBase62TableMySql`만 받고
일반 Base62 class와 JVM 이름을 분리한다. `SnowflakeIdEntity`/`SnowflakeIdEntityClass`는
`LongEntity`/`LongEntityClass`를 상속하고 `EntityID<Long>`을 사용한다.

- [x] **Step 4: RED 테스트를 다시 실행해 모든 H2 contract를 GREEN으로 전환한다.**

```bash
./gradlew :bluetape4k-exposed-r2dbc-dao:test \
  --tests 'io.bluetape4k.exposed.r2dbc.dao.id.R2dbcDaoIdEntityContractTest' \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

Expected: create/find/delete, UUID ABI 분리, Kotlin UUID 관계 Flow, MySQL wrapper type
mapping 테스트가 통과한다. 실패하면 test contract를 약화하지 말고 upstream constructor
signature와 `IdTable` generic만 수정한다.

- [x] **Step 5: production wrapper와 테스트를 한 커밋으로 기록한다.**

```bash
git add exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao \
  exposed/r2dbc-dao/src/test/kotlin/io/bluetape4k/exposed/r2dbc/dao/id
git commit -m "R2DBC DAO ID 전략별 thin wrapper를 제공한다" -m "Constraint: ID 생성과 transaction/cache semantics는 Exposed 1.6.1과 exposed/core에 위임한다.\nRejected: JDBC Entity 재사용과 generator 복제 | R2DBC dependency/lifecycle 경계를 훼손한다.\nConfidence: high\nScope-risk: broad\nDirective: KotlinUuid와 JavaUuid public owner 이름을 합치지 않는다.\nTested: targeted R2DBC DAO ID contract tests\nNot-tested: PostgreSQL consumer 및 ABI baseline"
```

## Task 3: database matrix와 lifecycle 회귀 증거를 확장한다

**Files:**

- Modify: `exposed/r2dbc-dao/src/test/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/R2dbcDaoIdEntityContractTest.kt`
- Create: `exposed/r2dbc-dao/src/test/kotlin/io/bluetape4k/exposed/r2dbc/dao/id/R2dbcDaoIdEntityPostgresTest.kt`

- [x] H2 테스트에 각 ID별 `forIds`, `count`, delete 후 `findById` 부재를
  추가하되 모든 Flow는 `suspendTransaction(database)` 블록 안에서 수집한다. 빈 ID 입력은
  Exposed 1.6.1의 `EmptySizedIterable.empty()` 계약으로 확인하며, upstream이 제공하지 않는
  `collect`/`toList` 동작을 wrapper가 재정의하지 않는다.
- [x] `newSuspend` 반환 직후 ID와 필드가 확정되고, transaction rollback 후 생성 row가
  남지 않는 테스트를 추가한다. `new`의 flush semantics를 R2DBC wrapper에서 재구현하지
  않는다는 사실을 테스트 이름과 KDoc으로 명시한다.
- [x] 부모/자식 관계에 대해 `referencedOn`과 `referrersOn`을 각각 검증하고, transaction
  밖에서 Flow를 수집하지 않는다.
- [x] `EXPOSED_TEST_DB=POSTGRESQL`인 경우 기존 R2DBC test fixture로 동일 contract를
  순차 실행한다. 환경이 없으면 테스트를 조용히 통과시키지 말고 fresh evidence에
  PostgreSQL unavailable 사유를 기록한다.
- [x] 다음 명령을 순서대로 실행한다.

```bash
./gradlew :bluetape4k-exposed-r2dbc-dao:test \
  --tests '*R2dbcDaoIdEntityContractTest' \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
EXPOSED_TEST_DB=POSTGRESQL ./gradlew :bluetape4k-exposed-r2dbc-dao:test \
  --tests '*R2dbcDaoIdEntityPostgresTest' \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

## Task 4: public documentation, dependency boundary, ABI를 완성한다

**Files:**

- Modify: `exposed/r2dbc-dao/README.md`
- Modify: `exposed/r2dbc-dao/README.ko.md`
- Modify: `api/bluetape4k-exposed-r2dbc-dao.api` (generated by ABI task)

- [ ] 두 README에 동일한 순서의 ID mapping 표, Kotlin/Java UUID 예제, `newSuspend`와
  transaction/Flow lifecycle, JDBC DAO와의 분리, `ExperimentalR2dbcDaoApi` opt-in을
  추가한다. 버전은 중앙 BOM에 맡기고 개별 Bluetape4k 버전을 문서에 넣지 않는다.
- [ ] Kotlin 예제는 `KotlinUuidTable`/`KotlinUuidEntity`를 사용하고 Java UUID 예제는
  `TimebasedUUIDTable`/`JavaUuidEntity`를 사용해 두 API가 혼동되지 않게 한다.
- [ ] `./gradlew dependencies` 또는 repository dependency verification task로
  `exposed/dao` JDBC artifact가 `:bluetape4k-exposed-r2dbc-dao` runtime/consumer
  경로에 유입되지 않는지 확인한다.
- [ ] `checkKotlinAbi`/`checkProductionAbi`를 실행해 새 public class, constructor,
  typealias를 generated baseline에 반영하고 수동 ABI dump 편집은 하지 않는다.
- [ ] 문서와 generated output을 검증한다.

```bash
git diff --check
./gradlew :bluetape4k-exposed-r2dbc-dao:checkKotlinAbi \
  :bluetape4k-exposed-r2dbc-dao:checkProductionAbi \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

## Task 5: 통합 검증과 delivery evidence

- [ ] `compileKotlin`, targeted H2 tests, PostgreSQL contract(available 환경),
  `detekt`, ABI, dependency boundary를 순차 실행한다.
- [ ] public API마다 한국어 KDoc이 있고 EN/KO README mapping 표가 동일한지 read-back한다.
- [ ] `git diff --check`와 저장소의 금지된 placeholder 표식 검사를 통과한다.
- [ ] workflow receipt에 RED, targeted test, compile, ABI, docs, diff-review 결과를
  exact head 기준으로 기록하고, human review subgate는 `N/A (single-developer lane)`로
  남긴다. CI/review/thread read-back은 생략하지 않는다.
- [ ] 변경 파일을 검토한 뒤 Lore commit trailer를 유지한다. PR 본문에는 `Fixes #1008`,
  정확한 head의 CI 결과, workshop follow-up(`#287`, `#251`)을 명시한다.
- [ ] production PR merge 전에는 사용자의 별도 merge 승인을 기다린다. merge 후
  canonical `develop` exact-head sync와 proven task-owned worktree 정리를 수행한다.

## 범위 밖과 rollback

- `ExposedR2dbcRepository`의 generic API나 기존 transaction helper semantics는 변경하지
  않는다. wrapper가 필요로 하는 기능은 upstream `EntityClass`를 통해 사용한다.
- workshop 저장소 예제, central catalog, JDBC wrapper 이름 변경, ID generator 변경은
  별도 이슈 범위다.
- compile/ABI/consumer 검증이 실패하면 해당 wrapper·test·README 변경만 되돌리고
  `exposed/core` Table과 기존 R2DBC repository는 유지한다.

## 계획 self-review

- 명세의 모든 mapping, UUID ABI 분리, H2/PostgreSQL, dependency boundary, KDoc/README,
  workshop follow-up, rollback 항목이 Task 1~5에 연결되어 있다.
- placeholder 금지 패턴을 사용하지 않았고, 각 생산 파일의 public constructor와 typealias가
  Task 2에서 동일한 이름으로 정의된다.
- RED는 unresolved public API를 먼저 관찰하고, GREEN은 해당 테스트를 만족하는 thin
  wrapper만 추가한다. 새 generator·transaction helper·JDBC 의존성은 계획에 없다.
