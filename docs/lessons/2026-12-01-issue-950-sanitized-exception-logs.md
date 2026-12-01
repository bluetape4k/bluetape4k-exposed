# #950 예외 로그 민감정보 경계 교훈

## 맥락

[#945](https://github.com/bluetape4k/bluetape4k-exposed/issues/945)의 로그
비노출 작업 이후에도 네 경로가 `Throwable`을 logger 인자로 전달하고 있었다.
예외 message와 stack trace에는 호출자 입력, SQL, connection 정보, payload가
섞일 수 있으므로, 로그에 고정된 안전 metadata만 남기는 경계를 별도 이슈
[#950](https://github.com/bluetape4k/bluetape4k-exposed/issues/950)로 추적했다.

대상은 Spring Modulith JDBC Caffeine repository, Spring Boot R2DBC declared
query, JDBC schema migration helper, MySQL WKB parser다.

## 결정과 결과

- 네 production 경로에서 `log.warn(e)`와 `log.error(ex)` 형태의 Throwable
  첨부를 제거했다.
- 로그에는 작업명과 타입명, cache mode, table 목록, SRID/WKB 크기처럼
  제한된 진단 metadata만 남기고, exception type만 안전한 분류 정보로
  기록했다.
- `CancellationException` 재전파와 원래 실패의 propagation은 유지했다.
  WKB parser의 실패 결과와 R2DBC fallback 동작도 변경하지 않았다.
- 각 경로에 synthetic sentinel 예외를 주입하는 Logback `ListAppender`
  회귀를 추가했다. 테스트는 formatted message에 sentinel이 없고
  `throwableProxy`가 null인지 함께 확인한다.

## 검증 결과

| 범위 | 결과 |
|---|---:|
| R2DBC sentinel 회귀 | 1 통과 |
| MySQL WKB sentinel 회귀 | 1 통과 |
| JDBC schema sentinel 회귀 | H2/PostgreSQL/MySQL 3 통과 |
| Spring Modulith sentinel 회귀 | 1 통과 |
| Spring Boot R2DBC 전체 모듈 | 320 통과 |
| MySQL8 전체 모듈 | 60 통과 |
| JDBC 전체 모듈 | 589 통과 |
| Spring Modulith 전체 모듈 | 77 통과 |
| production source audit | 네 대상 파일의 `log.warn(e)`/`log.error(ex)` 0건 |
| `git diff --check` | 통과 |

첫 회귀 실행은 네 경로 모두에서 `throwableProxy`가 남는 의도한 RED를
검출했다. 이후 production 변경 후 재실행에서 모두 GREEN이 되었으며,
JDBC 전체 테스트의 첫 컴파일 실패는 새 assertion import 누락으로 진단해
수정했다. 테스트는 Docker-backed DB를 병렬 실행하지 않고 순차 실행했다.

## 재발 방지

1. 실패 로그를 변경할 때는 message sentinel과 Logback `throwableProxy`를
   함께 검사한다. formatted message만 확인하면 logger가 별도 stack trace를
   출력하는 회귀를 놓칠 수 있다.
2. `Throwable`을 로그 인자로 전달하는 sibling 경로를 repository 전체에서
   검색하고, safe operation/type metadata를 명시한다.
3. 예외를 삼키는 경로에서도 cancellation과 원래 실패 전파 계약을 먼저
   고정한 뒤 로그만 정제한다.
4. 기존 민감 로그 lesson([#945](./2026-11-23-issue-945-sensitive-log-redaction.md))
   과 후속 이슈를 연결해 동일한 비노출 규칙을 재사용한다.

## 남은 검증 경계

이 작업은 아직 커밋·PR·원격 CI 전 단계다. exact-head GitHub checks,
review/thread read-back, merge 후 canonical branch 검증은 PR 생성 뒤 수행한다.
