# #946 부호 있는 cursor의 첫 페이지 경계 교훈

## 맥락

`SuspendedQuery.fetchBatchResultFlow`는 첫 선택 컬럼으로 `Int`, `Long`,
`EntityID(Int|Long)`를 허용한다. 기존 ASC 구현은 첫 cursor를 `0L`로
초기화하고 첫 SELECT부터 `cursor > 0` 조건을 적용했다. 따라서 계약상
허용되는 `-1`과 `0` 행이 첫 배치에서 누락됐다. 기존 테스트는 양수
auto-increment ID와 Snowflake ID만 사용해 이 경계를 검증하지 않았다.

## 결정과 결과

- 첫 페이지의 `lastOffset`은 방향과 무관하게 `null`로 시작한다.
- 첫 페이지는 cursor 조건 없이 읽고, 실제 마지막 행의 cursor를 읽은 뒤에만
  다음 페이지 경계를 만든다.
- `-1`, `0`, `1`을 `batch = 2`로 읽는 회귀 테스트에서 ASC는
  `[-1, 0, 1]`, DESC는 `[1, 0, -1]`을 정확히 한 번씩 반환한다.
- 기존 limit/orderBy 복구, where 결합, 빈 결과와 양수 ID 경로는 변경하지
  않았다.

## 검증

- 기존 구현에서 새 H2 회귀 테스트가 `[1]`만 반환하는 RED를 확인했다.
- 수정 후 `SuspendedQueryTest` H2 11개가 통과했다.
- JDBC module H2 전체 테스트는 `211 passing`, `25 pending`으로 종료됐다.
- PostgreSQL과 MySQL 8에서 `SuspendedQueryTest`를 각각 순차 실행해 모두
  `22 passing`으로 확인했다.
- `:bluetape4k-exposed-jdbc:detekt`와 `git diff --check`가 통과했다.

## 발견한 잘못된 가정

auto-increment와 Snowflake fixture가 항상 양수였기 때문에 cursor의 초기
sentinel `0`을 안전한 하한으로 취급했다. 그러나 API가 `Int`/`Long` 컬럼을
허용한다는 사실은 부호 있는 값도 포함한다. 데이터 생성 fixture의 범위를
API 계약의 경계로 오인하면 첫 페이지에서 조용한 누락이 발생한다.

## 다음 작업을 위한 guard

- cursor 기반 페이지네이션은 첫 페이지 상태를 sentinel 값으로 표현하지
  말고 `null` 또는 명시적인 페이지 상태로 표현한다.
- 지원 타입을 넓게 선언한 API는 음수·0·양수 fixture를 함께 사용해 첫
  페이지와 batch 경계를 검증한다.
- ASC와 DESC를 각각 실행하고, 결과 순서와 중복·누락 여부를 모두 비교한다.
- auto-increment fixture만 있는 기존 테스트를 signed cursor 계약의 증거로
  간주하지 않는다.

## Lesson DoD

- SPW-01: Issue #946, 현재 구현, RED/GREEN 결과와 영향 범위를 기록했다.
- SPW-02: 원인, 결정, 결과, 검증, 잘못된 가정과 future guard를 포함했다.
- SPW-03: 한국어 기술 문체와 `cursor`, `batch`, `sentinel` 용어를 일관되게
  사용했다.
- SPW-04: 소스 라인, 테스트 결과, issue 완료 기준에 대조했다.
- SPW-05: 최종 Markdown을 다시 읽고 구조와 명령·식별자를 확인했다.
