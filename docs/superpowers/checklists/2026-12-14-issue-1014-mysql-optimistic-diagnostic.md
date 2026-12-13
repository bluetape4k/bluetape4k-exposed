# #1014 MySQL REPEATABLE READ 진단 수정 점검표

## 범위와 기준

- 유형: **Type C 버그 수정**
- 저장소: `bluetape4k/bluetape4k-exposed`
- 이슈: [#1014](https://github.com/bluetape4k/bluetape4k-exposed/issues/1014)
- 연결: Epic #1003, 구현 #1005, 검토한 PR #1010
- 승인된 PR 대상: `bluetape4k-exposed:develop` ← `fix/issue-1014-mysql-optimistic-diagnostic`
- 기준 SHA: `b5726ed34f85fb56b005dc4f355bd78653ce27a2`
- 격리 worktree: `.worktrees/fix/issue-1014-mysql-optimistic-diagnostic`
- 작업 원칙: MySQL 8 REPEATABLE READ 재현을 먼저 RED로 확인한다. 진단 조회가 안전하게 최신 version을 보장할 수 있는지 확인하고, 불가능하면 관찰된 snapshot 값의 한계를 공개 계약에 명시한다. 충돌 탐지, missing-row 구분, 호출자 소유 transaction/rollback은 유지한다.
- 병합: exact-head merge-ready 보고 후 새 승인 전까지 보류한다.

## Router checklist

- [x] **WF-00 — AGENTS 기준 확인**
  - **Action:** 사용자, workspace, repository 및 task worktree의 기준 정보를 순서대로 읽는다.
  - **Evidence:** `/Users/debop/.codex/AGENTS.md`, `.github/docs/workspace/AGENTS.md`, `AGENTS.md`; task worktree의 `AGENTS.md` SHA-256은 `4247a8acecb5c786fce622a2fdcf0a2295be6a39041ae0b3c6cc04a6afdf5c60`이다.
  - **Failure:** 기준 파일 누락 또는 범위 충돌 시 구현을 중단한다.
- [x] **WF-01 — 작업 분류**
  - **Action:** 재현 가능한 오류와 최소 수정 범위를 분류한다.
  - **Evidence:** Type C; `actualVersion` 진단이 MySQL REPEATABLE READ snapshot에 뒤처질 수 있는 결함이다.
  - **Failure:** 재현과 원인이 불명확하면 수정을 보류한다.
- [x] **WF-02 — 첫 실행 계획**
  - **Action:** 각 단계의 작업과 Expected DoD를 사용자에게 제시한다.
  - **Evidence:** 승인된 계획의 저장소, base, head, PR 및 merge-ready 종료점을 명시했다.
  - **Failure:** 승인되지 않은 범위는 실행하지 않는다.
- [x] **WF-03 — 계획 승인**
  - **Action:** 정확한 실행 계획의 명시적 승인을 확인한다.
  - **Evidence:** 사용자가 계획에 `승인`으로 답했다.
  - **Failure:** 승인 범위가 불명확하면 읽기 전용 상태를 유지한다.
- [x] **WF-04 — 실행 계약 로드**
  - **Action:** Type C, 공통 gate, Kotlin 및 Exposed 참조를 구현 전에 읽는다.
  - **Evidence:** `bluetape-bugfix`, `bluetape-kotlin-patterns`, `ecc-kotlin-exposed`, testing, lifecycle, compatibility, checklist, systematic-debugging, TDD 참조를 읽었다.
  - **Failure:** 해당 참조를 읽지 못하면 구현을 중단한다.
- [x] **WF-04A — machine receipt 시작**
  - **Action:** helper로 현재 세션과 task worktree에 bound된 Type C run을 초기화하고 승인·시작한다.
  - **Evidence:** 현재 run `20261213T152734Z-5e2f04dd`, component `issue-1014`, 상태 `running`; `mutation-check`가 12개 대상 경로를 확인했다. 오타가 있던 이전 receipt는 보존 후 취소했다.
  - **Failure:** 검증된 단일 running receipt와 대상 경로가 없으면 코드 변경을 막는다.
- [x] **WF-05 — gate 순서 준수**
  - **Action:** 이 점검표와 `common-gates.md`의 의존 순서대로 증거를 기록한다.
  - **Evidence:** RED gate를 순서대로 완료했다. MySQL 8 JDBC/R2DBC 재현은 각각 현재 API의 `actualVersion=0`으로 실패했다. 나머지 gate의 fresh 명령·결과를 아래 구현 증거에 계속 기록한다.
  - **Failure:** 미완료 선행 gate의 종속 작업을 중단한다.
- [x] **WF-06 — 실패 gate 복구**
  - **Action:** 잘못된 입력이나 실패를 보존하고 원인을 고친 뒤 관련 증거를 다시 확인한다.
  - **Evidence:** 이전 expected-head 입력 오류와 receipt 요약 오타를 보존·취소하고 새 run을 검증했다. canonical lesson 경로 오지정도 task worktree에 변경을 옮기고 해당 파일을 기준 HEAD로 복원한 뒤 clean 상태로 재확인했다.
  - **Failure:** receipt 손상이나 재현되지 않은 복구는 BLOCKED로 기록한다.

## 공통 gate

- [x] **CG-01 — 기준 정보 재확인**
  - **Action:** 승인 계획, issue, 기준 브랜치, 작업 상태와 diff를 재확인한다.
  - **Evidence:** #1014 OPEN, assignee `debop`, milestone `2.2.0`; canonical `develop`과 `origin/develop`이 기준 SHA에서 일치한다.
  - **Failure:** 기준 또는 승인 drift가 있으면 변경을 보류한다.
- [x] **CG-02 — 이력과 현재 근거 확인**
  - **Action:** GNO 이력에서 관련 implementation과 lesson을 검색하고 GitHub 상태와 대조한다.
  - **Evidence:** `bluetape4k-github` 검색은 직접 결과가 없었고, `bluetape4k-docs`에서 `2026-12-13-issue-1005-mysql-repeatable-read-diagnostic.md`를 확인했다. live #1014/#1003 상태도 재조회했다.
  - **Failure:** live 상태 또는 선행 교훈을 확인할 수 없으면 영향을 받는 결정을 보류한다.
- [x] **CG-03 — 사용자 작업과 격리 보호**
  - **Action:** 별도 semantic branch/worktree에서만 구현한다.
  - **Evidence:** 구현은 `fix/issue-1014-mysql-optimistic-diagnostic` task worktree에 있다. lesson 경로를 한 차례 canonical checkout으로 잘못 지정했으나 해당 파일의 변경만 기준 HEAD로 복원했고 현재 canonical checkout은 clean이다. 기존 worktree는 건드리지 않았다.
  - **Failure:** 범위 밖의 dirty/unmerged work를 수정하거나 제거하지 않는다.
- [x] **CG-04 — 언어 및 경계 정책**
  - **Action:** 공개 KDoc·README는 한국어/영어 쌍으로 갱신하고 내부 문서는 한국어로 작성한다.
  - **Evidence:** task scope는 JDBC/R2DBC repository, 해당 테스트와 공개 문서로 제한한다.
  - **Failure:** locale parity 또는 승인 범위를 벗어난 변경을 차단한다.
- [x] **CG-05 — 기존 패턴 재사용**
  - **Action:** repository, fixture, assertions, transaction 및 upstream Exposed API의 기존 패턴을 확인한다.
  - **Evidence:** JDBC/R2DBC optimistic locking test와 `writerFixture` 경로를 확인했다. 새 의존성은 계획하지 않았다.
  - **Failure:** 기존 helper를 조사하지 않은 새 추상화·의존성은 추가하지 않는다.
- [x] **CG-06 — 공개 계약 및 문서 입증**
  - **Action:** 예외 KDoc, JDBC/R2DBC KDoc과 양언어 README가 테스트된 진단 계약과 일치하도록 갱신한다.
  - **Evidence:** MySQL current-read 경계와 행 lock 수명을 exception/repository KDoc 및 JDBC/R2DBC EN/KO README에 반영했다. 최종 패리티 점검은 CG-10에서 재확인한다.
  - **Failure:** 최신값 보장 여부를 과장하거나 문서 없이 공개 동작을 바꾸지 않는다.
- [x] **CG-07 — 회귀 동작 증명**
  - **Action:** 새 테스트 RED 후 최소 수정으로 GREEN을 확인하고 API·ABI 및 관련 진단을 실행한다.
  - **Evidence:** MySQL 8 JDBC 15/15, R2DBC 16/16. PostgreSQL 실행에서 JDBC 14 pass + MySQL-only 1 skip, R2DBC 15 pass + MySQL-only 1 skip. core/JDBC/R2DBC `checkKotlinAbi`와 production `detekt` 통과.
  - **Failure:** setup 오류 또는 retry-only 성공을 동작 증거로 세지 않는다.
- [x] **CG-08 — 실DB 검사 직렬화**
  - **Action:** Testcontainers/MySQL JDBC와 R2DBC 검증을 순차 실행한다.
  - **Evidence:** Docker/Colima를 확인하고 MySQL 8 JDBC/R2DBC RED 및 GREEN 테스트를 순차 실행했다. PostgreSQL 설정 테스트에서 두 모듈의 실패는 없고 MySQL 전용 regression 각각 1개가 assumption으로 skip됐다. 격리 실행은 `DOCKER_HOST=unix:///Users/debop/.colima/default/docker.sock`, `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock`로 연결했다.
  - **Failure:** 병렬 실행으로 오염된 결과는 폐기하고 직렬 재검증한다.
- [x] **CG-09 — lesson 판단**
  - **Action:** 기존 #1005 lesson이 재발 규칙을 충분히 담는지 확인하고 새 교훈 여부를 결정한다.
  - **Evidence:** 새 반복 규칙을 별도 추가하지 않고 기존 #1005 lesson에 #1014의 MySQL current read, lock 수명, 다른 dialect isolation 경계와 RED/GREEN 결과를 추가했다.
  - **Failure:** 새 반복 가능 규칙을 발견하면 lesson 없이 PR 완료로 진행하지 않는다.
- [x] **CG-10 — PR 전 최종 증명**
  - **Action:** 최종 diff, 테스트, diagnostics, P0/P1, lesson과 Kotlin checklist를 재검증한다.
  - **Evidence:** 최종 worktree diff와 `git diff --check`를 확인했다. 독립 리뷰 [report](../reviews/2026-12-14-issue-1014-mysql-optimistic-diagnostic.md)는 `APPROVE; P0=0/P1=0/P2=0/P3=0`; MySQL 8 회귀, PostgreSQL 호환성, ABI, production/test-source Detekt 및 lesson writer gate가 통과했다.
  - **Failure:** 범위 밖 변경이나 P0/P1이 남으면 PR 진행을 보류한다.
- [x] **CG-11 — PR 생성 권한 확인**
  - **Action:** PR 대상 repository/base/head/action을 승인 계획과 대조한다.
  - **Evidence:** 사용자가 `bluetape4k-exposed:develop` 대상 `fix/issue-1014-mysql-optimistic-diagnostic` PR 생성과 CI 실행을 승인했다.
  - **Failure:** 승인되지 않은 repository/base/head로 PR을 만들지 않는다.
- [x] **CG-12 — 정확한 head 게시**
  - **Action:** 검증된 task branch head만 origin에 게시한다.
  - **Evidence:** `6072cfbabaa674db8b4a2c6964e23535223c27db`를 origin feature branch에 push했고, remote branch read-back SHA가 local HEAD와 일치했다. 후속 checklist commit은 같은 branch에서 별도로 검증한다.
  - **Failure:** 예상 밖 remote history 또는 dirty diff가 있으면 push를 중단한다.
- [x] **CG-12A — PR 직전 기준 갱신**
  - **Action:** PR 생성 직전에 AGENTS, workflow, issue metadata 및 PR 규칙을 다시 읽는다.
  - **Evidence:** PR 직전 workspace/repository `AGENTS.md`, approved plan, issue #1014, Epic #1003, base `origin/develop`을 다시 확인했다. #1014는 OPEN, assignee `debop`, milestone `2.2.0`, labels `bug`/`documentation`/`test`; task head `d2bc7c2860a2979d3a9ba158187d53a7e2ab7695`가 `origin/develop` `b5726ed34f85fb56b005dc4f355bd78653ce27a2` 위의 단일 commit이며 해당 head의 기존 PR은 없다.
  - **Failure:** 새 기준을 반영하기 전 PR을 만들지 않는다.
- [x] **CG-13 — PR 생성 및 read-back**
  - **Action:** Korean body로 #1014에 연결한 PR을 만들고 metadata를 확인한다.
  - **Evidence:** [PR #1015](https://github.com/bluetape4k/bluetape4k-exposed/pull/1015), base `develop`, head `fix/issue-1014-mysql-optimistic-diagnostic`; PR head는 최초 게시 SHA와 일치했다. assignee `debop`, milestone `2.2.0`, labels `bug`/`documentation`/`test`; `Fixes #1014`와 마지막 `## DoD Status`를 live read-back했다.
  - **Failure:** 연결·metadata 오류를 고치기 전 CI 진행을 막는다.
- [ ] **CG-14 — exact-head CI 및 리뷰**
  - **Action:** exact-head CI, 리뷰/스레드, 독립 최종 코드 리뷰, 적용 artifact를 확인한다.
  - **Evidence:** single-developer lane의 human-review subgate는 `N/A`; CI와 최종 코드 리뷰는 별도로 완료하며 P0/P1=0을 확인한다.
  - **Failure:** 실패·stale CI, 미해결 blocker 또는 P0/P1이 남으면 merge-ready를 보류한다.
- [ ] **CG-15 — merge-ready 보고**
  - **Action:** PR/head 및 gate count를 대조해 merge-ready 보고를 작성한다.
  - **Evidence:** `Required checks: X/Y; N/A: N; Blocked: 0`, exact head와 남은 gate 목록.
  - **Failure:** 누락된 증거를 복구하고 merge approval을 요청하지 않는다.
- [ ] **CG-16 — 최신 merge 승인**
  - **Action:** CG-15 보고 후 현재 exact head에 대한 새 명시 승인을 받는다.
  - **Evidence:** 승인 시점과 대상 head.
  - **Failure:** 승인 전 merge하지 않는다.
- [ ] **CG-17 — merge 및 read-back**
  - **Action:** 승인된 방식으로 merge하고 merge SHA와 issue 상태를 확인한다.
  - **Evidence:** live MERGED 상태와 merge commit SHA.
  - **Failure:** head/check 불일치나 merge 오류 시 중단하고 진단한다.
- [ ] **CG-17A — canonical 동기화**
  - **Action:** 승인된 merge 뒤 canonical `develop`을 merged base와 동기화한다.
  - **Evidence:** local/remote SHA 및 merge ancestry.
  - **Failure:** dirty canonical checkout을 덮어쓰지 않는다.
- [ ] **CG-17B — task 정리**
  - **Action:** merge 확인 뒤 task-owned worktree/branch만 보수적으로 정리한다.
  - **Evidence:** merge ancestry와 삭제 대상 read-back.
  - **Failure:** unmerged 또는 범위 밖 worktree/branch를 제거하지 않는다.
- [ ] **CG-18 — canonical GNO 색인**
  - **Action:** 필요한 committed lesson을 canonical integration checkout에서 색인한다.
  - **Evidence:** sync와 cleanup 이후 검색 결과.
  - **Failure:** task worktree에서 canonical 색인으로 보고하지 않는다.

## Type C bugfix gate

- [x] **C-01 — 결함과 원인 증명**
  - **Action:** snapshot을 먼저 연 실패 트랜잭션, 승자 commit, 조건부 UPDATE, 진단 SELECT의 인과 관계를 재현한다.
  - **Evidence:** MySQL 8에서 선행 `REPEATABLE READ` read 뒤 승자가 version 1을 commit하고 패자의 조건부 UPDATE가 0행을 반환했다. 기존 진단 SELECT의 `actualVersion=0` assertion이 JDBC/R2DBC 각각 실패했다. 영향 심볼은 `JdbcRepository.updateByIdOptimistic` 및 `R2dbcRepository.updateByIdOptimistic`이다.
  - **Failure:** 재현이 setup 오류이거나 원인을 설명하지 못하면 수정하지 않는다.
- [x] **C-02 — 범위와 이슈 확인**
  - **Action:** 승인된 최소 수정 범위와 live issue metadata를 확인한다.
  - **Evidence:** #1014 OPEN, P2, `bug`/`documentation`/`test`, `debop`, `2.2.0`.
  - **Failure:** 범위 밖 feature/refactor는 별도 이슈로 분리한다.
- [x] **C-03 — 회귀 테스트 RED**
  - **Action:** 기존 fixture/API를 사용해 JDBC와 R2DBC의 MySQL REPEATABLE READ 재현 테스트를 먼저 작성한다.
  - **Evidence:** MySQL 8 JDBC/R2DBC fixture와 concurrent writer setup이 성공한 뒤 새 `actualVersion shouldBeEqualTo 1` assertion만 기존 동작에서 `Expected <0> to equal to <1>`로 실패했다.
  - **Failure:** compilation/fixture failure를 RED로 세지 않는다.
- [x] **C-04 — 최소 수정**
  - **Action:** 검증한 current-read 방법 또는 문서화된 진단 계약 수정만 적용한다.
  - **Evidence:** MySQL dialect에 한해 실패한 UPDATE 뒤 version 진단에 `SELECT FOR UPDATE`를 적용했다. 다른 dialect path와 기존 공개 signature는 유지했다.
  - **Failure:** unrelated refactor, 새 dependency 또는 근거 없는 보장을 추가하지 않는다.
- [x] **C-05 — GREEN 및 영향 범위 검증**
  - **Action:** 새 회귀, JDBC/R2DBC 관련 테스트, H2/PostgreSQL, ABI·compile·lint를 실행한다.
  - **Evidence:** MySQL 8 JDBC 15/15, R2DBC 16/16; PostgreSQL 실행 JDBC 14 pass + MySQL-only 1 skip, R2DBC 15 pass + MySQL-only 1 skip. 두 MySQL regression에서 `actualVersion=1`, rollback 뒤 winner 데이터와 version 1을 확인했다. ABI와 production/test-source detekt 통과.
  - **Failure:** 실패가 있으면 원인 진단으로 돌아가 전체 영향 proof를 재실행한다.
- [x] **C-06 — 재사용 학습 기록**
  - **Action:** 기존 #1005 lesson으로 충분한지 판단하고 새로운 reusable rule이면 lesson을 작성·검토·commit한다.
  - **Evidence:** 새 규칙을 기존 `docs/lessons/2026-12-13-issue-1005-mysql-repeatable-read-diagnostic.md`에 추가하고 SPW-01–SPW-05 검토를 마쳤다.
  - **Failure:** 새 교훈이 필요한데 누락되면 closeout을 막는다.
- [ ] **C-07 — 승인된 PR/CI/review 전달**
  - **Action:** CG-11~14 순서로 exact head PR, CI, review/read-back을 완료한다.
  - **Evidence:** live PR metadata, exact head, 성공 checks, review disposition.
  - **Failure:** 외부 결과가 대기면 PENDING으로 유지한다.
- [ ] **C-08 — merge-ready 상태 보고**
  - **Action:** DoD와 체크 수를 대조해 merge-ready 또는 남은 blocker를 보고한다.
  - **Evidence:** reproduction, root cause, RED/GREEN, files/commit, tests, lesson, PR/head, CI, P0/P1.
  - **Failure:** 빠진 항목이 있으면 merge-ready로 표현하지 않는다.
- [ ] **C-09 — 새 승인 후 merge closeout**
  - **Action:** 사용자의 fresh approval 뒤에만 CG-16~18을 실행한다.
  - **Evidence:** 승인, merge read-back, canonical sync, authorized cleanup, GNO.
  - **Failure:** 앞선 plan 승인이나 PR 생성 허가를 merge 승인으로 간주하지 않는다.

## Kotlin verdict gate

- [x] **KT-01 — triggered Kotlin guidance**
  - **Action:** 테스트, Exposed transaction, R2DBC lifecycle, compatibility 참조를 로드한다.
  - **Evidence:** `testing.md`, `lifecycle.md`, `compatibility.md`, `ecc-kotlin-exposed`, `checklist.md`를 확인했다.
  - **Failure:** 미분류 trigger가 있으면 Kotlin 변경을 막는다.
- [x] **KT-02 — 영향 및 재사용 조사**
  - **Action:** production source, fixture, caller contract, KDoc과 README를 조사한다.
  - **Evidence:** JDBC/R2DBC의 같은 diagnostic path와 기존 dual-connection fixture를 확인했다.
  - **Failure:** 새 abstraction 전에 기존 helper와 upstream API를 확인한다.
- [x] **KT-03 — Kotlin/Exposed 계약 보존**
  - **Action:** exception, transaction ownership, rollback, cancellation, row lock 및 ABI 경계를 검토한다.
  - **Evidence:** MySQL regression은 caller-owned transaction에서 current read와 rollback/winner 보존을 증명한다. exception/missing-row 구분과 transaction ownership 기존 테스트도 통과했고 ABI check가 public signature 보존을 확인했다.
  - **Failure:** 계약 위반은 P0/P1로 차단한다.
- [x] **KT-04 — Kotlin 검증**
  - **Action:** targeted diagnostics, tests, compile/lint 및 diff check를 실행한다.
  - **Evidence:** JDBC/R2DBC MySQL 및 PostgreSQL focused tests, core/JDBC/R2DBC `checkKotlinAbi`, production detekt 및 JDBC/R2DBC `detektTestSourceSet`이 통과했다.
  - **Failure:** stale·부분 성공은 PASS로 세지 않는다.
- [x] **KT-05 — Kotlin checklist 완료**
  - **Action:** final checklist의 적용 항목과 severity를 수렴한다.
  - **Evidence:** 적용 항목을 검토하고 independent code review에서 `P0=0/P1=0`을 확인했다. reviewer runtime의 LSP 명령 부재는 compile/ABI/Detekt로 대체 검증했다.
  - **Failure:** 미완료 항목과 복구 작업을 보고한다.

## Lesson writer gate — #1005 lesson update

- [x] **SPW-01 — 독자·목적·근거 고정**
  - **Action:** 기존 한국어 lesson의 독자, 목적, 결정 근거와 기술 token을 확인한다.
  - **Evidence:** `docs/lessons/2026-12-13-issue-1005-mysql-repeatable-read-diagnostic.md`; 대상 독자는 Exposed 유지보수자이며, #1014의 MySQL JDBC/R2DBC RED/GREEN 결과와 H2/PostgreSQL 결과를 기록한다.
  - **Failure:** 소스·테스트로 뒷받침하지 못하는 최신값 보장은 제거하거나 제한한다.
- [x] **SPW-02 — Lesson 구조 충족**
  - **Action:** 상황, 결정, 결과, 검증, 경계와 향후 방어 규칙을 완성한다.
  - **Evidence:** `상황`, `결정과 결과`, `다음 변경에서 지킬 규칙`, `Lesson DoD` 절을 확인했다.
  - **Failure:** 결정·검증·재발 방지 정보가 없으면 lesson 갱신을 미완료로 둔다.
- [x] **SPW-03 — 한국어 기술 문체 검토**
  - **Action:** KO-01–KO-06을 적용하고 terminology rule의 적용 범위를 확인한다.
  - **Evidence:** 사실·불확실성·기술 식별자를 보존하고 direct Korean prose로 검토했다. KO-07은 현재 `terminology-rules.json`에 clinic-appointment series만 있어 Exposed artifact에는 N/A다.
  - **Failure:** 불명확한 용어·번역투·근거 없는 문장을 수정한다.
- [x] **SPW-04 — 기술 사실과 추적성 검증**
  - **Action:** 구현 소스·테스트·공식 MySQL 문서·이슈 연결과 lesson 주장을 대조한다.
  - **Evidence:** JDBC/R2DBC 모두 MySQL current read가 적용되고 행 lock은 caller transaction 종료까지 유지된다. MySQL 8 RED/GREEN과 H2/PostgreSQL 실행 결과가 문서 주장과 일치한다.
  - **Failure:** source, issue, test 또는 locale 사이 의미가 다르면 문서와 의존 gate를 다시 검토한다.
- [x] **SPW-05 — 최종 읽기와 증거 기록**
  - **Action:** 최종 lesson을 다시 읽고 Markdown 구조, 문장 흐름, 링크, `git diff --check`를 검증한다.
  - **Evidence:** lesson 최종 read-back에서 링크·문장 흐름·API 용어·dialect 경계를 확인했다. `git diff --check` 통과.
  - **Failure:** lesson closeout 및 PR 진행을 보류한다.
- **N/A — KO-07 contextual terminology audit**
  - **Action:** 변경된 한국어 파일에 적용 가능한 contextual terminology rule set이 있는지 판정한다.
  - **Evidence:** skill의 `terminology-rules.json`에는 `clinic-appointment` 한 series만 있고 Exposed scope rule이 없다. 이를 Exposed 문서에 적용하면 잘못된 도메인 규칙이므로 실행 근거로 사용하지 않는다.
  - **Failure:** Exposed rule set이 추가되거나 사용자가 용어 세트를 승인하면 그 scope의 audit를 실행한다.

## 현재 상태

**PR OPEN; EXACT-HEAD CI PENDING** — 구현과 독립 리뷰는 통과했고 PR #1015가 `develop` 대상으로 생성되어 #1014를 닫도록 연결됐다. initial PR head read-back에서 commit, assignee, milestone, labels, `## DoD Status`가 일치했다. PR 생성 직후 required CI 중 일부는 pending이고 stable manual link check는 pass였다. 후속 checklist commit을 push한 뒤 새 exact head CI와 review/thread read-back을 확인한다.
