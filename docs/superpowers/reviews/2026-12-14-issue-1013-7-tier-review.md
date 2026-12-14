# #1013 DAO Entity 원자적 낙관적 잠금 7-Tier 코드 리뷰

## 검토 범위와 provenance

- 저장소: `bluetape4k/bluetape4k-exposed`
- 이슈: [#1013](https://github.com/bluetape4k/bluetape4k-exposed/issues/1013), 상위 Epic [#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)
- 기준 브랜치: `develop` at `20ac4de4da48e33e51568c7eeb80a635a9376e93`
- 구현 브랜치: `feat/issue-1013-dao-optimistic-lock`
- 검토 범위: `VersionedEntity`, `VersionedEntityBase`, `VersionedAuditableEntity`, DAO 회귀 fixture, Exposed 1.6.1 public API 경계, ABI, EN/KO README, KDoc, transaction·retry·batch 계약
- 제외 범위: JPA 전체 lifecycle, 자동 retry, private Exposed state 우회, 행별 version predicate를 표현하지 못하는 `EntityBatchUpdate` fallback, 새 모듈과 workshop consumer 예제
- 방식: 단일 개발자 lane의 main-session inline review. 독립 reviewer는 사용자가 요청한 운영 범위에 따라 실행하지 않았으며, 이 문서는 독립 reviewer 승인으로 간주하지 않는다. human-review subgate는 `N/A (single-developer lane)`이다.

## 7-Tier 검토 결과

| Tier | 관점 | 근거와 판정 | 새 미해결 finding |
| --- | --- | --- | --- |
| 1 | 성능 | 성공 경로는 사전 `SELECT` 없이 `id AND version` 조건부 UPDATE 한 번을 실행한다. 충돌 0행에서만 진단 SELECT를 수행하며 retry loop나 bulk fallback은 없다. | 0 |
| 2 | 안정성 | H2 `VersionedEntityTest` 6개가 성공한 audit/version 원자성, conflict pending-state 보존, missing row, refresh/retry, no-op, persisted batch 거부를 확인한다. SQL 실패와 진단 실패에서도 pending write를 복원한다. | 0 |
| 3 | 보안 | 인증·네트워크·secret surface를 추가하지 않는다. `updatedBy`는 기존 `UserContext`를 사용하고 값 바인딩은 Exposed `UpdateStatement`를 따른다. | 0 |
| 4 | 운영 | helper가 transaction/commit/rollback/retry/cancellation을 소유하지 않는다. `CancellationException`을 변환하지 않고 caller transaction 경계를 유지한다. MySQL 충돌 진단은 `SELECT FOR UPDATE`를 사용하고 다른 dialect는 현재 isolation 의미를 따른다. | 0 |
| 5 | 개발자/API | `VersionedEntity<V>`는 version column, 읽은 version, 단조 증가 `nextVersion`을 명시한다. base는 public `writeValues`, `storeWrittenValues`, `refresh(false)`, `EntityCache.data`, `Transaction.registerChange`만 사용하며 새 ABI는 additive다. | 0 |
| 6 | 사용자/호출자 | KDoc와 EN/KO README가 SQL shape, 충돌·missing 예외, 성공 후 refresh, caller-owned retry, persisted `EntityBatchUpdate` 제한과 신규 INSERT 경계를 같은 이름으로 설명한다. | 0 |
| 7 | 통합 | #1005의 낙관적 갱신 예외 계층, #1011의 versioned record 의미, #1012의 audit/user context 계약과 #1013 DAO 범위를 대조했다. ABI baseline과 테스트 fixture가 문서의 public API와 일치한다. | 0 |

## Findings와 처분

이번 최종 inline review에서 새 P0/P1/P2/P3 finding은 확인하지 않았다. 구현 중 발견한 문제는 다음과 같이 처분했다.

| 심각도 | 관찰 | 조치 및 상태 |
| --- | --- | --- |
| P2 | `EntityCache`가 batch update 중 pending entity를 제거한 시점에 관리 캐시 검사를 먼저 하면, 의도한 batch 제한 대신 `IllegalStateException`이 노출될 수 있었다. | persisted entity에 pending write가 있으면 관리 캐시 검사보다 먼저 `UnsupportedOperationException`을 반환하도록 순서를 고정했다. H2 batch 회귀가 통과한다. 해결됨. |
| P2 | 첫 helper 구현은 detekt의 `LongMethod`, `ReturnCount`, `ThrowsCount`, `TooGenericExceptionCaught`를 초과했다. | batch·single update·failure diagnosis를 별도 helper로 나누고, 모든 `Throwable` catch는 pending state 복원 경계에만 제한했다. DAO detekt가 통과한다. 해결됨. |
| P3 | RED fixture의 초기 설명이 production API 추가 전 상태를 계속 가리켰다. | GREEN 이후 문구를 회귀 fixture로 수정해 현재 역할을 정확히 표시했다. 해결됨. |

## 검증 증거와 경계

- RED: production API 추가 전 `VersionedAuditableEntity`, `flush`, version API를 해석하지 못하는 test compilation failure를 확인했다.
- Targeted GREEN: `EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-dao:test --tests 'io.bluetape4k.exposed.dao.versioned.VersionedEntityTest' --rerun-tasks --no-build-cache --no-daemon` — 6 passing.
- Full DAO H2: `EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-dao:test --rerun-tasks --no-build-cache --no-daemon` — 102 passing, 12 pending, `BUILD SUCCESSFUL`.
- Static/API: `:bluetape4k-exposed-dao:compileKotlin`, `compileTestKotlin`, `detekt`, `checkKotlinAbi`가 통과했다. `updateKotlinAbi` diff에는 `io.bluetape4k.exposed.dao.versioned`의 의도한 additive API만 있다. `checkProductionAbi`는 이 모듈에 등록된 task가 아니므로 N/A다.
- 문서/형식: KDoc, EN/KO README, spec, plan, checklist, review, lesson을 읽었고 `git diff --check`가 통과했다. 변경한 한국어 8개 파일에 `audit-korean-terms.mjs --json`을 실행해 `findings: []`를 확인했다.
- 지원 DB 경계: 이번 로컬 증거는 H2다. PostgreSQL/MySQL Testcontainers 실행과 hosted CI exact-head 결과는 PR 이후 별도 증거이며, 이 문서가 대신 증명하지 않는다.

## 최종 판정

**Inline pre-PR review: P0=0, P1=0, P2=0, P3=0 · PASS / hosted CI PENDING**

생산 API, 테스트, 문서, ABI, lifecycle 계약에서 추가 수정 항목은 찾지 못했다. 독립 reviewer는 실행하지 않았고, exact-head hosted CI·GitHub review/thread read-back·mergeability는 PR 생성 후 fresh evidence가 필요하다.

## Writer DoD

- SPW-01: PASS — Exposed 유지보수자를 독자로 정하고 #1013 범위, 선행 이슈, Exposed 1.6.1 source, 테스트와 검증 명령을 고정했다.
- SPW-02: PASS — 범위, 7개 tier, findings, 처분, 검증, 잔여 hosted CI gate와 최종 판정을 기록했다.
- SPW-03: PASS — 한국어 기술 문체를 적용하고 API·명령·예외명·URL·버전 token을 보존했다.
- SPW-04: PASS — production source, test, README, ABI diff, Gradle 결과와 issue contract를 대조했다.
- SPW-05: PASS — 최종 Markdown을 읽어 표, 링크, 코드 token, P0/P1 판정을 확인했다.

## Korean naturalness gate

- KO-01~KO-07: PASS — 사실과 identifier를 잠근 뒤 문장·용어·reader-facing surface를 검토했고, `audit-korean-terms.mjs --json`은 `findings: []`를 반환했다.
