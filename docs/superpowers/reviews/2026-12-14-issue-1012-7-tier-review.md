# #1012 감사 필드를 포함한 낙관적 갱신 7-Tier 코드 리뷰

## 검토 범위와 provenance

- 저장소: `bluetape4k/bluetape4k-exposed`
- 이슈: [#1012](https://github.com/bluetape4k/bluetape4k-exposed/issues/1012), milestone `2.2.0`
- 기준 브랜치: `develop` at `75601e2ef6b7dc35739ab33ffdafa4f1c941c2a5`
- 검토 범위: `AuditableJdbcRepository`와 `AuditableR2dbcRepository`의 ID/`VersionedRecord` optimistic update API, 양 backend fixture/test, KDoc, EN/KO README, Kotlin ABI baseline, transaction·rollback·cancellation 계약.
- 제외 범위: DAO `Entity.flush()` 자동 version 증가와 audit 통합([#1013](https://github.com/bluetape4k/bluetape4k-exposed/issues/1013)), 자동 retry, 새 dependency/module.
- 방식: 사용자가 승인한 단일 개발자 lane에서 main session inline 7-Tier review를 수행했다. 독립 reviewer 실행은 요청에 따라 생략했으며, 따라서 이 문서는 독립 reviewer 승인으로 간주하지 않는다. human-review subgate는 `N/A (single-developer lane)`이다.

## 7-Tier 검토 결과

| Tier | 관점 | 근거와 판정 | 새 미해결 finding |
|---|---|---|---|
| 1 | 성능 | 기존 ID 기반 조건부 `UPDATE`를 재사용하고 audit assignment만 같은 statement에 추가한다. 추가 SELECT나 retry loop를 만들지 않으며, 충돌 진단은 기존 경로에 남는다. | 0 |
| 2 | 안정성 | JDBC/R2DBC 각 12개 parameterized case가 H2, PostgreSQL, MySQL V8에서 성공·충돌·없는 행·audit 불변·caller rollback을 확인한다. R2DBC API는 기존 suspend lifecycle과 cancellation 전파를 유지한다. | 0 |
| 3 | 보안 | 사용자 입력 파서, 인증 endpoint, secret, 네트워크 경계를 추가하지 않는다. `updatedBy`는 기존 `UserContext` 기본값 또는 명시 인자를 사용하고 SQL은 Exposed statement binding을 따른다. | 0 |
| 4 | 운영 | helper가 transaction/commit/rollback/retry를 생성하지 않아 caller-owned 경계가 보존된다. JDBC/R2DBC 모듈 전체 테스트와 detekt가 통과했고, hosted CI는 PR 생성 후 exact head에서 별도로 확인해야 한다. | 0 |
| 5 | 개발자/API | ID overload와 `VersionedRecord` constrained top-level overload가 기존 `updateByIdOptimistic`에 위임한다. version column과 `nextVersion`은 호출자가 명시하며 callback은 업무 컬럼만 소유한다. ABI diff는 새 메서드/extension만 포함한다. | 0 |
| 6 | 사용자/호출자 | JDBC/R2DBC EN/KO README와 KDoc이 한 문장 compare-and-set, stale/missing 예외, 실패 시 업무·audit 불변, transaction/retry/cancellation 계약과 예제를 설명한다. | 0 |
| 7 | 통합 | #1005의 원자적 update 계약, #1011의 `VersionedRecord`, #1013의 DAO 제외 경계를 함께 대조했다. 테스트·문서·ABI·checklist·lesson이 같은 API 이름과 범위를 사용한다. | 0 |

## Finding과 조치

이번 inline 통합 검토에서 새 P0/P1/P2/P3 finding은 확인하지 않았다. 초기 구현 중 발견된 두 가지 문제는 다음과 같이 처분했다.

| 심각도 | 관찰 | 조치 및 현재 상태 |
|---|---|---|
| P2 | 최초 RED fixture가 canonical checkout에 잘못 생성됨 | 즉시 미추적 파일을 제거하고 격리 worktree에 재생성했다. lesson과 receipt에 경로 경계 증거를 남겼다. 해결됨. |
| P2 | rollback 테스트가 같은 transaction의 fixture setup까지 되돌림 | winner update 뒤 `commit()`하고 stale 충돌 후 caller-owned `rollback()`을 검증하도록 수정했다. 양 backend targeted suite가 통과한다. 해결됨. |
| P3 | R2DBC 신규 테스트의 두 줄이 detekt 최대 길이를 초과함 | 매개변수 목록을 여러 줄로 정리했고 JDBC/R2DBC detekt가 통과한다. 해결됨. |

## 검증 증거와 경계

- RED: production API 추가 전에 JDBC/R2DBC targeted compilation이 `Unresolved reference 'auditedUpdateByIdOptimistic'`로 실패했다.
- Targeted GREEN: `AuditableJdbcRepositoryOptimisticLockingTest` 12 passing, `AuditableR2dbcRepositoryOptimisticLockingTest` 12 passing; 각 H2/PostgreSQL/MySQL V8.
- 전체 모듈: JDBC `632 passing, 20 pending`, R2DBC `449 passing, 17 pending`; 두 Gradle task가 `BUILD SUCCESSFUL`로 종료했다.
- 정적/컴파일: JDBC/R2DBC detekt 통과, `compileKotlin` 통과, `checkKotlinAbi` 통과. ABI baseline에는 의도한 새 API만 추가했다.
- 문서/형식: 네 README(KO/EN)와 두 KDoc을 읽어 parity를 확인했으며 `git diff --check`가 통과했다.
- PR exact-head hosted CI, GitHub review/thread read-back, mergeability와 merge 후 canonical sync는 PR 생성 뒤 fresh evidence가 필요하다. 이 로컬 리뷰는 이를 선행 증명하지 않는다.

## 최종 판정

**Inline pre-PR review: P0=0, P1=0, P2=0, P3=0 · PASS / hosted CI PENDING**

코드·테스트·문서·ABI·운영 계약에서 추가 수정 항목은 찾지 못했다. 독립 reviewer는 실행하지 않았으며, PR 생성과 hosted CI exact-head 검증을 다음 gate로 남긴다. #1013 DAO flush 통합은 범위 밖이다.

## Writer DoD

- SPW-01: Exposed 유지보수자를 독자로 정하고 범위, provenance, 독립 review 생략 경계를 고정했다.
- SPW-02: 7개 tier, finding, 조치, 검증, 판정과 잔여 CI gate를 기록했다.
- SPW-03: 한국어 기술 문체를 적용하고 API·명령·예외명·URL token을 보존했다.
- SPW-04: source, test, detekt, ABI, README와 이슈 범위를 대조했다.
- SPW-05: 최종 Markdown을 읽고 표·링크·코드 token을 확인했다.
