# 이슈 #1004 Exposed R2DBC DAO Flow·reload 교훈

## 상황

`ExposedR2dbcRepository`에 다중 ID 조회와 Entity update/reload API를 추가했다. 구현 전 테스트 컴파일은 아직 구현하지 않은 메서드 참조를 해석하지 못해 실패했고, 구현 중에는 빈 ID 입력과 `reload(flush = true)`의 동작을 별도로 확인해야 했다.

## 결정

- ID 목록이 비어 있으면 `EntityClass.forIds`를 호출하지 않고 `emptyFlow()`를 반환한다. 비어 있지 않은 목록의 누락 ID·중복 ID 처리는 Exposed DAO 의미를 그대로 따른다.
- `findByIds`가 반환하는 Flow는 호출자가 소유한 transaction 안에서만 수집한다. 취소도 원래 transaction으로 전달해 rollback과 커넥션 반환이 끝나도록 한다.
- `reload`는 같은 Entity 객체를 보장하지 않는다. `flush = true`는 대기 중인 변경을 먼저 저장한 뒤 Entity를 다시 읽으므로, 테스트는 객체 동일성 대신 재조회한 값과 transaction 종료 후 저장 결과를 검증한다.
- API 추가 뒤에는 Kotlin ABI baseline과 게시 좌표 소비자 검증을 함께 한다. 소비자 fixture는 실험 API opt-in이 없는 구성의 실패도 검증해 호출자가 opt-in 경계를 우회하지 못하게 한다.

## 놓치기 쉬운 점

Exposed `EntityClass.forIds`는 중복을 제거한 ID가 비어 있으면 `EmptySizedIterable`을 반환한다. 이 iterable은 순회할 수 없으므로 `Flow` 어댑터는 빈 입력에서 `emptyFlow()`를 반환해야 한다.

또한 `reload(flush = true)`는 기존 객체를 다시 조회하는 편의 메서드가 아니라 flush와 cache 교체를 포함한다. 호출자는 반환값을 사용하고, 테스트도 flush 전후 값과 transaction 종료 후 저장 상태를 확인해야 한다.

`EntityClass.forEntityIds`는 중복 ID를 제거한 뒤 `id IN (...)` 조회를 만들지만 `ORDER BY`를 지정하지 않는다. 따라서 조회 결과의 순서는 보장되지 않는다. 순서가 계약에 포함되지 않은 테스트는 기대 결과와 실제 ID를 정렬해 비교하고, 중복 제거 여부도 계속 검증해야 한다.

## 결과와 검증

- `./gradlew :bluetape4k-exposed-r2dbc-dao:test --tests 'io.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcRepositoryTest'`: 6개 통과. 다중 ID, 빈 입력, update callback, reload 동작을 확인했다.
- `EXPOSED_TEST_DB=POSTGRESQL ./gradlew :bluetape4k-exposed-r2dbc-dao:test --tests 'io.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcDaoContractTest'`: 13개 통과. PostgreSQL Testcontainers 2개와 Flow 취소 후 rollback·커넥션 반환을 포함한다.
- `./gradlew :bluetape4k-exposed-r2dbc-dao:check --no-configuration-cache`: 21개 task 통과. 모듈 `detekt`와 `checkKotlinAbi`도 통과했다.
- `ruby scripts/publication/validate_downstream_consumer_test.rb`: 7개 테스트, 96개 assertion, 실패·오류 0개. `ruby scripts/publication/validate_downstream_consumer.rb`는 opt-in을 선언한 fixture를 통과시키고 opt-in 누락 fixture를 예상대로 거부했다.
- PR 생성 전에는 GitHub CI가 실행되지 않았다. PR #1009 생성 후 리뷰에서 무정렬 `IN` 조회 결과의 순서에 의존하는 테스트가 발견되어 ID 정렬 비교로 수정했다. 수정한 head의 CI와 재리뷰는 아직 완료되지 않았다.

## 다음 guard

Exposed DAO의 cursor-backed Flow를 repository API로 감쌀 때는 다음을 확인한다.

1. 빈 입력을 실제로 수집해 빈 결과를 반환하는가?
2. 누락·중복 ID 처리가 upstream 계약과 같은가? 결과 순서는 명시적 `ORDER BY`가 있을 때만 검증하는가?
3. Flow 수집과 cancellation이 caller transaction 및 자원 정리 경계 안에 있는가?
4. `reload`의 flush 옵션과 반환 Entity의 cache 교체를 문서화하고, 반환값 및 commit 이후 상태를 검증하는가?
5. API baseline, positive consumer, opt-in 누락 negative consumer를 함께 확인하는가?

## Writer gate

- `SPW-01`: PASS — #1004, PR #1009, Exposed `EntityClass.forEntityIds` source, 두 수정 테스트, 선행 로컬 검증과 새 head CI 대기 상태를 근거로 고정했다.
- `SPW-02`: PASS — 상황, 결정, 발견한 경계, 검증과 순서 비결정성 재발 방지 guard를 기록했다.
- `SPW-03`: PASS — KO-01~KO-07을 적용해 한국어 기술 문체를 검토하고 API·명령·환경 변수 이름을 보존했다.
- `SPW-04`: PASS — Exposed `forEntityIds`의 `distinct()`/`id inList` 구현과 무정렬 조회, 정렬 비교 테스트, 이전 H2·PostgreSQL·ABI·consumer 검증을 대조했다. 기존 PR head의 CI와 수정 head의 CI 상태를 구분했다.
- `SPW-05`: PASS — 최종 Markdown을 읽어 제목·목록·문단과 claim traceability를 확인했다.

## Korean naturalness gate

- `KO-01`~`KO-07`: PASS — source와 검증 사실을 잠근 뒤 한국어 문장을 검토했다. `audit-korean-terms.mjs --json`은 `findings: []`를 반환했다. Exposed 전용 규칙은 없으므로 도메인 용어는 수동으로 확인했다.
