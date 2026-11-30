# Exposed 1.6.1 호환성 회귀 계약 구현 계획

## 목표와 완료 조건

Issue #943의 목표는 이미 공유 catalog가 제공하는 Exposed `1.6.1` 동작을
JDBC와 R2DBC의 실제 소비 경로에서 회귀 계약으로 고정하는 것이다. 구현은
production source와 published API를 변경하지 않고 test module 및 CI 관찰성만
확장한다.

완료 조건은 다음과 같다.

1. JDBC/R2DBC에서 1970년 이전 `LocalDateTime`을 round-trip하고, H2 및
   PostgreSQL에서 지원되는 `Instant`의 기대값을 정확히 확인한다. MySQL의
   사전 epoch `TIMESTAMP` 제한은 테스트 결과에 명시적인 skip으로 남긴다.
2. JDBC/R2DBC H2 migration drift 경로에서 외래 키 backing index가
   `statementsRequiredForDatabaseMigration` 또는 `dropUnmappedIndices`에
   나타나지 않음을 각각 검증한다.
3. PostgreSQL JDBC/R2DBC에서 원본 JSONB와 `extract("user", "name")`를
   같은 SELECT/GROUP BY로 읽고 `Admin -> 2`, `Pro -> 1`을 확인한다. 준비된
   SQL에 JSON path literal이 보존되는지도 확인한다.
4. H2 CI와 PostgreSQL nightly에 대상 테스트만 한 번 실행하는 job을 추가하고,
   backend별 JUnit XML에서 실행·skip·실패를 구분한다.
5. 변경 diff, targeted test, 영향 module test, workflow YAML, inline review,
   lesson 및 workflow receipt를 새 exact head에서 확인한다.

## 구현 순서

### 1. 테스트 계약과 의존성 추가

변경 파일:

- `exposed/jdbc-tests/src/test/kotlin/io/bluetape4k/exposed/tests/compatibility/JdbcExposed161CompatibilityTest.kt`
- `exposed/r2dbc-tests/src/test/kotlin/io/bluetape4k/exposed/r2dbc/tests/compatibility/R2dbcExposed161CompatibilityTest.kt`
- `exposed/jdbc-tests/src/test/kotlin/io/bluetape4k/exposed/tests/migration/JdbcMigrationDriftTest.kt`
- `exposed/r2dbc-tests/src/test/kotlin/io/bluetape4k/exposed/r2dbc/tests/migration/R2dbcMigrationDriftTest.kt`
- `exposed/r2dbc-tests/build.gradle.kts`
- `scripts/ci/validate_required_jobs_test.py`

각 compatibility test에는 `@Tag("issue-943")`를 붙이고 기존
`ENABLE_DIALECTS_METHOD`, `withTables`, `runSuspendIO`,
`bluetape4k-assertions`를 재사용한다. fixture는 test class 내부의 table
object로 두어 테스트 간 이름 충돌을 피한다.

1. `datetime` 컬럼은
   `LocalDateTime.of(1965, 12, 7, 12, 0, 0, 8_000_000)`을 저장하고 같은
   값을 읽는다.
2. `timestamp` 컬럼은
   `Instant.parse("1965-12-07T12:00:00.008Z")`를 저장하고 읽는다. MySQL은
   `Assumptions.assumeTrue`로 제외하고 H2/PostgreSQL만 실행한다.
3. PostgreSQL JSONB fixture는 `Json.Default`와 `JsonObject`를 사용한다.
   `Admin` 두 행과 `Pro` 한 행을 넣고 원본 payload, path extraction,
   `Count(intLiteral(1))`를 한 query에서 선택한다. query의 SELECT/GROUP BY
   양쪽에 원본과 extraction을 넣고 `prepareSQL` 결과에서 path literal을
   확인한다.
4. 각 migration drift test에는 부모/자식 table을 H2에 생성한 뒤 두
   `MigrationUtils` 결과가 모두 비어 있는지 확인하는 test를 추가한다.
5. R2DBC test module에는 기존 catalog alias인 `libs.exposed.json`을
   `testImplementation`으로만 추가한다. production dependency나 catalog
   version은 변경하지 않는다.

### 2. RED 검증

테스트 파일과 dependency를 추가한 직후 구현을 보강하기 전에 다음을
순차 실행한다.

```bash
EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-jdbc-tests:test \
  --tests "io.bluetape4k.exposed.tests.compatibility.JdbcExposed161CompatibilityTest" \
  --no-configuration-cache --no-daemon
EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-r2dbc-tests:test \
  --tests "io.bluetape4k.exposed.r2dbc.tests.compatibility.R2dbcExposed161CompatibilityTest" \
  --no-configuration-cache --no-daemon
```

