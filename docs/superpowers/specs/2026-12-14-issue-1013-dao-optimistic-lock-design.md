# #1013 DAO Entity 원자적 낙관적 잠금과 감사 필드 통합 설계

## 문서 상태

- 대상 이슈: [#1013](https://github.com/bluetape4k/bluetape4k-exposed/issues/1013)
- 상위 Epic: [#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)
- 선행 계약: [#1005](https://github.com/bluetape4k/bluetape4k-exposed/issues/1005), [#1011](https://github.com/bluetape4k/bluetape4k-exposed/issues/1011), [#1012](https://github.com/bluetape4k/bluetape4k-exposed/issues/1012)
- 기준 base: `origin/develop` `20ac4de4da48e33e51568c7eeb80a635a9376e93`
- 구현 branch: `feat/issue-1013-dao-optimistic-lock`
- 분류: Type A — Exposed DAO public API, 원자적 동시성 회귀 테스트, 감사 통합, ABI·문서를 함께 변경하는 기능 작업
- 독립 review: `N/A (single-developer lane)`; main session inline 7-tier review를 별도 artifact로 남긴다.

## 문제 정의와 목표

기존 Exposed DAO `Entity.flush()`는 저장된 `id`만 `UPDATE` 조건으로 사용한다. 두
Entity가 같은 version을 읽은 뒤 각각 업무 필드를 쓰면 마지막 flush가 앞선 변경을
덮어써도 감지할 수 없다. `AuditableEntity`의 `updatedBy`도 기존 flush 경로에서는
업무 필드와 함께 기록되지만 `updatedAt`을 DB 시간으로 같은 문장에 넣는 계약은
없다.

이번 작업은 다음 public API를 제공한다.

1. `VersionedEntity<V>` 인터페이스가 version column, 읽기 전용 기준 version,
   다음 version 계산 규칙을 명시한다.
2. `VersionedEntityBase`와 `VersionedAuditableEntity`가 단건 `flush()`를
   `id = ? AND version = expectedVersion` 조건부 UPDATE로 연결한다.
3. 성공한 UPDATE에서만 next version과 Entity cache 상태를 확정한다.
4. `VersionedAuditableEntity`는 업무 컬럼, version, `updatedBy`,
   `updatedAt = CURRENT_TIMESTAMP`를 하나의 SQL UPDATE에 포함한다.
5. conflict와 missing row를 기존 core `OptimisticLockException` 계층으로
   표현하고, transaction·rollback·retry·cancellation은 호출자 소유로 고정한다.

JPA `@Version`의 자동 retry/lifecycle을 복제하지 않으며, Exposed DAO의 private
상태나 internal lifecycle flag를 reflection·우회 호출로 조작하지 않는다.

## Exposed 1.6.1 근거와 API 경계

업스트림 `/Users/debop/work/jdbc/Exposed`의 `exposed-dao` 1.6.1 소스를 대조했다.

- `Entity.writeValues`, `Entity.storeWrittenValues()`, `Entity.refresh(false)`,
  `EntityCache.data`, `EntityCache.scheduleUpdate()`는 public API다.
- `Entity.flush(batch)`의 `batch` 경로는 `EntityBatchUpdate`에 ID별 값만 넣고
  version predicate를 표현하지 않는다. 따라서 versioned Entity의 persisted
  batch flush는 안전하게 지원할 수 없으며 명시적 `UnsupportedOperationException`
  경계로 제한한다.
- `Entity.flush()`는 update 실행 전 `executeAsPartOfEntityLifecycle`라는
  upstream internal guard를 사용한다. bluetape4k는 그 private/internal 상태를
  호출하지 않는다. 대신 단건 helper가 public `writeValues`를 잠시 비우고
  조건부 update를 실행해 interceptor가 같은 Entity를 재귀 batch flush하지 않게
  한다. 성공하면 public `storeWrittenValues()` 또는 `refresh(false)`로 상태를
  확정하고, 실패하면 원래 pending writes를 복원한다.
- `EntityHook`의 public `Transaction.registerChange`를 사용해 성공한 update만
  Updated lifecycle event로 등록한다.

이 방식은 사전 `SELECT/COUNT` 후 `super.flush()`를 사용하지 않는다. UPDATE가
실패한 경우의 version 조회는 stale conflict와 missing row를 구분하기 위한 사후
진단이며, 원자적 갱신 조건을 대신하지 않는다.

## 공개 API

### VersionedEntity 계약

```kotlin
interface VersionedEntity<V : Comparable<V>> {
    val versionColumn: Column<V>
    val version: V
    fun nextVersion(currentVersion: V): V
}
```

`version`은 column delegate가 제공하는 읽기 전용 값이며 호출자가
`writeValues`에 직접 version을 넣지 않는다. `nextVersion`은 Int/Long/custom
monotonic policy를 호출자가 명시하고, helper는 `nextVersion > expectedVersion`
을 검증한다.

### Entity base와 단건 flush

```kotlin
abstract class VersionedEntityBase<ID : Any, V : Comparable<V>>(
    id: EntityID<ID>,
    final override val versionColumn: Column<V>,
) : Entity<ID>(id), VersionedEntity<V> {
    final override fun flush(batch: EntityBatchUpdate?): Boolean
}
```

새 Entity는 upstream `super.flush(batch)`로 INSERT하고, 저장된 Entity는
`flushVersionedEntity()` 경로를 사용한다. `writeValues`가 비어 있으면 false를
반환하며 SQL을 실행하지 않는다.

### 감사 통합 base

```kotlin
abstract class VersionedAuditableEntity<ID : Any, V : Comparable<V>>(
    id: EntityID<ID>,
    final override val versionColumn: Column<V>,
    final val updatedAtColumn: Column<Instant?>,
) : VersionedEntityBase<ID, V>(id, versionColumn), Auditable
```

수정 flush 직전에 `UserContext.getCurrentUser()`를 `updatedBy` pending write로
넣고, SQL body에 `updatedAtColumn = CurrentTimestamp`를 추가한다. 성공 후에는
`refresh(false)`로 DB가 결정한 timestamp와 next version을 다시 읽는다. INSERT의
`createdBy`와 DB default `createdAt`은 기존 audit 계약을 따른다.

## 원자적 갱신 흐름

```text
pending Entity writes
        |
        v
UPDATE table
   SET business columns = ..., updatedBy = ..., updatedAt = CURRENT_TIMESTAMP,
       version = nextVersion
 WHERE id = entity.id AND version = expectedVersion
        |
        +-- affected = 1 --> cache state 확정 + Updated event
        |
        +-- affected = 0 --> SELECT version WHERE id = entity.id
                              |
                              +-- no row --> OptimisticLockMissingRowException
                              +-- row    --> OptimisticLockConflictException
```

충돌 또는 SQL 예외에서는 pending business/audit writes를 복원하고 version을
증가시키지 않는다. 호출자는 `refresh(false)`로 최신 상태를 읽거나 transaction을
rollback한 뒤 retry해야 한다. helper는 transaction을 생성·commit·rollback하지
않고 `CancellationException`을 변환하지 않는다.

## Entity cache와 batch 경계

- 명시적 `entity.flush()`만 version predicate를 보장한다.
- persisted versioned Entity가 `EntityCache`의 `EntityBatchUpdate` 경로에 들어오면
  `UnsupportedOperationException`을 던진다. batch SQL은 각 행의 expected
  version 조건을 표현할 수 없기 때문이다.
- 사용자는 다른 statement 또는 transaction commit 전에 versioned Entity의
  단건 flush를 완료해야 한다. 여러 versioned Entity의 bulk flush는 별도 API/이슈
  범위다.
- no-op flush는 `false`를 반환하고 cache/writeValues를 변경하지 않는다.

## 검증 설계

DAO fixture는 H2를 기본으로 하고 기존 `TestDB.enabledDialects()` 규칙으로 지원
JDBC dialect를 순차 검증한다.

1. 두 Entity가 같은 row/version을 읽고 경쟁할 때 첫 flush만 성공한다.
2. winner는 business field, version, `updatedBy`, DB `updatedAt`을 함께 확정한다.
3. loser는 `OptimisticLockConflictException`의 expected/actual version을 받고,
   Entity cache identity, 기존 version, pending `writeValues`를 보존한다.
4. 삭제되거나 없는 ID는 `OptimisticLockMissingRowException`을 던진다.
5. no-op flush는 false이며 SQL과 audit 필드를 변경하지 않는다.
6. persisted Entity의 commit-time `EntityBatchUpdate`는 명시적 제한 예외를 낸다.
7. `refresh(false)` 후 증가한 version으로 retry하면 정상적으로 성공한다.
8. `checkKotlinAbi`/`checkProductionAbi`, detekt, DAO module tests, README/KDoc
   parity, `git diff --check`를 완료한다.

## 제외 범위

- JPA `@Version` 전체 lifecycle 및 자동 retry
- Exposed private/internal field·lifecycle flag의 reflection 또는 우회 수정
- 행별 version predicate를 지원하지 않는 `EntityBatchUpdate`의 암묵적 fallback
- 새 dependency/module 및 consumer workshop 예제 (후속 linked issue)

