# #1006 tenant별 Exposed R2DBC adapter 구현 계획 리뷰

## 리뷰 범위와 판정 기준

- 대상 계획: `docs/superpowers/plans/2026-12-14-issue-1006-tenant-r2dbc-adapter-plan.md`
- 기반 설계: `docs/superpowers/specs/2026-12-14-issue-1006-tenant-r2dbc-adapter-design.md`
- 기반 설계 리뷰: `docs/superpowers/reviews/2026-12-14-issue-1006-tenant-r2dbc-adapter-spec-review.md`
- 기준 ref: `a33e35600421d4ce5df8ee8bf93c1b1def84dc1c` (`origin/develop`)
- issue: `bluetape4k/bluetape4k-exposed#1006`
- 연계 issue: Epic `#1003`, `exposed-workshop#285`, `exposed-r2dbc-workshop#249`
- 리뷰 방식: 단일 maintainer lane의 inline 6-perspective review. 별도 human reviewer는
  `N/A (single-developer lane)`이며 exact-head CI, ABI, dependency boundary, review/thread
  read-back과 merge gate를 생략하지 않는다.

## 계획 완전성 점검

| 점검 항목 | 결과 | 근거 |
|---|---|---|
| spec의 목표·비목표가 task로 분해됨 | PASS | Task 1–4가 module, core API, lifecycle, Ktor bridge를 담당 |
| 모든 public API가 파일·테스트와 연결됨 | PASS | Task 2의 4개 Kotlin source와 exact lookup/transaction tests |
| TDD RED→GREEN 순서가 명시됨 | PASS | Task 2–4 각 RED steps와 예상 compile/test 실패 |
| lifecycle와 cancellation이 독립 검증됨 | PASS | Task 3의 borrow/own, race, aggregation, cancellation tests |
| ABI·publication·CI·Kover 경계가 포함됨 | PASS | Task 1의 fail-closed JVM inventory, Task 5–6의 generated dump, POM/metadata, workflows, validator |
| 문서·한국어 용어·rollback이 포함됨 | PASS | Task 1, 5, 7와 각 task rollback 절차 |
| consumer repository 범위가 분리됨 | PASS | #285/#249는 provider merge 후 별도 issue로 유지 |

## 6-perspective 결과

| 관점 | 검토한 위험 | 결과 | 조치 |
|---|---|---:|---|
| Performance | hot lookup에 factory 생성이나 transaction별 registry 조립을 넣을 위험, close 순차성의 영향 | PASS / P2=0 | immutable map O(1) lookup, 순차 close, deterministic concurrency test를 Task 2–3에 고정했다. 별도 benchmark는 hot path 변경이 아니므로 scope 밖으로 명시했다. |
| Stability | `Mono` close를 event-loop에서 block하거나 assembly 실패에서 partial manager를 누수할 위험 | PASS / P1=0 | suspend create, `NonCancellable` cleanup, reverse unregister, cached signal, cancellation test를 Task 2–3에 고정했다. |
| Security | unknown tenant fallback, 예외·로그의 key/URL/credential 노출 | PASS / P2=0 | fixed message, no default transaction, lazy low-cardinality logging, redaction test를 Task 2–4에 고정했다. |
| Operator/Ops | borrowed resource 이중 종료, owned close 순서/실패 집계 불명확 | PASS / P1=0 | named factory, manager→shared registry 순서, close count/barrier/suppressed identity, workflow Kover 증거를 Task 3·6에 고정했다. |
| Developer/API | 기존 resolver ABI 삭제, alias 오선택, generated API dump 수동 조작 | PASS / P1=0 | additive Ktor overload, `bt4k.bluetape4k.r2dbc` alias 고정, compiler-generated ABI와 dependency boundary를 Task 4–6에 고정했다. |
| User/caller | startup/shutdown ownership과 explicit database 사용이 README에서 모호할 위험 | PASS / P2=0 | EN/KO README 완결 예제, no `.block()`/`runBlocking`, `databaseFor`/`withTenantTransaction` 규칙을 Task 1·5에 고정했다. |

## 계획-설계 추적성

