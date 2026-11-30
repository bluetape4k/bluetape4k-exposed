# #943 Exposed 1.6.1 호환성 회귀 inline 리뷰

## 범위와 판정

- 기준 branch: `fix/issue-943-exposed-161-regressions`.
- 대상 구현 commit: `b7ad45b3` (`Exposed 1.6.1 회귀 계약을 JDBC와 R2DBC에
  고정한다`). 설계와 계획 commit은 각각 `f11668b6`, `e0f3c4ab`이다.
- 변경 범위: JDBC/R2DBC compatibility test, H2 migration drift test,
  R2DBC test dependency, H2 CI job, PostgreSQL nightly job, CI status contract
  test. production source, public API, shared catalog, publication은 변경하지
  않았다.
- 리뷰 방식: **main-session inline review**. 사용자가 1인 개발자이므로
  독립 reviewer는 `N/A (single-developer lane)`이다. 이 결과를 독립
  attestation이나 원격 CI 결과로 표현하지 않는다.
- 미해결 P0/P1: 0. P2는 원격 GitHub CI/nightly가 아직 실행되지 않은
  관찰성 공백 하나이며 코드 결함으로 분류하지 않는다.

## 7-Tier 관점별 검토

| Tier | 확인 범위 | 판정 |
|---|---|---|
| 1. Source/logic | pre-epoch `LocalDateTime`/`Instant`, PostgreSQL JSONB 원본+path extraction, H2 FK backing-index migration 결과를 JDBC/R2DBC에서 각각 읽었다. | PASS. 기대값과 SQL literal을 느슨하게 만들지 않았다. |
| 2. Failed/retried/skipped tests | RED compile 실패 4건을 원인별 수정했다. targeted job은 no-retry이며 MySQL 사전 epoch은 명시적 pending/skip이다. | PASS. retry-green과 최초 실패를 합치지 않았다. |
| 3. CI/toolchain | H2 CI와 PostgreSQL nightly job을 별도로 추가하고 XML artifact와 status `needs`를 연결했다. fresh review에서 H2 compatibility job의 `ci-status.needs` 누락을 발견해 계약 테스트 RED/GREEN과 workflow 보완으로 수정했다. 35개 CI 계약 테스트, YAML parse, `actionlint`를 통과했다. | PASS. 원격 hosted 실행은 PENDING. |
| 4. API/ABI | production Kotlin, public API, shared catalog, publication diff가 없다. R2DBC JSON dependency는 test scope만 추가했다. | PASS. ABI 변경 없음. |
| 5. Lifecycle/security | JDBC/R2DBC fixture와 transaction 경계를 기존 helper에 위임하고, 로그/secret/외부 resource ownership을 추가하지 않았다. 테스트는 순차 실행했다. | PASS. production lifecycle 변경 없음. |
| 6. Historical/evidence | Issue #943, Exposed upstream PR #2969/#2976/#2977, 중앙 catalog의 기존 `1.6.1` 선택을 대조했다. | PASS. live GitHub issue와 upstream 링크를 보존했다. |
| 7. Docs/operations | 설계·계획·lesson·리뷰 문서를 한국어로 기록하고, retry/skip/remote CI 경계를 명시했다. workflow receipt는 별도 단계에서 갱신한다. | PASS. 용어 audit 대상. |

## 검증 증거

- H2 compatibility: JDBC `2 passed, 1 pending`, R2DBC `2 passed, 1 pending`.
- PostgreSQL compatibility: JDBC/R2DBC 각각 `5 passed, 1 pending`.
- H2 migration drift: JDBC 8건, R2DBC 9건 통과.
- 영향 module 전체 H2 test: JDBC 115건 실행(109 통과/6 skip), R2DBC 108건
  실행(102 통과/6 skip).
- 영향 module Detekt(`--rerun-tasks`): BUILD SUCCESSFUL.
- CI contract tests 35건, 두 workflow YAML parse, `actionlint`,
  `git diff --check`: PASS.

## 조치와 잔여 위험

| 심각도 | 관찰 | 조치/상태 |
|---|---|---|
| P0/P1 | fresh review에서 H2 compatibility job의 최종 status 전파 누락을 발견 | `validate_required_jobs_test.py` RED/GREEN 계약과 `ci-status.needs` 연결로 해결; 미해결 P0/P1 없음 |
| P2 | GitHub-hosted CI와 주간 nightly의 exact-head 실행 결과 부재 | PR 생성 후 원격 실행에서 확인해야 함; 현재는 PENDING |
| 정보 | MySQL은 사전 epoch `TIMESTAMP` 제한으로 대상 Instant 계약을 skip | 지원 범위에 맞는 의도된 결과 |
| 정보 | 독립 reviewer provenance 부재 | `N/A (single-developer lane)`; 독립 승인으로 대체하지 않음 |

## 수용 기준 추적

1. pre-epoch 시간 round-trip: JDBC/R2DBC H2와 PostgreSQL targeted test 통과.
2. PostgreSQL JSONB path literal: 같은 SELECT/GROUP BY와 `prepareSQL` 검사 통과.
3. H2 FK backing index drift: JDBC/R2DBC migration test 통과.
4. no-retry backend job: H2 CI/PostgreSQL nightly YAML, final status 전파와
   35개 계약 테스트 통과.
5. issue 범위/버전 경계: production/catalog/API 변경 없음.

최종 inline 판정: **PASS — 로컬 구현·검증 완료, 원격 CI/PR 게이트 PENDING**.
