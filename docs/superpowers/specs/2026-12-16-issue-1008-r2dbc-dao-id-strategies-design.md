# #1008 R2DBC DAO ID 전략 편의 계층 설계 명세

## 문서 상태

- 상태: 설계 승인 후 구현 계획 작성 전
- 대상 이슈: [bluetape4k-exposed#1008](https://github.com/bluetape4k/bluetape4k-exposed/issues/1008)
- 상위 Epic: [bluetape4k-exposed#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)
- 기준 브랜치: `origin/develop` (`c4b3f49f6d65f311ee4d4202b2777642de67b857`)
- 대상 모듈: `:bluetape4k-exposed-r2dbc-dao`

## 문제와 목표

`exposed/core`에는 Time-based UUID, UUIDv7 Base62, ULID, KSUID, KSUID-millis,
Snowflake ID, Kotlin `Uuid`를 생성하는 `IdTable` 구현이 이미 있다. JDBC DAO
모듈은 각 Table에 대응하는 `Entity`·`EntityClass` 편의 타입을 제공하지만,
R2DBC DAO 소비자는 현재 upstream generic `EntityClass`를 직접 선언해야 한다.

이 변경의 목표는 기존 ID 생성기와 `ExposedR2dbcRepository`의 transaction/cache
계약을 복제하지 않고, `exposed/r2dbc-dao`에 JDBC와 대응되는 얇은 R2DBC DAO
Entity/EntityClass API를 추가하는 것이다. 소비자는 companion object에서 Table에
맞는 타입을 상속해 `newSuspend`, 조회, 관계, 삭제를 upstream API 그대로 사용할 수
있어야 한다.

## 현재 근거

다음 소스와 live 이슈를 기준으로 설계한다.

- `exposed/core/src/main/kotlin/io/bluetape4k/exposed/core/dao/id/`
  - `KotlinUuidTable`
  - `TimebasedUUIDTable`
  - `TimebasedUUIDBase62Table` 및 `TimebasedUUIDBase62TableMySql`
  - `UlidTable`
  - `KsuidTable` 및 `KsuidMillisTable`
  - `SnowflakeIdTable`
- `exposed/dao/src/main/kotlin/io/bluetape4k/exposed/dao/id/`
  - JDBC용 ID별 Entity/EntityClass 대응 구현
- `exposed/r2dbc-dao/src/main/kotlin/io/bluetape4k/exposed/r2dbc/dao/`
  - caller-owned transaction 경계인 `ExposedR2dbcDaoSupport`
  - upstream `EntityClass` thin adapter인 `ExposedR2dbcRepository`
- 로컬 JetBrains Exposed 1.6.1 소스
  - `org.jetbrains.exposed.v1.dao.r2dbc.UuidEntity(Class)`
  - `org.jetbrains.exposed.v1.dao.r2dbc.java.UUIDEntity(Class)`
  - `org.jetbrains.exposed.v1.dao.r2dbc.LongEntity(Class)`
  - generic `org.jetbrains.exposed.v1.dao.r2dbc.EntityClass`
- live issue #1008의 완료 기준
  - ID별 create/find/delete/relationship 회귀 테스트
  - Kotlin `Uuid`와 `java.util.UUID` ABI 이름 충돌 방지
  - H2/PostgreSQL R2DBC consumer compile/test와 README 예제
  - API baseline·KDoc·dependency boundary 검증

GNO의 `bluetape4k-github`, `bluetape4k-docs`, `bluetape4k-wiki`에서 #1008의
선행 설계 결정은 확인되지 않았다. 따라서 현재 소스와 Exposed 1.6.1 upstream
소스를 직접 기준으로 삼고, 외부 인덱스의 부재를 구현 근거로 사용하지 않는다.

## 선택한 접근: 타입별 thin wrapper

새 공개 타입은 `io.bluetape4k.exposed.r2dbc.dao.id` 패키지에 둔다. 각
`EntityClass`는 upstream R2DBC DAO 타입을 상속하고, Table 생성기·ID 변환·cache·
transaction 동작을 새로 구현하지 않는다.

### 공개 API mapping

| 기존 Table | R2DBC Entity | R2DBC EntityClass | ID 타입 | upstream 기반 |
| --- | --- | --- | --- | --- |
| `KotlinUuidTable` | `KotlinUuidEntity` | `KotlinUuidEntityClass` | `kotlin.uuid.Uuid` | `UuidEntity`, `UuidEntityClass` |
| `TimebasedUUIDTable` | `JavaUuidEntity` | `JavaUuidEntityClass` | `java.util.UUID` | `UUIDEntity`, `UUIDEntityClass` |
| `TimebasedUUIDBase62Table` | `TimebasedUUIDBase62Entity` | `TimebasedUUIDBase62EntityClass` | `String` | generic `Entity`, `EntityClass` |
| `TimebasedUUIDBase62TableMySql` | `TimebasedUUIDBase62EntityMySql` | `TimebasedUUIDBase62EntityClassMySql` | `String` | generic `Entity`, `EntityClass` |
| `UlidTable` | `UlidEntity` | `UlidEntityClass` | `String` | generic `Entity`, `EntityClass` |
| `KsuidTable` | `KsuidEntity` | `KsuidEntityClass` | `String` | generic `Entity`, `EntityClass` |
| `KsuidMillisTable` | `KsuidMillisEntity` | `KsuidMillisEntityClass` | `String` | generic `Entity`, `EntityClass` |
| `SnowflakeIdTable` | `SnowflakeIdEntity` | `SnowflakeIdEntityClass` | `Long` | `LongEntity`, `LongEntityClass` |

String 기반 타입은 R2DBC 전용 `StringEntity`와 `StringEntityClass`를 공통
기반으로 사용한다. 각 ID 별칭은 `EntityID<T>`를 노출해 companion constructor와
소비자 코드가 Table의 ID 타입을 명시적으로 확인할 수 있게 한다.

`KotlinUuid*`와 `JavaUuid*` 이름을 별도로 유지한다. Java `UUID`와 Kotlin
`Uuid`를 같은 JVM 이름에 매핑하는 별칭이나 overloaded class를 만들지 않으며,
기존 JDBC 모듈의 이름을 제거하거나 변경하지 않는다. `TimebasedUUIDTable`은
Java `UUID`를 사용하므로 R2DBC wrapper 이름은 `JavaUuid*`로 고정하고 KDoc에서
time-based 생성 전략을 설명한다.

모든 public 타입과 생성자는 `ExperimentalR2dbcDaoApi`에 opt-in하고, Kotlin
`Uuid` 타입을 참조하는 파일은 `ExperimentalUuidApi`를 명시적으로 opt-in한다.
생성자 형태는 upstream `EntityClass`의 `table`, `entityType`, `entityCtor`
계약을 그대로 따른다.

## 경계와 책임

### 생산 코드가 소유하는 것

- ID Table에 맞는 compile-time Entity/EntityClass pairing
- ID별 EntityID typealias와 소비자용 KDoc
- Table mapping이 잘못되었을 때의 compile-time 거부

### upstream과 호출자가 소유하는 것

- ID 생성기와 `IdTable.defaultValueFun`
- `newSuspend` flush semantics, DAO entity cache, 관계 `Flow`
- transaction 시작·commit·rollback·재시도·취소 및 connection pool lifecycle
- database/pool 생성과 종료

새 wrapper는 자체 SQL, raw R2DBC connection, generator singleton, transaction
helper, JDBC DAO 의존성을 추가하지 않는다. `exposed/r2dbc-dao`의 기존 dependency
boundary는 `exposed-dao-r2dbc`와 `exposed-core`만 API 경로에 유지한다.

## 사용 흐름

```kotlin
@file:OptIn(ExperimentalR2dbcDaoApi::class, ExperimentalUuidApi::class)

object Events : KotlinUuidTable("events", uuidVersion = UuidVersion.V7) {
    val payload = text("payload")
}

class Event(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
    companion object : KotlinUuidEntityClass<Event>(Events)
    var payload by Events.payload
}

suspend fun create(database: R2dbcDatabase): kotlin.uuid.Uuid =
    ExposedR2dbcDaoSupport(database).withTransaction {
        SchemaUtils.create(Events)
        Event.newSuspend { payload = "r2dbc" }.id.value
    }
```

`newSuspend`가 반환하는 시점에 client-generated ID와 INSERT 결과를 사용할 수
있다. 관계 `Flow`는 기존 `ExposedR2dbcDaoSupport.withTransaction` 블록 안에서
수집하며, wrapper는 transaction 밖의 materialization을 제공하지 않는다.

## 실패 모드와 방지책

1. **Kotlin/Java UUID 타입 혼동**
   - 원인: 같은 이름의 Entity wrapper가 두 UUID 타입을 가리키거나 잘못된
     upstream base class를 상속함.
   - 방지: `KotlinUuid*`/`JavaUuid*` 명명, 별도 ID typealias, 두 타입을 함께
     컴파일하는 ABI/consumer 테스트.
2. **R2DBC `new`와 `newSuspend` flush 차이 누락**
   - 원인: JDBC API의 즉시 ID 사용 semantics를 R2DBC wrapper가 재구현하거나
     문서가 혼동을 유발함.
   - 방지: production wrapper는 upstream `EntityClass`만 상속하고,
     `newSuspend` 반환 직후 ID·필드가 조회되는 H2 회귀 테스트를 추가함.
3. **transaction 밖 관계 Flow 수집**
   - 원인: wrapper가 관계 Flow를 materialize하거나 transaction을 암묵적으로
     열어 cursor 수명을 숨김.
   - 방지: wrapper에 새 Flow lifecycle API를 추가하지 않고, 활성 transaction
     안에서 관계를 수집하는 회귀 테스트와 README 경고를 유지함.
4. **Table과 EntityClass의 ID 타입 불일치**
   - 원인: generic `EntityClass`를 잘못된 `IdTable`과 조합하거나 UUID/Table
     특수화를 우회함.
   - 방지: 각 wrapper 생성자에 대응 Table 타입을 고정하고, ID별 create/find/
     delete/relationship 컴파일·실행 테스트를 둠.
5. **JDBC DAO artifact 유입**
   - 원인: R2DBC wrapper 구현에서 JDBC `Entity` 또는 `EntityClass`를 재사용함.
   - 방지: build dependency graph와 consumer compile 검증에서
     `exposed-dao`/JDBC 전용 artifact가 R2DBC 경로에 들어오지 않는지 확인함.

## 테스트 설계

### 생산 모듈 테스트

- H2 R2DBC에서 각 ID 전략의 create → flush → find → delete round-trip
- 각 ID 전략의 생성 결과 형식/길이와 시간 정렬 가능한 ID의 정렬 순서
- 부모/자식 Table 관계를 사용한 reference 및 referrers 조회/삭제
- Kotlin `Uuid`와 Java `UUID`를 같은 테스트 소스에서 함께 컴파일해 JVM 이름
  충돌이 없는지 확인
- `newSuspend` 반환 전 ID 확정, `findById`, `forIds`, 관계 Flow 수집 범위와
  cancellation/rollback은 기존 R2DBC DAO lifecycle fixture를 재사용
- MySQL Base62 wrapper는 H2에서 Table mapping과 CRUD를 검증하고,
  `utf8mb4_bin` DDL 의미는 기존 core Table 테스트와 분리해 확인

### PostgreSQL 및 consumer 검증

- PostgreSQL R2DBC는 기존 환경 선택 규약(`EXPOSED_TEST_DB=POSTGRESQL`)에 따라
  동일 contract를 순차 실행한다.
- published-coordinate consumer compile/test는 `bluetape4k-exposed-r2dbc-dao`
  artifact만 선언하는 별도 fixture 또는 `exposed-r2dbc-workshop#251`에서
  검증한다. JDBC DAO와 한 classpath에 섞지 않는다.
- workshop 예제 구현은 이 production PR의 범위를 넓히지 않고,
  `exposed-workshop#287` 및 `exposed-r2dbc-workshop#251`의 후속 consumer 작업으로
  연결한다.

## 호환성과 ABI

- 기존 public API를 제거·변경하지 않는 additive release 범위다.
- 모든 새 JVM public class, constructor, typealias의 ABI를 `checkKotlinAbi`와
  generated baseline으로 검증한다. baseline은 generated task로 갱신하며
  수동 ABI dump 편집은 금지한다.
- `KotlinUuid*`와 `JavaUuid*`는 JVM owner/name을 분리한다. source convenience가
  필요하더라도 JVM class를 추가로 만들지 않는 typealias만 검토한다.
- Exposed R2DBC DAO는 experimental upstream이므로 해당 opt-in과 patch-level
  compatibility caveat를 KDoc/README에 명시한다.

## 문서와 공개 표면

- 각 public type에 한국어 KDoc을 추가한다.
- `exposed/r2dbc-dao/README.md`와 `README.ko.md`에 ID 전략 mapping 표와
  Kotlin/Java UUID 사용 예제를 같은 구조로 추가한다.
- dependency 예시는 중앙 BOM과 published module coordinate만 사용하고,
  개별 Bluetape4k 버전은 문서에 넣지 않는다.
- JDBC DAO와 R2DBC DAO의 분리, transaction/Flow 수명, workshop follow-up
  링크를 문서에서 명시한다.

## 대안과 기각 이유

### generic factory/typealias만 제공

새로운 공개 Entity/EntityClass pairing이 없어 소비자가 upstream generic API와
생성자를 반복 작성해야 한다. JDBC parity, KDoc, ABI 검증 목표를 충족하지 못해
기각한다.

### JDBC Entity 재사용

JDBC와 R2DBC는 서로 다른 upstream DAO artifact, transaction manager, cache
수명 모델을 사용한다. JDBC 타입을 재사용하면 dependency boundary와 caller-owned
R2DBC lifecycle을 깨므로 기각한다.

### ID 생성기를 R2DBC 모듈로 복제

이미 `exposed/core`의 Table이 생성기와 default 값을 소유한다. 복제하면 ID format,
monotonicity, version 선택이 이중화되고 drift가 발생하므로 기각한다.

## 수용 기준과 완료 조건

- [ ] ID mapping 표의 모든 wrapper가 실제 upstream R2DBC base class와 컴파일됨
- [ ] H2 R2DBC create/find/delete/relationship 테스트가 모든 전략에서 통과함
- [ ] Kotlin `Uuid`와 Java `UUID`를 함께 사용하는 ABI/consumer 검증이 통과함
- [ ] PostgreSQL R2DBC contract 또는 환경상 보류 사유가 fresh evidence로 기록됨
- [ ] JDBC DAO dependency가 R2DBC production/consumer 경로에 유입되지 않음
- [ ] API baseline, Korean KDoc, 영문/한국어 README parity 검증이 통과함
- [ ] PR body에 `Fixes #1008`, exact head CI, review P0/P1 결과와 workshop
  follow-up 범위를 기록함

## 롤백과 범위 경계

구현은 새 파일과 README/KDoc 추가로 제한한다. 컴파일·ABI·consumer 검증이
실패하면 해당 wrapper 파일과 테스트만 되돌리고 기존 `ExposedR2dbcRepository`,
`ExposedR2dbcDaoSupport`, `exposed/core` Table은 변경하지 않는다. PostgreSQL 또는
published consumer 환경이 unavailable이면 production API를 추측해 확장하지 않고,
H2 증거와 보류 사유를 기록한 뒤 해당 외부 검증만 별도 재실행한다.
