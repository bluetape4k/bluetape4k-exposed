# 이슈 #1013 DAO 낙관적 잠금 교훈

## 상황

Exposed 1.6.1 DAO `Entity.flush()`에는 `id`와 version을 함께 조건으로 넣는 public 단건 API가 없었다. `EntityBatchUpdate`는 행마다 다른 version predicate를 표현하지 않으므로, 기존 batch 경로를 그대로 사용하면 낙관적 잠금 계약을 보장할 수 없다. 동시에 `Auditable`의 `updatedBy`와 DB `updatedAt`을 version 증가와 같은 SQL에 넣어야 했다.

## 결정

- `VersionedEntity<V>`에 version column, 읽은 version, 호출자 정의 `nextVersion`을 둔다.
- `VersionedEntityBase`는 pending `writeValues`를 복사한 뒤 잠시 비우고, `id AND version` 조건부 UPDATE를 실행한다. 성공할 때만 `storeWrittenValues()`와 `Transaction.registerChange`를 호출하고, 실패하면 pending write를 복원한다.
- `VersionedAuditableEntity`는 같은 UPDATE body에 `updatedBy`와 `CurrentTimestamp`를 추가하고 성공 후 `refresh(false)`로 DB timestamp와 version을 다시 읽는다.
- persisted `EntityBatchUpdate`는 ID-only update로 조용히 fallback하지 않고 `UnsupportedOperationException`으로 차단한다. transaction, rollback, retry, cancellation은 caller가 소유한다.

## 놓치기 쉬운 점

첫 구현에서는 batch flush가 호출될 때 `EntityCache`가 update queue를 정리한 뒤 `Entity.flush(batch)`를 호출할 수 있다는 점을 놓쳤다. 관리 캐시 검사를 먼저 수행하면 batch 제한 예외가 아니라 `IllegalStateException`이 노출된다. 따라서 pending write가 있는 persisted batch는 관리 캐시 검사보다 먼저 명시적으로 거부해야 한다.

또한 interceptor 재귀를 피하려고 public `writeValues`를 비우는 동안에는 성공·실패 양쪽의 state 복원이 필요하다. UPDATE가 0행일 때 진단 SELECT가 실패해도 pending write가 사라지지 않도록 catch 경계를 좁혀 유지했다. detekt의 함수 크기와 예외 규칙은 lifecycle 단계를 별도 helper로 나누는 신호로 사용했다.

## 결과와 검증

- `EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-dao:test --tests 'io.bluetape4k.exposed.dao.versioned.VersionedEntityTest' --rerun-tasks --no-build-cache --no-daemon`: 6개 통과.
- `EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-dao:test --rerun-tasks --no-build-cache --no-daemon`: 102개 통과, 12개 pending, `BUILD SUCCESSFUL`.
- `./gradlew :bluetape4k-exposed-dao:compileKotlin :bluetape4k-exposed-dao:compileTestKotlin --no-build-cache --no-daemon`: 통과.
- `./gradlew :bluetape4k-exposed-dao:detekt :bluetape4k-exposed-dao:checkKotlinAbi --no-build-cache --no-daemon`: 통과.
- `git diff --check`: 통과. `checkProductionAbi`는 이 모듈에 등록되지 않아 N/A다. PostgreSQL/MySQL Testcontainers와 hosted CI는 PR exact head에서 확인해야 한다.

## 다음 guard

1. Exposed 버전을 올릴 때 `Entity.flush`, `EntityCache`, `EntityBatchUpdate`, `Entity.writeValues`의 public 계약을 upstream source와 다시 대조한다.
2. versioned DAO fixture에는 success, stale conflict, missing row, refresh/retry, no-op, batch 거부를 함께 유지한다.
3. batch lifecycle 순서가 바뀌면 관리 캐시 검사보다 앞선 명시적 제한과 예외 타입을 먼저 검증한다.
4. pending state를 잠시 비우는 helper는 SQL 예외와 cancellation을 포함한 모든 failure 경로에서 원상 복구되는지 확인한다.
5. public API 변경은 `updateKotlinAbi`와 `checkKotlinAbi`, EN/KO README parity, exact-head CI를 하나의 delivery gate로 묶는다.

## Writer gate

- SPW-01: PASS — Exposed 1.6.1 DAO flush와 batch 경계, 구현 중 발견한 ordering/detekt 문제, 명령·테스트 증거를 고정했다.
- SPW-02: PASS — 상황, 결정, 놓치기 쉬운 점, 결과, 다음 guard를 기록했다.
- SPW-03: PASS — 한국어 기술 문체와 일관된 `pending write`, `batch flush`, `관리 캐시` 용어를 사용하고 API·명령·환경 변수 token을 보존했다.
- SPW-04: PASS — `VersionedEntity.kt`, `VersionedEntityTest.kt`, ABI, detekt, Gradle 결과와 lesson claim을 대조했다.
- SPW-05: PASS — 최종 Markdown을 읽어 제목·목록·명령·수치·잔여 검증 경계를 확인했고 `git diff --check`가 통과했다.

## Korean naturalness gate

- KO-01~KO-07: PASS — 사실과 식별자를 보존하고 문장을 기술 register로 다듬었으며, `audit-korean-terms.mjs --json`은 `findings: []`를 반환했다.
