# 낙관적 동시성 제어 API Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` (또는 현재 세션의 동일한 inline 실행 절차)로 작업을 단계별로 수행합니다. 각 단계는 checkbox(`- [ ]`)로 추적하고, production 코드는 해당 테스트가 RED가 된 뒤에 작성합니다.

**Goal:** `JdbcRepository`와 `R2dbcRepository`에 동일한 `id + version` 조건부 갱신 계약을 추가해 lost update를 감지하고, 성공·충돌·대상 없음·입력 오류를 공통 예외 계층으로 구분한다.

**Architecture:** 공유 예외 타입은 `exposed/core`에 둔다. JDBC와 R2DBC repository에는 기존 `updateById`를 보존하는 additive `updateByIdOptimistic` overload를 각각 추가한다. helper는 caller-owned transaction 안에서 한 번의 조건부 `UPDATE`를 실행하고, affected row가 0일 때만 진단용 version 조회를 실행한다. transaction, retry, cancellation, soft-delete 필터는 호출자가 소유한다.

**Tech Stack:** Kotlin, JetBrains Exposed 1.6.1, JUnit 5, `bluetape4k-assertions`, existing JDBC/R2DBC test fixtures, H2 및 선택적 PostgreSQL/MySQL Testcontainers, Kotlin binary compatibility validation.

---

## 범위와 완료 기준

이번 branch는 `bluetape4k-exposed`의 production API, repository 회귀 테스트, KDoc와 JDBC/R2DBC README만 변경한다. `exposed-workshop#284`와 `exposed-r2dbc-workshop#248`의 consumer 예제는 별도 linked issue/PR에서 수행하며, 이 branch에서는 API 계약이 예제에서 사용할 수 있는지 확인할 수 있도록 public surface와 문서를 고정한다.

| 요구사항 | 구현 위치 | 검증 증거 |
|---|---|---|
| 공유 예외 계층 | `exposed/core/src/main/kotlin/io/bluetape4k/exposed/core/repository/OptimisticLockException.kt` | core unit test, JDBC/R2DBC exception assertions, ABI |
| JDBC opt-in API | `exposed/jdbc/.../JdbcRepository.kt` | JDBC success/conflict/missing/validation/rollback/retry tests |
| R2DBC opt-in API | `exposed/r2dbc/.../R2dbcRepository.kt` | R2DBC suspend/Flow transaction tests, cancellation propagation |
| 원자적 version predicate/assignment | 두 repository의 `table.update` 호출 | generated SQL/result row count와 winner/loser regression |
| transaction/retry/soft-delete 경계 | 두 README와 KDoc | rollback/retry test, documented non-responsibility audit |
| 공개 문서 parity | JDBC/R2DBC EN·KO README | `git diff --check`, bilingual section review |
| 호환성 | `api/*.api` 및 module ABI task | `updateKotlinAbi`, `checkKotlinAbi`, `checkProductionAbi` |

## 실행 규칙

- 작업 디렉터리는 `.worktrees/feat/issue-1005-optimistic-concurrency`이며 기준점은 `origin/develop`의 `498d7e498451a18578a7d2a961e1c7ef34a7dfeb`이다.
- 각 production 변경 전에 해당 테스트를 먼저 추가하고, 테스트가 API 부재 또는 기대 동작 불일치로 실패하는 것을 확인한다. 테스트가 typo 때문에 실패하면 테스트를 고친 뒤 다시 RED를 확인한다.
- JDBC/Testcontainers와 R2DBC/Testcontainers는 서로 동시에 실행하지 않는다. `EXPOSED_TEST_DB` selector를 사용해 H2를 기본으로 검증하고, Docker가 준비된 경우 PostgreSQL 또는 MySQL V8을 순차 검증한다.
- `CancellationException`을 catch하거나 도메인 예외로 변환하지 않는다. retry와 rollback은 테스트에서 명시적으로 caller가 수행한다.
- 구현 중 API 시그니처가 설계 문서와 달라질 필요가 생기면 production 코드를 먼저 넓히지 말고 이 계획과 spec을 함께 갱신한 뒤 다시 compile RED를 만든다.

