# #1012 감사 필드를 포함한 낙관적 갱신 교훈

## 맥락

Issue [#1012](https://github.com/bluetape4k/bluetape4k-exposed/issues/1012)는
JDBC와 R2DBC `Auditable*Repository`가 version 검증, 업무 필드 변경, 감사 필드
변경을 하나의 조건부 `UPDATE`로 처리하도록 확장하는 작업이다. 선행
[#1005](https://github.com/bluetape4k/bluetape4k-exposed/issues/1005)의
`updateByIdOptimistic` 구현과 [#1011](https://github.com/bluetape4k/bluetape4k-exposed/issues/1011)의
`VersionedRecord` 계약을 재사용하고, DAO `Entity.flush()` 통합은 후속
[#1013](https://github.com/bluetape4k/bluetape4k-exposed/issues/1013) 범위로 남겼다.

## 발견과 교정

### RED 단계의 경로 경계 실수

첫 RED fixture 패치는 절대 경로를 작성하는 과정에서 격리 worktree가 아닌
canonical `develop` checkout에 생성되었다. `git status`와 파일 경로를 즉시
대조해 네 개의 새 파일이 모두 미추적이고 작업 소유 파일임을 확인한 뒤,
canonical 파일을 제거하고 같은 내용을 feature worktree에 다시 생성했다.

다음부터는 patch 경로에 `.worktrees/<branch>/`가 포함되는지와 canonical
checkout의 `git status --short`를 RED mutation 직후 확인한다. receipt의
mutation-check는 통과했더라도 실제 변경 경로를 대신 검증하지 않으므로,
worktree path read-back을 별도 증거로 남긴다.

### rollback 테스트의 transaction 경계 오해

GREEN 첫 실행에서 JDBC rollback 테스트가 H2, PostgreSQL, MySQL V8 모두
`NoSuchElementException: Collection is empty`로 실패했다. 테스트가 같은
transaction에서 INSERT와 winner update를 수행한 뒤 `rollback()`했기 때문에
검증 대상 winner row까지 되돌아간 것이 원인이었다. R2DBC 테스트에도 같은
오류 가능성이 있었다.

INSERT와 winner update 뒤 `commit()`해 승자의 상태를 기준 transaction에
고정하고, stale conflict 뒤 caller-owned `rollback()`을 실행하도록 테스트를
수정했다. 수정 후 두 backend 모두 12개 targeted parameterized case가 H2,
PostgreSQL, MySQL V8에서 통과했다.

## 결정

1. `AuditableJdbcRepository`와 `AuditableR2dbcRepository`에
   `auditedUpdateByIdOptimistic(id, versionColumn, expectedVersion, nextVersion,
   updatedBy, updateStatement)`를 추가한다. `updatedBy`의 기본값은 기존
   `UserContext.getCurrentUser()` 경계를 따른다.
2. `VersionedRecord<V>`를 받는 constrained top-level record overload를 별도로
   제공한다. 기본 키는 `extractId(record)`, 기준 version은 `record.version`,
   다음 version은 호출자 인자로 분리한다.
3. 두 overload는 기존 `updateByIdOptimistic` ID 구현에 위임한다. 따라서 ID와
   expected version 조건, next version 대입, stale/missing 예외 진단이 한
   구현 경로에 남고 audit column은 성공한 동일 UPDATE에서만 기록된다.
4. callback은 업무 컬럼만 설정한다. version·`updatedBy`·`updatedAt`은 helper가
   소유하며, helper는 transaction·commit·rollback·retry를 만들지 않는다.
   R2DBC cancellation도 기존 suspend lifecycle로 전파한다.
5. `AuditableIdTable` 자체에 version column을 추가하지 않는다. version schema는
   호출자가 선언하고, DAO flush 자동 증가와 audit 통합은 #1013에서 설계한다.

## 검증

- RED: JDBC와 R2DBC targeted Gradle test가 production API를 수정하기 전에
  `Unresolved reference 'auditedUpdateByIdOptimistic'`로 실패했다.
- GREEN JDBC: `AuditableJdbcRepositoryOptimisticLockingTest` 12 passing,
  H2/PostgreSQL/MySQL V8.
- GREEN R2DBC: `AuditableR2dbcRepositoryOptimisticLockingTest` 12 passing,
  H2/PostgreSQL/MySQL V8.
- Production compile: `:bluetape4k-exposed-jdbc:compileKotlin`과
  `:bluetape4k-exposed-r2dbc:compileKotlin`이 `BUILD SUCCESSFUL`로 완료됐다.
- 회귀 테스트는 성공, stale conflict, missing row, conflict 후 업무·감사 필드
  불변, caller rollback 경계를 확인한다.
- detekt: JDBC/R2DBC 모두 통과.
- 모듈 전체 테스트: JDBC `632 passing, 20 pending`, R2DBC `449 passing, 17 pending`으로
  두 Gradle task가 성공했다.
- ABI: `checkKotlinAbi`가 양 모듈에서 통과했고, API baseline에는 의도한
  `auditedUpdateByIdOptimistic` member/extension만 추가했다.
- inline 7-Tier review: P0/P1/P2/P3 모두 0이며 독립 reviewer는 단일 개발자
  정책에 따라 실행하지 않았다.
- hosted CI와 PR exact-head 검증은 PR 생성 뒤 fresh evidence로 남긴다.

## 재발 방지 규칙

- 격리 worktree 작업에서는 mutation 직후 canonical checkout과 feature
  worktree 각각의 `git status --short`를 확인하고, 새 파일의 절대 경로를
  receipt write scope와 대조한다.
- rollback 테스트는 rollback 전에 검증 대상 상태가 외부 transaction에서
  commit되었는지 확인한다. 같은 transaction의 fixture setup을 rollback 뒤
  조회할 수 있다고 가정하지 않는다.
- 감사 optimistic API는 기존 원자적 optimistic update 구현에 위임하고,
  stale/missing 예외와 audit 불변성을 양 backend의 같은 fixture 계약으로
  검증한다.
- public generic overload를 추가할 때는 RED 컴파일 결과, constrained
  extension의 타입 추론, `checkKotlinAbi`를 함께 확인한다.

## Lesson DoD

- [x] SPW-01: Exposed 유지보수자를 독자로 정하고 path-boundary/rollback 오류,
  source paths, exact compiler/test evidence를 식별했다.
- [x] SPW-02: 맥락, 발견과 교정, 결정, 검증, 재발 방지 규칙을 포함했다.
- [x] SPW-03: 한국어 기술 문체를 적용하고 코드·식별자·예외명·명령을 보존했다.
- [x] SPW-04: 현재 source, targeted test output, receipt RED evidence와 내용이
  일치하는지 확인했다. 최종 ABI/CI 주장은 아직 미확정으로 표시했다.
- [x] SPW-05: 최종 Markdown을 읽고 링크·코드 토큰·검증 범위·남은 gate를
  재확인했다.

## DoD Status

- 구현 및 targeted 회귀: `PASS`
- KDoc/EN·KO README: `PASS`
- ABI/detekt/전체 모듈 검증: `PASS`
- inline 7-Tier review: `PASS (P0=0, P1=0; 독립 reviewer 생략)`
- PR·CI·merge·canonical closeout: `PENDING`
