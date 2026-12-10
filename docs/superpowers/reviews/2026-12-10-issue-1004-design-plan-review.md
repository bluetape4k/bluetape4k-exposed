# 후보 1 설계·계획 검토

검토 대상:

- 설계: `docs/superpowers/specs/2026-12-10-issue-1004-r2dbc-dao-advanced-api-design.md`
- 계획: `docs/superpowers/plans/2026-12-10-issue-1004-r2dbc-dao-advanced-api-plan.md`
- 근거: JetBrains Exposed 1.6.1 `EntityClass`의 실제 R2DBC source와
  GitHub #1004 acceptance criteria

## 여섯 관점 통합 결과

| 우선순위 | 관점 | 근거 | 조치 |
| --- | --- | --- | --- |
| P0 | 전체 | 공개 API·transaction ownership·rollback 경계가 정의됨 | 없음 |
| P1 | 안정성 | Flow lifetime과 cancellation을 별도 acceptance/test task로 명시함 | 없음 |
| P1 | API/호환성 | upstream default 위임, 기존 메서드 불변, `ExperimentalR2dbcDaoApi` 유지 | 없음 |
| P1 | 사용자/문서 | `findByIds`/`forIds`, update 0/1/다건, reload flush semantics를 KDoc/README 요구사항에 매핑함 | 없음 |
| P1 | 운영/롤백 | canonical develop 미변경, 새 default method만 추가하고 rollback 경계를 계획함 | 없음 |
| P2 | 성능 | warm-up을 보류하고 다중 ID API를 upstream cursor에 위임함 | 별도 benchmark 없이 후보 1 범위에서 종료 |
| P2 | 보안 | 동적 SQL 입력을 받지 않고 Exposed `Op`만 전달함 | 추가 조치 없음 |

## 계획 검증

- 설계의 각 수용 기준이 RED 테스트, production API, README/consumer,
  targeted/ABI/detekt 검증 작업에 순서대로 매핑된다.
- 테스트가 구현보다 먼저 추가되었고, API가 없어서
  `compileTestKotlin`이 실패하는 RED 증거를 확보했다.
- PostgreSQL/Testcontainers 경로와 cancellation은 기존 contract test를
  재사용하며, pool/transaction 소유권은 production 코드가 변경하지 않는다.
- 새 module/dependency를 만들지 않으므로 settings/BOM/CI 신규 작업은
  적용되지 않는다.

## 판정

통합 결과 `P0=0`, `P1=0`이다. P2 성능 benchmark는 warm-up 후속 범위로
명시적으로 보류했으며 후보 1 구현을 진행한다.