## 작업 단계

### 1. JDBC 계약 테스트와 fixture를 먼저 작성한다 (RED)

- [x] `exposed/core/src/test/kotlin/io/bluetape4k/exposed/core/repository/OptimisticLockExceptionTest.kt`를 추가한다. wished-for exception constructors, public fields, cause/message inheritance를 먼저 작성해 공유 예외 API의 RED를 만든다.
- [x] `exposed/jdbc/src/test/kotlin/io/bluetape4k/exposed/jdbc/repository/JdbcOptimisticLockSchema.kt`를 추가한다. `LongIdTable`에 non-null `title`과 `integer("version").default(0)`을 정의하고, `VersionedRecord`와 `LongJdbcRepository<VersionedRecord>` fixture를 제공한다. `ResultRow.toEntity`는 `id`, `title`, `version`을 모두 읽는다.
- [x] `exposed/jdbc/src/test/kotlin/io/bluetape4k/exposed/jdbc/repository/JdbcRepositoryOptimisticLockingTest.kt`를 추가한다. 기존 `withTables`와 `TestDB` convention, `bluetape4k-assertions`를 사용해 다음 wished-for 호출을 작성한다: `updateByIdOptimistic(id, version, expectedVersion, nextVersion) { ... }`.
- [x] 최소 RED 사례를 먼저 작성한다: 정상 update가 `Int == 1`을 반환하고 title/version을 바꾸는 경우, 같은 기준 version의 두 번째 호출이 `OptimisticLockConflictException`을 던지는 경우, 없는 ID가 `OptimisticLockMissingRowException`을 던지는 경우, `nextVersion <= expectedVersion`이 `IllegalArgumentException`을 던지는 경우.
- [x] 다음 명령을 실행해 production API 부재에 따른 예상 compile/test RED를 기록한다.
  ```bash
  ./gradlew :bluetape4k-exposed-core:test --tests 'io.bluetape4k.exposed.core.repository.OptimisticLockExceptionTest' --no-build-cache --no-daemon
  ./gradlew :bluetape4k-exposed-jdbc:test --tests 'io.bluetape4k.exposed.jdbc.repository.JdbcRepositoryOptimisticLockingTest' --no-build-cache --no-daemon
  ```
- [x] RED 확인 후에만 이 단계의 테스트/fixture를 커밋한다. 커밋 메시지는 Lore 형식을 사용하고, 의도는 “낙관적 갱신의 JDBC 계약을 먼저 고정한다”로 작성한다.

### 2. 공유 예외와 JDBC production API를 최소 구현한다 (GREEN)

- [x] `exposed/core/src/main/kotlin/io/bluetape4k/exposed/core/repository/OptimisticLockException.kt`에 spec의 공개 타입을 추가한다: `OptimisticLockException`, `OptimisticLockConflictException`, `OptimisticLockMissingRowException`. `entityId`, `expectedVersion`, `actualVersion`의 public 읽기 계약과 Korean KDoc을 포함한다.
- [x] `JdbcRepository.kt`에 기존 `updateById`를 건드리지 않는 generic overload를 추가한다.
  ```kotlin
  fun <V : Comparable<V>> updateByIdOptimistic(
      id: ID,
      versionColumn: Column<V>,
      expectedVersion: V,
      nextVersion: V,
      updateStatement: IdTable<ID>.(UpdateStatement) -> Unit,
  ): Int
  ```
