# #943 Exposed 1.6.1 호환성 회귀 검증 교훈

## 맥락

Issue #943은 중앙 catalog가 이미 선택한 JetBrains Exposed `1.6.1`의
회귀 계약을 JDBC와 R2DBC 소비 경로에 고정하는 작업이다. 범위는
production API, shared catalog, publication을 변경하지 않고 테스트와
CI 관찰성을 보강하는 것으로 한정했다. upstream 근거는
[pre-epoch 시간 변환 PR #2969](https://github.com/JetBrains/Exposed/pull/2969),
[H2 외래 키 backing index PR #2976](https://github.com/JetBrains/Exposed/pull/2976),
[PostgreSQL JSONB path literal PR #2977](https://github.com/JetBrains/Exposed/pull/2977)이다.

## 결정과 결과

- JDBC와 R2DBC에 1970년 이전 `LocalDateTime`/`Instant` round-trip 계약을
  추가했다. MySQL의 사전 epoch `TIMESTAMP` 제한은 테스트 결과에서
  명시적인 skip으로 유지했다.
- PostgreSQL에서는 원본 JSONB와 `extract("user", "name")`를 같은
  SELECT/GROUP BY에서 읽고 `Admin -> 2`, `Pro -> 1`을 확인했다. 준비된
  SQL에도 JSON path literal `'user'`, `'name'`이 남는지 확인했다.
- JDBC와 R2DBC H2 migration drift 경로에서 외래 키 backing index가
  migration/drop 결과에 중복으로 나타나지 않는 계약을 각각 추가했다.
- R2DBC test module에만 `libs.exposed.json`을 추가했다. Exposed version
  ref와 production dependency는 변경하지 않았다.
- 기존 retry job은 유지하고, H2 CI와 PostgreSQL nightly에 대상 테스트를
  한 번씩 실행하는 별도 job을 추가했다. JDBC/R2DBC XML을 분리하고
  status aggregation에 연결했다.

## 검증 결과

모든 DB 작업은 순차 실행했다.

| 검증 | 결과 |
|---|---|
| JDBC compatibility, H2 | 2 passed, 1 intentional pending |
| R2DBC compatibility, H2 | 2 passed, 1 intentional pending |
| JDBC compatibility, PostgreSQL | 5 passed, 1 intentional pending |
| R2DBC compatibility, PostgreSQL | 5 passed, 1 intentional pending |
| JDBC migration drift, H2 | 8 passed |
| R2DBC migration drift, H2 | 9 passed |
| JDBC 전체 H2 test task | 115 executed, 109 passed, 6 skipped |
| R2DBC 전체 H2 test task | 108 executed, 102 passed, 6 skipped |
| 영향 module Detekt (`--rerun-tasks`) | BUILD SUCCESSFUL |
| CI contract 35건, YAML parse, `actionlint` | PASS |
| `git diff --check` | PASS |

PostgreSQL 실행 전 `colima status`, `docker context show`, `docker info`로
정상 Docker context를 확인했다. GitHub-hosted CI와 예약 nightly는 아직
원격에서 실행하지 않았으므로 로컬 결과와 혼동하지 않는다.

## 발견한 실수와 보완

- migration drift 테스트에서 `withTables` import가 빠져 첫 compile이
  실패했다. 기존 fixture DSL import를 추가해 해결했다.
- LocalDateTime과 Instant를 하나의 non-null fixture에 함께 넣어 첫 실행이
  실패했다. 시간 타입별 table을 분리해 각 계약의 입력을 독립시켰다.
- R2DBC Flow assertion에 `single`/`toList` import가 빠져 첫 compile이
  실패했다. 명시적 Flow import를 추가했다.
- 두 compatibility test의 긴 줄이 Detekt에 걸렸다. accessor/select 표현을
  줄바꿈해 동작 변경 없이 해결했다.
- fresh 7-Tier 검토에서 H2 compatibility job이 `coverage-report`에는 연결되어
  있지만 최종 `ci-status.needs`에는 빠진 것을 발견했다. 먼저
  `validate_required_jobs_test.py`에 계약을 추가해 RED를 확인한 뒤 workflow의
  `ci-status.needs`에 job을 연결하고 35개 계약 테스트로 GREEN을 확인했다.

어떤 실패도 retry로 감추지 않았다. 기존 전체 job의 retry 정책은 건드리지
않고 새 targeted job만 no-retry로 유지했다.

## 다음 작업을 위한 guard

- Exposed version이 이미 중앙 catalog에 고정되어 있으면 새 version alias를
  만들지 말고 실제 소비 경로의 회귀 계약을 추가한다.
- JDBC와 R2DBC는 같은 upstream 기능이라도 dependency와 Flow/transaction
  실행 경계가 다르므로 테스트와 XML을 backend별로 분리한다.
- `pending`은 backend 제한 또는 의도한 skip인지 확인한 뒤에만 허용한다.
  실패한 실행을 retry-green 결과와 합치지 않는다.
- 새 CI job은 기존 retry loop와 분리하고 status aggregation의 `needs`에
  명시적으로 연결한다.
- 새 특수 목적 job은 coverage 집계만으로 완료를 판단하지 말고 최종 status
  gate의 `needs`와 이를 검출하는 계약 테스트를 함께 갱신한다.
- 원격 CI/nightly가 실행되지 않은 상태에서는 issue 완료나 merge 준비를
  주장하지 않는다.

## Lesson DoD

- [x] SPW-01: Issue, upstream 근거, 범위와 결정 경계를 기록했다.
- [x] SPW-02: 결과, 실패 원인, 보완, 검증 수치와 미래 guard를 포함했다.
- [x] SPW-03: 한국어 기술 문체와 API/명령 식별자를 검토했다.
- [x] SPW-04: 구현 commit과 로컬 검증 결과에 대조했다.
- [x] SPW-05: 최종 Markdown read-back, `git diff --check`, 용어 audit을
  수행했다.
