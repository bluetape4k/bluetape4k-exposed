# MySQL REPEATABLE READ에서 낙관적 잠금 충돌을 진단할 때의 조회 경계

## 상황

PR [#1010](https://github.com/bluetape4k/bluetape4k-exposed/pull/1010)은
`id`와 `expectedVersion`을 함께 조건으로 사용하는 단일 `UPDATE`로 오래된
쓰기를 차단한다. UPDATE 결과가 0이면 같은 transaction에서 일반 `SELECT`를
실행해 `actualVersion`을 구성한다.

MySQL InnoDB `REPEATABLE READ`에서 transaction이 이미 일관 읽기를 시작했다면
이후 일반 `SELECT`도 transaction이 처음 만든 일관 읽기 기준을 따를 수 있다.
충돌 transaction이 version 0을 먼저 읽고 다른 transaction이 version 1로 갱신해
commit하면, 첫 transaction의 조건부 UPDATE는 현재 version 1과
`expectedVersion` 0이 달라 0행을 반환할 수 있다.
하지만 뒤따르는 일반 SELECT는 이전 읽기 기준의 version 0을 반환할 수 있어
`OptimisticLockConflictException.actualVersion`이 `expectedVersion`과 같아질 수
있다. 조건부 UPDATE가 오래된 쓰기를 차단하므로 동시성 안전성은 유지되며, 한계는
충돌 진단 값이 최신 version을 보장하지 않는다는 점이다.

이 동작은 InnoDB의 transaction isolation과 consistent read 규칙에 따른다.
[Transaction Isolation Levels](https://dev.mysql.com/doc/refman/8.4/en/innodb-transaction-isolation-levels.html),
[Consistent Nonlocking Reads](https://dev.mysql.com/doc/refman/8.4/en/innodb-consistent-read.html),
[Locking Reads](https://dev.mysql.com/doc/refman/8.4/en/innodb-locking-reads.html)를
참고한다.

## 결정과 결과

- PR #1010의 원자적 조건부 UPDATE와 호출자 소유 transaction 계약은 유지한다.
- `actualVersion`이 MySQL `REPEATABLE READ`의 기존 transaction 읽기 기준보다
  최신이라고 가정하지 않는다.
- [#1014](https://github.com/bluetape4k/bluetape4k-exposed/issues/1014)에서는 MySQL
  JDBC/R2DBC가 실패한 조건부 UPDATE 뒤 `SELECT FOR UPDATE`를 사용해 current read로
  version을 진단한다. 이 locking read는 호출자가 transaction을 끝낼 때까지 행 lock을
  유지한다. #1014는 Epic
  [#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)에 연결했다.
- MySQL 이외의 dialect에서 `actualVersion`은 호출 transaction의 isolation level에 따른다.
  따라서 이 속성은 모든 dialect에서 항상 가장 최신 version을 보장하지 않으며,
  공개 KDoc과 JDBC/R2DBC README가 이 경계를 설명한다.
- MySQL 8에서 선행 snapshot read, 승자 commit, 패자 conflict 순서를 JDBC와 R2DBC로
  각각 검증했다. 두 테스트는 수정 전 `actualVersion=0`으로 RED였고, current read 적용
  뒤 `actualVersion=1`과 승자 데이터 보존으로 GREEN이 됐다. H2 및 PostgreSQL optimistic
  locking 테스트도 기존 transaction 동작과 호환됨을 확인했다.

## 다음 변경에서 지킬 규칙

- failed compare-and-set 뒤 일반 SELECT로 충돌 상태를 설명할 때는 호출 transaction의
  isolation level과 이미 열린 consistent-read 기준을 확인한다.
- `actualVersion`을 최신 값이라고 설명하기 전에 MySQL `REPEATABLE READ`에서
  transaction 선행 읽기, 승자 commit, 패자 UPDATE 실패 순서를 검증한다.
- 최신 값을 제공해야 한다면 잠금 읽기(current read) 또는 별도 조회 transaction을
  검토하고, missing-row와 version-conflict 구분 및 rollback 소유권 테스트를 유지한다.
- 유사한 비동기 관찰 경계는
  [#815 write-behind 테스트 교훈](2026-09-07-issue-815-write-behind-completion-signals.md)과
  함께 확인한다. 바깥 transaction의 일반 조회가 최신 상태를 보지 못할 수 있다는
  기존 방어 규칙을 낙관적 잠금 진단에도 적용한다.

## Lesson DoD

- [x] SPW-01: 기존 lesson의 독자인 Exposed 유지보수자를 대상으로 #1014의 구현
  결과를 기록했다. 근거는 JDBC/R2DBC repository 소스와 MySQL 8, H2, PostgreSQL
  회귀 테스트 결과이며, 공식 MySQL isolation/locking 문서와 #1010·#1014·#1003을
  연결했다.
- [x] SPW-02: 상황, 결정, 구현 결과, 검증, dialect 한계, 다음 변경의 방어 규칙을
  포함했다.
- [x] SPW-03: 사실과 불확실성을 구분하고 기술 식별자를 유지했다.
  KO-01–KO-06 검토를 완료했고, KO-07은 현재 terminology rule set에 Exposed scope가
  없어 N/A로 기록했다.
- [x] SPW-04: 구현 소스, 테스트 결과, 공식 MySQL isolation/locking 문서와
  #1014의 결정이 일치함을 확인했다.
- [x] SPW-05: 최종 Markdown을 다시 읽고 링크·문장 흐름 및 `git diff --check`를
  확인했다. API 용어와 dialect 경계를 유지했고 근거 없는 계약 주장이 없다.
