# Issue #1005 JDBC/R2DBC 낙관적 동시성 제어 설계

## 문서 상태

- 대상 이슈: [#1005](https://github.com/bluetape4k/bluetape4k-exposed/issues/1005)
- 상위 Epic: [#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)
- JDBC consumer 예제: [exposed-workshop#284](https://github.com/bluetape4k/exposed-workshop/issues/284)
- R2DBC consumer 예제: [exposed-r2dbc-workshop#248](https://github.com/bluetape4k/exposed-r2dbc-workshop/issues/248)
- 기준 base: `origin/develop` `498d7e498451a18578a7d2a961e1c7ef34a7dfeb`
- 구현 branch: `feat/issue-1005-optimistic-concurrency`
- worktree: `.worktrees/feat/issue-1005-optimistic-concurrency`
- 분류: Type A — JDBC/R2DBC 공개 API, 동시성 회귀 테스트, ABI·문서·consumer 계약을 함께 변경하는 기능 작업
- 설계 상태: 사용자 승인 완료

## 문제 정의와 목표

현재 `JdbcRepository.updateById`와 `R2dbcRepository.updateById`는 기본 키만
조건으로 사용한다. 호출자가 읽은 기준 데이터가 이미 다른 writer에 의해 변경된
뒤에도 update가 성공할 수 있어 lost update를 감지할 수 없다.

이번 작업은 record repository에 version column 조건과 version 증가를 하나의
원자적 `UPDATE`로 묶는 공통 계약을 추가한다.

1. `id = ? AND version = expectedVersion` 조건을 같은 SQL statement에 포함한다.
2. 성공한 update는 caller가 전달한 `nextVersion`을 같은 statement에서 기록한다.
3. affected row가 1이면 기존 update 계열과 같은 `Int` 반환값을 유지한다.
4. affected row가 0이면 row의 현재 version을 확인해 stale writer와 missing row를
   서로 다른 명시적 예외로 구분한다.
5. JDBC와 R2DBC가 같은 이름·인자 의미·예외 계층·반환값을 사용한다.
6. transaction, rollback, retry, cancellation, soft-delete의 책임 경계를 문서와
   회귀 테스트로 고정한다.

이 작업은 DAO Entity cache 내부 조작, JPA/Spring Data `@Version` semantics 복제,
자동 retry, transaction 생성·종료를 포함하지 않는다.

## 현재 근거와 재사용 경계

- `exposed/jdbc/src/main/kotlin/io/bluetape4k/exposed/jdbc/repository/JdbcRepository.kt`
  의 `updateById`는 `IdTable.id` 조건으로 `table.update`를 호출하고 `Int`를
  반환한다.
- `exposed/r2dbc/src/main/kotlin/io/bluetape4k/exposed/r2dbc/repository/R2dbcRepository.kt`
  의 동명 함수는 같은 조건·반환 의미를 `suspend` API로 제공한다.
- 두 repository는 모두 `api(project(":bluetape4k-exposed-core"))`를 사용하므로
  JDBC/R2DBC가 공유할 예외 타입은 `exposed/core`에 둘 수 있다.
- `exposed-workshop#284`의 병합된 JDBC 예제는 `id`와 `entityVersion`을 함께
  조건으로 사용하고, stale conflict·missing row·rollback·retry를 검증한다.
  production API가 아직 없으므로 예제에는 test-local helper가 남아 있다.
- `exposed-r2dbc-workshop#248`은 같은 계약을 R2DBC coroutine 경계에서 검증하는
  열린 consumer 이슈다.
- `utils/batch/jdbc`와 `utils/batch/r2dbc`는 owner/version 조건부 update 후
  affected row를 검사하는 기존 CAS 패턴을 가지고 있다. 이 작업은 그 패턴의
  transaction·rollback 의미를 재사용하되 batch repository API를 변경하지 않는다.
- 현재 JDBC/R2DBC repository targeted baseline은 모두 통과했다.

## 채택한 접근

### 1. 공통 예외 계층

`exposed/core/src/main/kotlin/io/bluetape4k/exposed/core/repository/OptimisticLockException.kt`
에 다음 공개 타입을 추가한다.

```kotlin
open class OptimisticLockException(
    val entityId: Any,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

class OptimisticLockConflictException(
    entityId: Any,
    val expectedVersion: Any,
    val actualVersion: Any,
) : OptimisticLockException(
    entityId = entityId,
    message = "Optimistic lock conflict for entity $entityId: expected version $expectedVersion, actual version $actualVersion",
)

class OptimisticLockMissingRowException(
    entityId: Any,
) : OptimisticLockException(
    entityId = entityId,
    message = "Optimistic update target does not exist: $entityId",
)
```

예외는 `IllegalStateException` 계열을 유지한다. 입력 검증 실패는
`IllegalArgumentException`, 취소는 `CancellationException`으로 분류하며
낙관적 충돌을 `CancellationException`으로 변환하지 않는다.

### 2. 공통 repository API

기존 public API를 제거하거나 변경하지 않고 다음 additive overload를 추가한다.

```kotlin
fun <V : Comparable<V>> updateByIdOptimistic(
    id: ID,
    versionColumn: Column<V>,
    expectedVersion: V,
    nextVersion: V,
    updateStatement: IdTable<ID>.(UpdateStatement) -> Unit,
): Int
```

R2DBC는 동일한 시그니처를 `suspend` 함수로 제공한다.

```kotlin
suspend fun <V : Comparable<V>> updateByIdOptimistic(
    id: ID,
    versionColumn: Column<V>,
    expectedVersion: V,
    nextVersion: V,
    updateStatement: IdTable<ID>.(UpdateStatement) -> Unit,
): Int
```

구현 규칙은 다음과 같다.

1. `nextVersion > expectedVersion`를 먼저 검증한다. 증가하지 않는 version은
   `IllegalArgumentException`으로 거부한다.
2. `table.update`의 predicate는 `table.id eq id`와
   `versionColumn eq expectedVersion`을 `and`로 결합한다.
3. update body에서 caller의 `updateStatement`를 실행한 뒤
   `this[versionColumn] = nextVersion`을 기록한다. version column은 helper가
   소유하므로 caller callback이 직접 대입하지 않는다는 계약을 KDoc에 명시한다.
4. update 결과가 1이면 그 값을 그대로 반환한다. `IdTable`의 primary key 때문에
   정상 결과는 1이며, 0보다 큰 다른 결과는 방어적으로 기존 반환 계약을 따른다.
5. 결과가 0이면 같은 transaction에서 `versionColumn`만 ID로 조회한다. row가
   없으면 `OptimisticLockMissingRowException`, row가 있으면 조회한 version을
   `actualVersion`에 담은 `OptimisticLockConflictException`을 던진다.
6. helper는 transaction을 열거나 commit/rollback/retry하지 않는다. JDBC caller는
   `transaction {}` 안에서, R2DBC caller는 `suspendTransaction {}` 안에서 호출하고,
   예외 이후 rollback과 최신 기준 데이터 재조회·retry를 caller가 결정한다.
7. R2DBC 구현은 suspend query를 suspend transaction context에서 실행하며
   `CancellationException`을 catch하거나 도메인 예외로 바꾸지 않는다.

version column은 nullable하지 않은 `Column<V>`이어야 한다. `Int`, `Long`처럼
`Comparable`하고 단조 증가 값을 표현하는 타입을 지원하며, 자동으로 `+ 1`을
계산하지 않고 caller가 명시한 `nextVersion`을 기록한다. 이렇게 하면 Int/Long
schema를 모두 지원하면서 overflow와 custom version 정책을 API 호출 지점에서
검증할 수 있다.

### 3. Soft-delete와 batch 경계

`updateByIdOptimistic`는 기본 키와 version만 predicate에 포함하며
`SoftDeletedR2dbcRepository`/`SoftDeletedJdbcRepository`의 active-row 필터를
자동으로 추론하지 않는다. soft-delete repository 호출자는 삭제 상태를 먼저
확인하거나 해당 repository의 active 전용 operation을 사용해야 한다. 삭제된 row가
존재하지만 별도 active 조건을 적용하지 않은 호출은 이 API의 범위 밖이다.

다중 row 대상 `updateAllOptimistic`은 추가하지 않는다. 여러 row의 version이
동시에 바뀌었을 때 어떤 ID가 충돌했는지 공통 API가 결정할 수 없고, 기존
`updateAll`의 bulk semantics와 충돌하기 때문이다. bulk CAS가 필요한 caller는
현재 `updateAll`과 명시적 predicate를 계속 사용하며, 별도 이슈에서 충돌 결과
모델을 설계한다.

## 데이터 흐름과 실패 처리

```text
읽은 기준 데이터(id, expectedVersion)
        |
        v
UPDATE table
   SET business_columns = ..., version = nextVersion
 WHERE id = id AND version = expectedVersion
        |
        +-- affected = 1 --> Int(1)
        |
        +-- affected = 0 --> SELECT version WHERE id = id
                              |
                              +-- no row --> MissingRowException
                              +-- row    --> ConflictException(actualVersion)
```

update predicate와 version assignment는 하나의 SQL statement에 있으므로 두
writer가 같은 기준 데이터를 사용하면 하나만 성공한다. 0-row 뒤의 추가 `SELECT`는
진단용 분류이며 update의 원자성을 대신하지 않는다. 진단 query와 예외 발생은
현재 transaction 안에서 수행되므로 caller가 rollback하면 같은 transaction에서
실행한 다른 변경도 함께 되돌아간다.

### 실패 모드와 방어

| 실패 모드 | 방어와 판정 |
| --- | --- |
| 두 writer가 같은 version으로 update | 첫 writer만 row 1, stale writer는 conflict 예외와 actual version을 받는다. |
| 대상 ID가 없음 | update 0 뒤 version 조회가 비어 missing-row 예외를 만든다. |
| `nextVersion <= expectedVersion` | SQL 실행 전에 `IllegalArgumentException`으로 거부한다. |
| business callback이 version을 덮어씀 | helper가 callback 뒤 version을 다시 지정하고 KDoc에서 version column 소유권을 명시한다. |
| 충돌 뒤 transaction이 commit됨 | helper는 rollback하지 않는다. caller-owned transaction 테스트가 명시적 `rollback()`과 데이터 불변을 검증한다. |
| stale 기준 데이터 재시도 | caller가 최신 row를 다시 읽은 뒤 증가한 next version으로 재호출해야 한다. helper는 자동 retry하지 않는다. |
| R2DBC cancellation | `CancellationException`을 재전파하고 transaction/resource cleanup은 기존 `suspendTransaction` 계약에 맡긴다. |
| nullable version column | 지원 계약에서 제외하고 non-null schema를 KDoc·fixture로 고정한다. |
| soft-deleted row | active filter 자동 추론을 하지 않으며 caller가 active 상태를 별도로 결정한다. |
| version overflow | `Comparable` 증가 검증이 실패하면 SQL을 실행하지 않는다. |

## 검증 설계

### Production API 테스트

JDBC와 R2DBC 각각 전용 versioned fixture를 만들고 기존 repository test
convention과 `bluetape4k-assertions`를 사용한다. fixture는 `id`, `title`,
non-null `version` column을 정의하고 repository의 `ResultRow.toEntity`를 통해
읽은 기준 데이터를 만든다.

각 backend에서 다음을 검증한다.

1. 정상 update가 business column을 변경하고 version을 `nextVersion`으로 올린다.
2. 같은 기준 데이터를 두 번 사용하면 첫 update만 성공하고 두 번째 update는
   `OptimisticLockConflictException`을 던지며 `expectedVersion`과
   `actualVersion`을 보존한다.
3. 존재하지 않는 ID는 `OptimisticLockMissingRowException`을 던지고 row를 만들지
   않는다.
4. `nextVersion <= expectedVersion`은 SQL 실행 없이 `IllegalArgumentException`을
   던진다.
5. 충돌을 catch한 뒤 명시적으로 rollback하면 같은 transaction의 다른 변경도
   rollback되고, 별도 transaction에서 winner 값이 유지된다.
6. 최신 기준 데이터를 다시 읽은 뒤 retry하면 business value와 version이 연속적으로
   증가한다.
7. JDBC는 H2를 기본으로 하고 PostgreSQL 또는 MySQL V8을 순차 실행한다. R2DBC는
   H2를 기본으로 하고 PostgreSQL을 순차 실행하며, backend selector가 없는 경우만
   기존 `Assumptions` 규칙에 따라 skip한다.
8. 두 writer 경계는 기존 `inTopLevelTransaction`/R2DBC transaction fixture의
   barrier를 재사용해 실제 database transaction에서 검증한다. `Thread.sleep`과
   무제한 latch 대기는 사용하지 않는다.

### API/ABI·문서 검증

- `updateKotlinAbi`와 `checkKotlinAbi`로 새 public exception과 overload가 ABI
  baseline에 반영되는지 확인한다. 기존 method descriptor는 변경하지 않는다.
- `exposed/jdbc/README.md`, `exposed/jdbc/README.ko.md`,
  `exposed/r2dbc/README.md`, `exposed/r2dbc/README.ko.md`에 호출 예제와
  transaction/rollback/retry/soft-delete 범위를 같은 내용으로 추가한다.
- root README가 repository API를 직접 설명하는 경우에만 관련 링크를 갱신하며,
  중앙 `docs/manual/**`는 안정 release source of truth이므로 수정하지 않는다.
- production KDoc과 README 예제는 `nextVersion`을 명시하고 caller-owned retry를
  보여 준다. 자동 retry나 JPA semantics를 암시하는 문장을 넣지 않는다.

## 고려한 대안

### A. 공통 예외 + generic `updateByIdOptimistic` — 채택

JDBC/R2DBC가 같은 public contract를 사용하고 `Column<Int>`, `Column<Long>`을
모두 지원한다. 기존 `updateById`는 유지하면서 opt-in API만 추가하므로 source·ABI
호환성을 보존한다. `nextVersion`을 caller가 전달해 version 산술 규칙을 숨기지
않는다.

### B. `OptimisticLockSpec<V>` value object 도입 — 거부

version column, expected value, next value를 묶을 수 있지만 새 public type과
ABI·KDoc·consumer migration surface가 생긴다. 현재 repository API는 named
parameter를 사용하고 있어 세 인자를 직접 노출해도 호출 의도가 충분히 명확하다.

### C. `Long` version만 지원 — 거부

API는 간단하지만 workshop fixture의 `Int` version과 batch 계약의 `Long` version을
모두 수용하지 못한다. schema를 불필요하게 바꾸고 caller 변환을 늘리므로
`Comparable` generic보다 나은 근거가 없다.

### D. `updateAllOptimistic`까지 함께 추가 — 거부

bulk update 결과에서 충돌한 ID와 actual version을 일관되게 보고할 수 없다. 이번
이슈는 record repository의 ID 기반 lost-update 방지에 집중하고 bulk 충돌 모델은
별도 이슈로 분리한다.

## 호환성·운영 경계

- 기존 `JdbcRepository`/`R2dbcRepository` method와 기존 overload descriptor는
  변경하지 않는다.
- 새 예외는 `IllegalStateException` 계열이며 기존 caller가 `Exception`을 잡는
  코드는 계속 동작한다. 구체 예외를 새로 catch하는 것은 additive migration이다.
- helper는 transaction, connection, dispatcher, retry 정책을 소유하지 않는다.
- R2DBC public API는 suspend 경계를 유지하고 Flow API를 추가하지 않는다.
- 새 dependency, catalog alias, module, schema migration, workflow job은 추가하지
  않는다.
- production code에는 logging을 추가하지 않는다. 이 API는 deterministic SQL
  helper이며 외부 IO 실패를 catch해 재분류하지 않는다.
- `docs/manual/**`와 안정 release ref는 유지한다.

## 수용 기준과 DoD

- [ ] `JdbcRepository.updateByIdOptimistic`와 `R2dbcRepository.updateByIdOptimistic`
      가 동일한 인자 의미와 반환·예외 계약을 제공한다.
- [ ] ID와 expected version이 하나의 update predicate에 결합되고 next version이
      같은 statement에서 저장된다.
- [ ] success, stale version, missing row, non-increasing version, rollback,
      retry, two-writer 경계가 JDBC/R2DBC 테스트에서 검증된다.
- [ ] H2와 JDBC PostgreSQL 또는 MySQL, R2DBC PostgreSQL 실행 evidence가 남는다.
- [ ] public KDoc, ABI baseline, JDBC/R2DBC EN·KO README가 source와 일치한다.
- [ ] 기존 repository API와 soft-delete/batch 범위가 regression 없이 유지된다.
- [ ] `git diff --check`, targeted tests, ABI check, Detekt, 필요한 module build가
      fresh evidence로 남는다.
- [ ] Type A 7-tier review의 P0=0/P1=0, lesson commit, PR DoD와 exact-head CI가
      남는다.

## 검증 명령 초안

```bash
./gradlew :bluetape4k-exposed-jdbc:test \
  --tests 'io.bluetape4k.exposed.jdbc.repository.*' \
  --no-build-cache --no-daemon

./gradlew :bluetape4k-exposed-r2dbc:test \
  --tests 'io.bluetape4k.exposed.r2dbc.repository.*' \
  --no-build-cache --no-daemon

./gradlew updateKotlinAbi checkKotlinAbi detekt --no-build-cache --no-daemon
git diff --check origin/develop...HEAD
```

실제 PostgreSQL/MySQL 실행은 Testcontainers selector를 확인한 뒤 JDBC와 R2DBC를
동시에 실행하지 않고 순차적으로 수행한다. selector·Docker·driver 문제가 있는
경우 테스트를 성공으로 해석하지 않고 원인과 미검증 범위를 DoD에 기록한다.

## 작성 검증

- **SPW-01 PASS** — 대상 이슈·Epic·consumer 이슈, 기준 commit, 현재 repository
  API, batch CAS 재사용 근거를 고정했다.
- **SPW-02 PASS** — 문제, 선택지, 공개 계약, 데이터 흐름, 실패 모드, 검증,
  호환성, 수용 기준과 rollback 경계를 포함했다.
- **SPW-03 PASS** — Korean technical register를 적용하고
  `audit-korean-terms.mjs`를 실행해 `findings=0`을 확인했다.
- **SPW-04 PASS** — `JdbcRepository.kt`, `R2dbcRepository.kt`, issue #1005,
  `exposed-workshop#284`, `exposed-r2dbc-workshop#248`과 계약·수용 기준을
  대조했다.
- **SPW-05 PASS** — rendered Markdown read-back, placeholder scan,
  `git diff --check`를 완료했다. 남은 문서 gap은 없다.