- [x] method body에서 `nextVersion > expectedVersion`를 먼저 검증하고, `table.id eq id`와 `versionColumn eq expectedVersion`을 `and`로 묶는다. callback을 실행한 후 helper가 `versionColumn = nextVersion`을 다시 지정해 callback의 version overwrite를 방지한다.
- [x] affected row가 0이면 같은 transaction에서 ID로 현재 version만 조회한다. 조회가 비어 있으면 missing 예외, 값이 있으면 `actualVersion`을 담은 conflict 예외를 던진다. helper는 transaction/rollback/retry를 생성하지 않는다.
- [x] 단계 1의 JDBC test를 다시 실행해 GREEN을 확인한다. 특히 invalid next version은 SQL 실행 전 실패하고, conflict 후 winner row가 보존되는지 확인한다.
- [x] JDBC 구현과 core 예외를 커밋한다. 커밋 intent는 “JDBC가 단일 조건부 갱신으로 stale writer를 거부한다”로 작성한다.

### 3. R2DBC 계약 테스트와 production API를 같은 순서로 추가한다 (RED → GREEN)

- [x] `exposed/r2dbc/src/test/kotlin/io/bluetape4k/exposed/r2dbc/repository/R2dbcOptimisticLockSchema.kt`를 추가한다. JDBC fixture와 동일한 `id`, `title`, non-null `version` schema와 `R2dbcRepository` 구현을 제공한다.
- [x] `R2dbcRepositoryOptimisticLockingTest.kt`를 추가하고 `AbstractExposedR2dbcTest`, `runSuspendIO`, `withTables`, `TestDB.enabledDialects()`를 사용한다. suspend API의 success/conflict/missing/invalid next assertions를 먼저 작성하고 compile RED를 확인한다.
- [x] `R2dbcRepository.kt`에 동일한 generic signature를 `suspend`로 추가한다. `org.jetbrains.exposed.v1.r2dbc.update`와 기존 `selectAll`/`firstOrNull` idiom을 재사용하고, callback 뒤 version assignment 및 0-row 진단 순서를 JDBC와 일치시킨다.
- [x] R2DBC 테스트를 GREEN으로 만든다. `CancellationException`은 helper가 변환하지 않는 별도 test에서 확인하고, Flow를 반환하는 기존 조회 API에는 새 helper의 suspend 경계를 노출하지 않는다.
- [x] R2DBC 구현과 fixture/test를 커밋한다. 커밋 intent는 “R2DBC suspend 저장소도 JDBC와 동일한 충돌 계약을 제공한다”로 작성한다.

### 4. 실제 transaction 경계의 회귀 시나리오를 확장한다

- [x] JDBC test에 두 writer가 동일한 기준 row를 읽고 한 번만 성공하는 시나리오를 추가한다. barrier와 별도 connection 수명은 `exposed/jdbc-tests/src/test/kotlin/io/bluetape4k/exposed/tests/JdbcFixtureConcurrencyTest.kt`의 bounded `CompletableDeferred`/fixture 패턴을 재사용하고, `Thread.sleep`과 무제한 latch 대기를 사용하지 않는다.
- [x] R2DBC test에 동일한 두 writer 시나리오를 coroutine barrier로 추가한다. `exposed/r2dbc-tests/src/test/kotlin/io/bluetape4k/exposed/r2dbc/tests/R2dbcFixtureConcurrencyTest.kt`의 bounded async/fixture 패턴과 `withTimeout`을 재사용해 deadlock/connection 누수를 bounded failure로 만든다.
- [x] 양쪽에 missing-row와 conflict 예외의 public fields/message를 검증한다. conflict는 `expectedVersion`과 winner의 `actualVersion`, missing은 `entityId`를 검증한다.
- [x] 양쪽에 rollback 경계를 추가한다. conflict를 catch한 transaction을 명시적으로 rollback한 뒤 별도 transaction에서 winner의 business value/version이 그대로인지 확인한다.
- [x] 양쪽에 caller-owned retry를 추가한다. conflict 후 최신 row를 다시 읽고 `nextVersion`을 증가시켜 재호출하며, helper 자체가 자동 retry하지 않는다는 점을 검증한다.
- [x] soft-delete fixture가 필요한 경우 active predicate를 helper가 자동 추가하지 않는다는 경계를 문서와 test로 고정한다. `updateByIdOptimistic`의 predicate에는 ID와 version만 존재해야 한다.
- [x] R2DBC cancellation test는 `R2dbcTransactionCancellationLifecycleTest`의 boundary와 timeout 패턴을 재사용해 helper 호출 중 취소가 `CancellationException`으로 그대로 전파되고 fixture cleanup이 수행되는지 확인한다. 새 helper에 connection lifecycle 로직을 추가하지 않는다.

