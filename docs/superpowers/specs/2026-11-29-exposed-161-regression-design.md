# Exposed 1.6.1 호환성 회귀 계약 설계

## 목적

Issue #943의 목적은 Exposed 버전을 다시 올리는 것이 아니라, 이미 중앙
catalog가 해석하는 `1.6.1` 동작을 bluetape4k-exposed의 실제 JDBC/R2DBC
소비 경로에서 고정하는 것이다. upstream 변경이 포함한 세 가지 경계인
epoch 이전 시간값, PostgreSQL JSONB path literal, H2 외래 키 backing index를
지원 backend별 회귀 계약으로 기록한다.

## 현재 근거

- 현재 기준 commit은 `23c9d8a384e94416947670790336fa7bbd73bc52`이며,
  `settings.gradle.kts`는 공유 `bluetape4k-dependencies` catalog를 사용한다.
  Exposed 버전은 이미 `1.6.1`이므로 catalog 또는 production dependency를
  변경하지 않는다.
- JDBC migration drift는
  `exposed/jdbc-tests/src/test/kotlin/io/bluetape4k/exposed/tests/migration/JdbcMigrationDriftTest.kt`,
  R2DBC migration drift는 대응하는
  `exposed/r2dbc-tests/src/test/kotlin/io/bluetape4k/exposed/r2dbc/tests/migration/R2dbcMigrationDriftTest.kt`
  에서 `migrationDriftTest` 태그로 실행된다.
- JDBC/R2DBC nightly job은 `EXPOSED_TEST_DB=POSTGRESQL`을 설정하지만 일반
  module test 단계는 최대 5회 재시도한다. 따라서 #943 계약만 재시도 없이
  별도 실행하는 job을 추가해 실패, 재시도, skip을 구분한다.