| 설계 계약 | 계획 task | 검증 evidence |
|---|---:|---|
| shared registry를 복제하지 않는 framework-neutral core | 1, 2 | Gradle api aliases, source package/dependency inspection |
| `createBorrowed`는 shared close를 호출하지 않음 | 2, 3 | borrowed close count와 lookup-after-close test |
| `createOwned`는 manager 해제 후 shared close를 기다림 | 2, 3 | event order, owned close count, failure aggregation test |
| unknown/closed는 fail-closed exact lookup | 2, 3 | fixed exception message와 hash-collision test |
| Exposed 1.6.1 manager unregister | 2, 3 | `TransactionManager.closeAndUnregister` 호출 및 post-close test |
| explicit tenant transaction | 2 | H2 A/B isolation test |
| 기존 Ktor resolver와 additive registry overload | 4 | 기존 7개 test + context/unknown/cancel test |
| core framework dependency 금지 | 1, 4, 6 | generated POM/metadata와 `checkKtorDependencyBoundary` |
| ABI/CI/Kover/publication 등록 | 1, 5, 6 | 47-module inventory, ABI task, matrix validator, non-empty report, inventory/POM |
| workshop consumer proof 분리 | 1, 7 | live issue read-back, provider worktree 변경 없음 |

## 검증 실행 결과

계획 문서 저장 후 다음 read-only 검증을 실행했다.

```text
unfinished-marker scan: no unfinished markers
Markdown fence parity: 22 fences (짝수)
Korean terminology audit: 1 file, findings=0
git diff --check: PASS
```

기준 worktree의 설계 단계 baseline은 설계 리뷰에 기록된 대로 다음 두 명령이 성공한 상태다.

```text
:bluetape4k-exposed-tenant-jdbc:test                         28 tests, SUCCESS
:bluetape4k-exposed-ktor-tenant-r2dbc:test                    7 tests, SUCCESS
```

새 production code는 아직 작성하지 않았으므로 Task 2–7의 targeted test, ABI, Detekt, Kover,
dependency boundary 결과는 구현 단계의 unchecked evidence다. 이 사실을 계획의 승인 조건에
명시했고, 구현 전 merge-ready를 주장하지 않는다.

## 위험·중단 기준 확인

- `.block()` 또는 `runBlocking`이 core assembly/cleanup에 나타나면 구현을 중단하고 suspend/reactive 경계를 수정한다.
- manager unregister 증거가 없는 close path는 허용하지 않는다.
- borrowed close가 shared factory action을 호출하면 Task 3을 실패로 판정하고 ownership 경계를 되돌린다.
- core POM에 Spring/Ktor/Micrometer/HikariCP가 나타나면 allowlist를 넓히지 않고 dependency를 제거한다.
- API dump drift, CI shard 미선택, non-empty Kover 누락은 계획 승인 후에도 완료를 막는 hard gate다.
- concurrency test가 flaky하면 sleep/retry를 추가하지 않고 latch/barrier와 cached signal을 deterministic하게 고친다.

## 최종 판정

- P0: 0
- P1: 0
- P2: 0
- P3: 0
- 계획 review: **PASS**
- human reviewer subgate: `N/A (single-developer lane)`
- 구현 상태: **PENDING — 사용자 계획 승인 전**

사용자가 이 계획을 승인하면 Task 1부터 격리 worktree에서 RED→GREEN 순서로 구현한다. 승인 전에는
production/test/CI 파일을 변경하지 않는다. 구현·검증·PR exact-head/CI/read-back이 완료되기 전에는
issue close 또는 merge-ready를 보고하지 않는다.

## Writer gate

- SPW-01: PASS — 계획·설계·issue·consumer 범위와 독자/기준 ref를 고정했다.
- SPW-02: PASS — 6관점 결과, 추적성, 검증 evidence, 위험·중단 기준, 승인 게이트를 포함했다.
- SPW-03: PASS — 한국어 technical register와 API/command/URL 식별자를 보존했다.
- SPW-04: PASS — 실제 module, Ktor bridge, shared registry, Exposed source, CI validator에 task를 매핑했다.
- SPW-05: PASS — Markdown 구조, code fence, terminology audit, diff check와 미완성 표식 검색을 통과했다.