### 5. API KDoc와 JDBC/R2DBC bilingual README를 동기화한다

- [x] JDBC와 R2DBC public method KDoc에 SQL semantics, non-null `Column<V>`, caller-owned transaction, explicit `nextVersion`, conflict/missing exception, rollback/retry/cancellation/soft-delete 경계를 명시한다.
- [x] `exposed/jdbc/README.md`와 `exposed/jdbc/README.ko.md`에 optimistic update operation table row와 최소 example을 추가한다. example은 `transaction {}` 안에서 expected/next version을 명시하고 conflict를 catch한 뒤 최신 row를 읽어 retry하는 흐름을 보여 준다.
- [x] `exposed/r2dbc/README.md`와 `exposed/r2dbc/README.ko.md`에 동일한 계약을 `suspendTransaction {}`와 suspend call로 추가한다. 영어와 한국어의 method name, return type, exception behavior, out-of-scope 항목을 parity review한다.
- [x] 문서에서 JPA `@Version`, 자동 retry, helper-owned transaction, 자동 soft-delete filter를 암시하지 않는다. 중앙 `docs/manual/**`는 이 issue 범위에서 수정하지 않는다.
- [x] CHANGELOG/release note/diagram은 이번 feature branch의 산출물에 포함하지 않는다. release-facing 문서가 필요한 시점에는 한국어 release workflow에서 별도로 추가하며, issue/PR 본문과 review reply는 한국어로 작성한다.
- [x] 문서 변경을 커밋한다. 커밋 intent는 “낙관적 갱신의 호출자 경계를 문서와 예제로 고정한다”로 작성한다.

### 6. ABI와 dialect matrix를 검증하고 필요한 baseline만 갱신한다

- [x] H2 targeted test를 JDBC → R2DBC 순서로 실행한다.
  ```bash
  EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-jdbc:test --tests 'io.bluetape4k.exposed.jdbc.repository.JdbcRepositoryOptimisticLockingTest' --no-build-cache --no-daemon
  EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-r2dbc:test --tests 'io.bluetape4k.exposed.r2dbc.repository.R2dbcRepositoryOptimisticLockingTest' --no-build-cache --no-daemon
  ```
- [x] Docker와 selector가 준비된 경우 PostgreSQL 또는 MySQL V8을 같은 순서로 하나씩 실행한다. 실패하면 container/runtime 원인과 기능 원인을 분리해 기록하며, 실패한 DB를 green으로 주장하지 않는다.
- [x] 변경 모듈 compile/test와 core test를 실행한다.
  ```bash
  ./gradlew :bluetape4k-exposed-core:test :bluetape4k-exposed-jdbc:test :bluetape4k-exposed-r2dbc:test --no-build-cache --no-daemon
  ```
- [x] public API가 추가되었으므로 다음 ABI 작업을 순서대로 실행한다. `updateKotlinAbi`가 의도하지 않은 기존 descriptor 변경을 만들면 baseline을 갱신하지 말고 원인을 수정한다.
  ```bash
  ./gradlew :bluetape4k-exposed-core:updateKotlinAbi :bluetape4k-exposed-jdbc:updateKotlinAbi :bluetape4k-exposed-r2dbc:updateKotlinAbi --no-build-cache --no-daemon
  ./gradlew :bluetape4k-exposed-core:checkKotlinAbi :bluetape4k-exposed-jdbc:checkKotlinAbi :bluetape4k-exposed-r2dbc:checkKotlinAbi --no-build-cache --no-daemon
  ./gradlew checkProductionAbi --no-build-cache --no-daemon
  ```