- 공식 근거는 [Exposed CHANGELOG](https://github.com/JetBrains/Exposed/blob/main/CHANGELOG.md),
  [pre-epoch 수정 #2969](https://github.com/JetBrains/Exposed/pull/2969),
  [H2 FK index 수정 #2976](https://github.com/JetBrains/Exposed/pull/2976),
  [PostgreSQL JSONB 수정 #2977](https://github.com/JetBrains/Exposed/pull/2977)이다.

## 범위와 비범위

### 범위

1. `exposed/jdbc-tests`와 `exposed/r2dbc-tests`에 pre-epoch
   `LocalDateTime`/`Instant` round-trip 테스트를 추가한다.
2. 기존 JDBC/R2DBC migration drift 테스트에 H2 FK backing index가
   `statementsRequiredForDatabaseMigration` 및 `dropUnmappedIndices`에서
   drift로 보고되지 않는 계약을 추가한다.
3. 두 backend test module에 `exposed-json`의 `jsonb` fixture를 추가하고,
   원본 JSONB 컬럼과 `extract("user", "name")`를 같은 SELECT에서 조회하는
   PostgreSQL 테스트를 추가한다. SELECT와 GROUP BY에 같은 extract 표현식을
   사용해 path literal 렌더링을 실제 실행 결과로 검증한다.
4. H2 CI와 PostgreSQL nightly에 재시도 없는 targeted compatibility job을
   추가하고 결과 XML에서 backend 실행·skip을 분리한다.

### 비범위

- Exposed 또는 bluetape4k dependency 버전 변경
- production source, public API, ABI, 새 module 추가
- MySQL `TIMESTAMP`의 1970 이전 범위 확장
- 기존 전체 CI retry 정책의 전역 변경
- 실제 결함으로의 upstream 이슈 재분류

## 결정된 설계

### 시간값 계약

JDBC와 R2DBC에 각각 독립적인 테스트 fixture를 둔다. `datetime` 컬럼은
`LocalDateTime.of(1965, 12, 7, 12, 0, 0, 8_000_000)`을 검증하고,
`timestamp` 컬럼은 대응하는 `Instant.parse("1965-12-07T12:00:00.008Z")`를
검증한다. MySQL의 `TIMESTAMP` 저장 범위가 1970년 이전을 지원하지 않으므로
Instant 테스트는 `TestDB.ALL_H2 + TestDB.ALL_POSTGRES`에서 실행하고,
MySQL 항목은 JUnit assumption으로 명시적인 skip으로 기록한다. 테스트는
column accessor를 통해 실제 Exposed conversion 경로를 호출한다.

### Migration 계약

JDBC와 R2DBC 파일에 부모·자식 `Table`을 정의하고 H2에서 두 테이블을
생성한다. 생성 직후 다음 두 결과가 모두 비어 있어야 한다.

- `MigrationUtils.statementsRequiredForDatabaseMigration(parents, children, withLogs = false)`
- `MigrationUtils.dropUnmappedIndices(parents, children, withLogs = false)`

`withTables` fixture가 생성과 정리를 소유하므로 테스트 간 schema 충돌을
피하고, migration drift job의 기존 `migration-drift` 실행 경로를 그대로
사용한다.

### JSONB 계약

JDBC/R2DBC test module에서 `Json.Default`와 `JsonObject`를 사용하는
`jsonb` table을 정의한다. `user.name`이 같은 두 행과 다른 한 행을
삽입하고, 원본 JSONB column, `extract("user", "name")`, `Count(intLiteral(1))`
을 한 SELECT에서 조회한다. 원본 column과 extract expression을 모두
GROUP BY에 포함해 PostgreSQL이 SELECT/GROUP BY 표현식을 동일한 literal로
인식해야 쿼리가 실행되도록 한다. 결과는 `Admin -> 2`, `Pro -> 1`처럼
추출된 값과 집계 수를 함께 검증하며, H2에서는 assumption skip으로
기록한다.

### CI 계약

`.github/workflows/ci.yml`에 `test-exposed-161-compatibility-h2`를 추가한다.
이 job은 `:bluetape4k-exposed-jdbc-tests:test`와
`:bluetape4k-exposed-r2dbc-tests:test`를 각각 한 번씩 실행하고 `--tests`로
새 compatibility test class만 선택한다. 기존 retry loop와 분리해 첫 실패를
재시도 성공으로 숨기지 않는다.

`.github/workflows/nightly-tests.yml`에는 같은 선택을
`EXPOSED_TEST_DB=POSTGRESQL`로 수행하는 `test-exposed-161-compatibility-postgresql`
job을 추가한다. 두 Gradle 명령은 순차 실행하고, Testcontainers 환경과
JUnit XML을 별도 artifact로 보존한다. JSONB는 PostgreSQL에서 실행되고,
MySQL 범위 제한은 테스트 결과의 skip으로 남는다.

## 대안과 선택 이유

1. **Jackson2/Jackson3 module에만 JSONB 테스트 추가** — 기존 helper를 재사용할
   수 있지만 serializer adapter 계약과 Exposed core 계약이 섞이고 R2DBC
   path를 검증하지 못한다. 채택하지 않는다.
2. **JDBC/R2DBC test module에 Exposed `jsonb` fixture 추가 (선택)** — upstream
   수정과 동일한 core API를 직접 호출하고 두 backend matrix를 기존 job에
   연결할 수 있다. module production API에는 영향을 주지 않으므로 선택한다.
3. **기존 전체 job의 retry loop 제거** — 모든 테스트의 운영 정책을 바꾸며
   #943 범위를 넘는다. targeted no-retry job으로 한정한다.

## 실패 모드와 대응

- pre-epoch 값이 backend precision으로 잘리지 않으면 exact expected 값 비교가
  실패한다. 실패한 backend와 실제 저장 precision을 분리해 기록하고, 임의
  반올림으로 assertion을 약화하지 않는다.
- H2 migration API가 FK backing index를 다시 drift로 보고하면 두 API 결과를
  각각 실패시켜 JDBC/R2DBC 어느 경로가 회귀했는지 구분한다.
- PostgreSQL JSONB path가 parameter로 렌더링되면 GROUP BY에서 query 실행이
  실패한다. query result와 prepared SQL을 함께 남겨 literal 보존 여부를
  확인한다.
- Testcontainers 또는 네트워크가 실패하면 코드 결함으로 분류하지 않고 raw
  로그, retry 여부, skip 여부를 별도 증거로 기록한다.

## 호환성 및 롤백

변경은 test source, test dependency, workflow YAML, 설계/lesson 문서에
한정된다. production ABI와 published coordinate는 변하지 않는다. 테스트가
불안정하거나 backend 지원 범위가 확인되지 않으면 해당 테스트와 targeted
job만 되돌릴 수 있고, 공유 catalog나 production module을 되돌릴 필요가
없다.

## 수용 기준

- JDBC/R2DBC pre-epoch `LocalDateTime`과 지원 backend의 `Instant` 기대값이
  통과한다.
- JDBC/R2DBC H2 migration 결과에서 FK backing index 관련 두 API가 모두
  빈 결과를 반환한다.
- PostgreSQL JDBC/R2DBC에서 원본 JSONB와 extract를 같은 SELECT/GROUP BY로
  읽고 `Admin -> 2`, `Pro -> 1` 집계를 얻는다.
- H2 targeted CI와 PostgreSQL nightly targeted job이 재시도 없이 실행되며,
  JUnit XML에서 실행·skip·실패를 구분할 수 있다.
- `git diff --check`, 영향 module compile/test, workflow YAML 검증이 통과하고
  #943과 PR에 exact head와 결과를 연결한다.

## 설계 DoD

- [x] upstream 근거와 현재 repository matrix를 확인했다.
- [x] backend별 테스트 경계와 MySQL skip 사유를 명시했다.
- [x] 기존 fixture와 migration API를 재사용하고 production 범위를 제외했다.
- [x] CI retry/skip 관찰성을 targeted job으로 분리했다.
- [x] 실패 모드, 롤백, acceptance 기준을 정의했다.