컴파일 오류, 미지원 API, 또는 기대값 불일치를 raw 로그로 보존한다. 테스트가
바로 통과하면 이를 숨은 RED로 간주하지 않고, 새 계약이 기존 동작을 실제로
고정한다는 근거와 함께 GREEN 단계의 baseline으로 기록한다. 어떤 실패도
retry로 감추지 않는다.

### 3. GREEN 구현과 국소 정리

RED 결과를 기준으로 import와 assertion을 수정하되 production source는
건드리지 않는다. JSONB query는 먼저 실행 결과를 검증하고, `prepareSQL`의
실제 dialect 출력을 확인한 뒤 literal assertion을 고정한다. backend별
precision 차이가 드러나면 기대값을 느슨하게 만들지 않고 해당 backend의
지원 범위 또는 명시적인 skip으로 분리한다.

H2 migration test는 기존 `migration-drift` 태그와 fixture lifecycle을
그대로 사용한다. 공용 helper나 retry policy를 새로 만들지 않는다.

### 4. 재시도 없는 CI 경로

변경 파일:

- `.github/workflows/ci.yml`
- `.github/workflows/nightly-tests.yml`

`ci.yml`에는 `test-exposed-161-compatibility-h2` job을 추가하고,
`ci-status.needs`에도 명시적으로 연결한다. 이 job은
기존 `build`/`changes` 조건을 따르되 JDBC와 R2DBC 대상 class를 각각 한 번
실행하고 XML을 backend별 artifact로 업로드한다. 기존 전체 job의 retry loop는
그대로 둔다.

`nightly-tests.yml`에는
`test-exposed-161-compatibility-postgresql` job을 추가한다. PostgreSQL
Testcontainers 환경을 설정하고 JDBC 대상 후 R2DBC 대상을 순차 실행한다.
두 명령 모두 retry 없이 종료하며 XML artifact를 업로드한다. 기존
`ci-status`/`nightly-status` 집계 job의 `needs` 목록과 failure propagation에
새 job을 연결하고, 변경 필터가 새 workflow 경로를 포함하는지 확인한다.

### 5. 검증 순서

아래 명령은 실제 DB를 공유하는 경로를 동시에 실행하지 않고 순서대로
수행한다.

1. `git diff --check`와 Korean terminology audit.
2. JDBC H2 compatibility targeted test.
3. R2DBC H2 compatibility targeted test.
4. JDBC H2 migration drift targeted test.
5. R2DBC H2 migration drift targeted test.
6. Colima/Docker 상태를 확인한 뒤 PostgreSQL JDBC compatibility.
7. PostgreSQL R2DBC compatibility.
8. 두 test module의 영향 범위 test 및 필요한 compile/static check.
9. YAML parse와 workflow status aggregation 검토.
10. exact diff에 대한 main-session inline review. P0/P1은 0이어야 하며,
    사용자 지침에 따라 독립 reviewer lane은 `N/A (single-developer lane)`로
    기록한다.

PostgreSQL 실행 전 다음을 확인한다.

```bash
colima status
docker context show
docker info
```

Testcontainers 실패는 코드 결함으로 재분류하지 않고 Docker/네트워크 raw
로그와 테스트 결과를 별도로 남긴다.

### 6. 문서·receipt·handoff

변경 근거와 실패 분류를
`docs/lessons/2026-11-29-exposed-161-regression.md`에 한국어로 기록한다.
설계·계획·lesson·review 문서에는 명령, issue, API identifier, upstream URL을
그대로 보존한다. `bluetape-flow.py` receipt에는 승인된 scope, targeted test,
backend matrix, integrated review, clean diff를 각각 새 receipt checksum으로
기록한다.

PR 생성은 승인된 repository/base/head 계획에 따라 진행하되, merge는 exact head
검증 후 별도 fresh approval을 요구한다. 원격 CI/nightly 결과가 없는 동안에는
merge-ready 또는 issue 완료를 주장하지 않는다.

## 롤백

문제 발생 시 production module이나 shared catalog를 되돌리지 않고 이 branch의
test source, test dependency, workflow job, 문서 commit만 되돌린다. 각 단계는
독립 commit으로 남겨 targeted rollback과 exact-head 재검증이 가능해야 한다.

## 계획 DoD

- [x] Issue #943 수용 기준을 테스트·CI 단위로 분해했다.
- [x] 변경 파일, 순서, RED/GREEN 검증 명령을 고정했다.
- [x] retry 없는 backend 실행과 status aggregation 경계를 명시했다.
- [x] rollback, 문서, receipt, PR/merge authority 경계를 명시했다.
- [x] 테스트 구현 및 영향 module 검증
- [x] CI YAML 및 status aggregation 검증
- [x] inline review, lesson, workflow receipt 완료

현재 계획 상태: 로컬 구현·검증·inline review·lesson·workflow receipt는
완료했다. PR 생성, 원격 CI/nightly 실행, issue 연결과 merge는 별도 권한
게이트로 남겨 두었다.