- [x] ABI dump 변경이 실제 public surface와 일치하는지 diff로 확인하고, `api/*.api`가 포함되면 해당 baseline을 같은 commit에 포함한다. 새 exception/overload 외의 변경은 허용하지 않는다.
- [x] `./gradlew detekt --no-build-cache --no-daemon`, `git diff --check`, targeted test rerun을 실행하고 결과를 implementation receipt에 기록한다.
- [x] Exposed 1.x import guard와 receiver-shadowing을 정적 확인한다. 변경된 Kotlin 파일에 `org.jetbrains.exposed.sql` 구식 import가 없고, `updateStatement` receiver 안에서 `table`/`versionColumn`을 잘못 가리는 이름이 없는지 `rg`와 diff inspection으로 확인한다.

### 7. 독립 리뷰 대신 single-developer inline review를 수행하고 handoff를 준비한다

- [x] 사용자의 single-developer 지침에 따라 별도 reviewer를 실행하지 않는다. 대신 현재 branch의 diff를 source/API/ABI/test/concurrency/docs 관점으로 직접 읽고, P0/P1 finding이 없음을 evidence로 기록한다.
- [x] 다음 항목을 diff review checklist로 확인한다: 기존 `updateById` source/ABI 보존, JDBC/R2DBC signature parity, callback 뒤 version assignment, 0-row diagnostic race의 한계 문서화, cancellation propagation, rollback ownership, soft-delete 범위, EN/KO README parity, test isolation.
- [x] `git status --short`, `git diff --stat`, `git diff --check`, 변경 파일 목록을 재확인하고 commit/branch가 worktree 밖의 dirty state를 건드리지 않았는지 확인한다.
- [x] 구현 완료 후 issue #1005에 PR [#1010](https://github.com/bluetape4k/bluetape4k-exposed/pull/1010)와 검증 결과를 연결하고, `exposed-workshop#284`와 `exposed-r2dbc-workshop#248`의 consumer work가 production API에 의존한다는 점을 cross-repo follow-up으로 남긴다. 이 계획은 PR merge를 자동 승인하지 않는다.

## 예상 변경 파일

```text
exposed/core/src/main/kotlin/io/bluetape4k/exposed/core/repository/OptimisticLockException.kt
exposed/core/src/test/kotlin/io/bluetape4k/exposed/core/repository/OptimisticLockExceptionTest.kt
exposed/jdbc/src/main/kotlin/io/bluetape4k/exposed/jdbc/repository/JdbcRepository.kt
exposed/r2dbc/src/main/kotlin/io/bluetape4k/exposed/r2dbc/repository/R2dbcRepository.kt
exposed/jdbc/src/test/kotlin/io/bluetape4k/exposed/jdbc/repository/JdbcOptimisticLockSchema.kt
exposed/jdbc/src/test/kotlin/io/bluetape4k/exposed/jdbc/repository/JdbcRepositoryOptimisticLockingTest.kt
exposed/r2dbc/src/test/kotlin/io/bluetape4k/exposed/r2dbc/repository/R2dbcOptimisticLockSchema.kt
exposed/r2dbc/src/test/kotlin/io/bluetape4k/exposed/r2dbc/repository/R2dbcRepositoryOptimisticLockingTest.kt
exposed/jdbc/README.md
exposed/jdbc/README.ko.md
exposed/r2dbc/README.md
exposed/r2dbc/README.ko.md
api/io.github.bluetape4k.exposed-*.api  # 실제 ABI task가 생성하는 파일만 포함
```

## 위험과 rollback 지점

