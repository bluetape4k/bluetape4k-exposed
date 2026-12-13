# Issue #1014 구현 코드 리뷰

## 검토 범위와 기준

- 저장소: `bluetape4k/bluetape4k-exposed`
- 기준: `origin/develop` / `b5726ed34f85fb56b005dc4f355bd78653ce27a2`
- 대상: MySQL InnoDB `REPEATABLE READ`에서 낙관적 잠금 충돌의 `actualVersion`
  진단을 `SELECT FOR UPDATE` current read로 보완한 JDBC/R2DBC 구현과 회귀 테스트
- 함께 검토한 공개 문서: core 예외 KDoc, JDBC/R2DBC repository KDoc, JDBC/R2DBC
  영어·한국어 README, 기존 #1005 lesson
- 요구사항: 원자적 조건부 UPDATE, missing-row/version-conflict 구분, 호출자 소유
  transaction·rollback, 기존 API/ABI를 유지하면서 stale diagnostic을 재현하고
  수정한다.
- 검토 방식: 현재 task worktree의 base 대비 전체 diff를 읽고, 변경 심볼의 주변
  fixture·transaction 구현과 upstream `MysqlDialect` 계층을 대조했다. PR/CI/merge
  상태는 이 로컬 리뷰의 근거로 사용하지 않았다.

## Stage 1 — 사양 및 원인 적합성

사양을 충족한다. JDBC와 R2DBC 모두 조건부 UPDATE가 0행인 경우에만 진단 조회를
수행하고, `currentDialect is MysqlDialect`에서 `forUpdate()`를 사용해 MySQL
consistent-read snapshot 대신 locking current read를 수행한다. 그 밖의 dialect는
기존 일반 SELECT 경로를 유지한다. 예외의 missing-row 분기, caller-owned transaction,
rollback 및 retry 책임은 변경하지 않았다.

두 회귀 테스트는 다음 순서를 deterministic하게 고정한다.

1. `REPEATABLE_READ` transaction이 version 0을 먼저 읽는다.
2. 별도 fixture의 winner가 version 1과 business data를 commit한다.
3. stale transaction의 조건부 UPDATE가 실패하고 `actualVersion == 1`을 검증한다.
4. stale transaction을 rollback한 뒤 winner의 data/version을 확인한다.

수정 전에는 JDBC/R2DBC 각각 의도한 `actualVersion == 1` assertion만
`Expected <0> to equal to <1>`로 실패했고, 수정 후 MySQL 8 테스트가 통과했다는
작업 증거와 구현 diff의 인과가 일치한다. 새로운 fallback이 오류를 숨기거나 실패
증거를 제거하지 않는다.

## Stage 2 — 품질·호환성·보안 검토

### 동시성 및 transaction

- `SELECT FOR UPDATE`는 caller transaction 안에서 수행되고 lock 수명이 KDoc/README에
  명시되어 있다.
- winner commit 이전에 stale UPDATE가 실행되지 않도록 `CompletableDeferred`와
  `CountDownLatch`를 사용하며, `Thread.sleep` 기반 경쟁을 추가하지 않는다.
- JDBC/R2DBC fixture가 별도 key로 물리 DB를 공유하되 각 transaction을 분리하고,
  callback 정상 종료 시 commit 및 stale callback의 명시적 rollback을 기존 fixture
  계약에 맡긴다.

### API/ABI 및 dialect 경계

- 공개 method signature와 예외 타입은 변경하지 않고, `MysqlDialect` import와 local
  query 선택만 추가했다.
- `actualVersion` KDoc은 MySQL current read와 다른 dialect의 isolation 의존성을
  분리해 설명한다.
- upstream Exposed source에서 `MariaDBDialect : MysqlDialect`인 점은 확인했다.
  현재 구현은 MariaDB에도 `forUpdate()` 경로를 적용하지만, 이 변경의 테스트와
  README는 MySQL 8 범위만 다룬다. MariaDB를 별도 지원하지 않는 현재 issue 범위에서는
  동작 결함으로 판정하지 않았고, 향후 MariaDB를 공식 지원 대상으로 명시할 때는
  별도 fixture와 문서 범위 검토가 필요하다.

### 보안·품질 패턴

- 동적 SQL 문자열 조합, 사용자 입력 SQL, credential/secret, 새 예외 삼킴 또는
  silent default가 없다.
- 변경 파일에서 `println`/`console.log`, 빈 `catch`, TODO/FIXME를 검색했고 신규
  문제는 발견하지 못했다. `ast-grep`의 `println` 결과는 변경하지 않은 기존
  KDoc 예시뿐이다.
- `git diff --check`가 통과했다. LSP 진단 전용 명령은 이 reviewer runtime에
  제공되지 않았으므로 실제 `compileKotlin`, module ABI, production/test-source
  Detekt 결과를 타입·정적 검증 근거로 사용한다.

## 검증 근거

- MySQL 8 JDBC optimistic locking test: 15 tests, failures/errors/skipped 0
- MySQL 8 R2DBC optimistic locking test: 16 tests, failures/errors/skipped 0
- PostgreSQL profile: JDBC 14 pass + MySQL-only regression 1 skip; R2DBC 15 pass +
  MySQL-only regression 1 skip
- core/JDBC/R2DBC `checkKotlinAbi`: `BUILD SUCCESSFUL`
- core/JDBC/R2DBC production `detekt`: `BUILD SUCCESSFUL`
- JDBC/R2DBC `detektTestSourceSet`: `BUILD SUCCESSFUL`
- core/JDBC/R2DBC `compileKotlin`: `BUILD SUCCESSFUL`
- `git diff --check`: PASS

## Findings

- CRITICAL: 0
- HIGH: 0
- MEDIUM: 0
- LOW: 0

MariaDB의 상속으로 인해 조건부가 MySQL 외 dialect까지 포함할 수 있다는 점은
관찰했지만, 현재 issue의 MySQL 전용 범위에서 안전한 locking-read 동작을 우회하거나
실패를 숨기는 결함으로 보지 않았다. 공식 MariaDB 지원을 추가할 때 별도 검증하는
후속 주의사항이며 현재 merge blocker가 아니다.

## 판정

**APPROVE — P0=0, P1=0, P2=0, P3=0.**

로컬 구현 diff 기준으로 사양·원인 수정·transaction ownership·API/ABI·문서 경계를
확인했다. 이 판정은 hosted CI, GitHub review/thread read-back 또는 merge 완료를
주장하지 않으며, 해당 절차는 PR exact head에서 별도로 확인해야 한다.