| 지점 | 실패 신호 | rollback/대응 |
|---|---|---|
| RED fixture | API 부재가 아닌 fixture 오류 | fixture만 수정하고 compile RED를 다시 확인한다. production 코드는 아직 작성하지 않는다. |
| JDBC GREEN | affected row/diagnostic query mismatch | JDBC 구현 commit을 되돌리지 않고 worktree diff를 보존한 채 predicate와 Exposed API를 최소 수정한다. |
| R2DBC GREEN | suspend query가 transaction context 밖에서 실행 | 기존 `withTables`/`suspendTransaction` fixture로 경계를 고정하고 helper에 transaction 생성 코드를 추가하지 않는다. |
| race test | deadlock, timeout, flaky barrier | bounded timeout과 기존 fixture barrier를 사용하고, 재현되지 않는 sleep 기반 동시성을 도입하지 않는다. |
| ABI | 기존 descriptor 변화 또는 baseline 누락 | 의도하지 않은 source change를 제거하고 새 public API만 baseline에 반영한다. |
| Docker dialect | container/driver failure | H2 결과와 외부 DB runtime failure를 분리 기록하고, 해당 dialect를 검증 완료로 표시하지 않는다. |
| 문서 parity | EN/KO 계약 불일치 | README 문단을 나란히 비교해 method/exception/범위를 맞춘 뒤 `git diff --check`를 재실행한다. |

## Step 3-R inline plan review

사용자의 single-developer lane 지침에 따라 별도 reviewer를 실행하지 않고, 동일한
plan과 승인된 spec을 여섯 관점으로 직접 재검토했다. 별도 review handle이나
독립 실행 receipt를 만들지 않았으며, 아래 표가 현재 세션의 통합 review evidence다.

| Priority | Lens | Evidence | Required edit | Result |
|---|---|---|---|---|
| P2 | Performance | 정상 경로는 조건부 `UPDATE` 한 번, 0-row만 진단 `SELECT` 한 번이다. | 추가 benchmark는 hot-path 요구가 없어 N/A로 기록하고 query-count 계약은 task 2/3의 test로 고정한다. | 반영/N/A |
| P2 | Stability | 두 writer, rollback, retry, bounded timeout, R2DBC cancellation과 fixture cleanup이 task 4에 있다. | 기존 `JdbcFixtureConcurrencyTest`, `R2dbcFixtureConcurrencyTest`, `R2dbcTransactionCancellationLifecycleTest` 재사용을 명시했다. | PASS |
| N/A | Security | 입력은 typed `Column`/parameter binding이며 인증·비밀·동적 SQL을 추가하지 않는다. | 보안 전용 변경과 secret migration은 범위 밖으로 기록한다. | N/A (근거 있음) |
| P2 | Operator/Ops | public ABI, dialect selector, Docker failure 분리, rollback/rerun 지점이 task 6과 위험표에 있다. | release note와 deployment runbook은 release workflow 범위로 분리했다. | PASS |
| P1 | Developer/API | 기존 `updateById` 보존, JDBC/R2DBC signature parity, core exception, ABI와 KDoc이 필요하다. | core exception RED test와 exact ABI/import/receiver checks를 task 1/6에 추가했다. | 수정 후 PASS |
| P1 | User/caller | caller-owned transaction/retry/soft-delete, exception fields, EN/KO examples가 필요하다. | README parity와 unsupported semantics를 task 5에 고정했다. | 수정 후 PASS |

통합 결과는 P0=0, P1=0이다. P2는 성능 benchmark를 추가하지 않는 근거와
기존 fixture 재사용으로 처리했고, 현재 계획의 구현 순서·spec 매핑·rollback·문서
범위를 다시 확인했다.

## 계획 검증

- [x] 승인된 spec의 public API, 예외, transaction 책임, 테스트 matrix와 모든 단계가 추적된다.
- [x] 모든 production method는 먼저 RED test를 갖도록 순서를 고정했다.
- [x] JDBC/R2DBC, H2/PostgreSQL·MySQL, rollback/retry/cancellation, ABI와 bilingual docs의 검증 명령을 명시했다.
- [x] 별도 consumer repository 변경은 linked issue로 분리하고 이 branch의 scope를 `bluetape4k-exposed`로 제한했다.
- [x] 사용자 지침에 따라 독립 reviewer를 실행하지 않고 inline review fallback을 사용한다.
