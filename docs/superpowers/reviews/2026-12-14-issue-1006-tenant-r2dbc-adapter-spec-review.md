# #1006 설계 명세 6관점 리뷰

## 리뷰 범위와 기준

- 대상: `docs/superpowers/specs/2026-12-14-issue-1006-tenant-r2dbc-adapter-design.md`
- 기준 ref: `a33e35600421d4ce5df8ee8bf93c1b1def84dc1c`
- 이슈: `bluetape4k/bluetape4k-exposed#1006`
- 연계 consumer: `exposed-workshop#285`, `exposed-r2dbc-workshop#249`
- 리뷰 방식: 단일 maintainer lane의 inline 6관점 리뷰. 별도 human reviewer는
  `N/A (single-developer lane)`이며, 이는 설계·구현·CI·exact-head 검증을 생략한다는 뜻이 아니다.
- 검토 근거: 현재 Ktor tenant resolver, `exposed/tenant-jdbc` registry, 공유
  `R2dbcConnectionFactoryRegistry`, JetBrains Exposed 1.6.1 source, 중앙 catalog와 GNO #39 설계.

## 관점별 결과

| 관점 | 검토 결과 | 심각도 | 조치 |
|---|---|---:|---|
| Performance | `resourceFor`/`databaseFor`는 불변 map exact lookup이며 transaction마다 factory를 만들지 않는다. close는 독립 resource를 순차 종료한다. | P2 | contention/동시 lookup-close 테스트를 계획에 포함한다. 별도 benchmark는 hot path 변경이 아니므로 N/A로 기록한다. |
| Stability | R2DBC close는 `Mono`이고 Exposed unregister는 동기 API이므로, sync 생성 실패에서 비동기 close를 막으면 event-loop 위험이 있다. | P1 (해결) | 생성 factory와 owned 조립 실패 cleanup을 `suspend` 경계로 고정하고 `.block()`/`runBlocking` 우회를 금지했다. cancellation과 close signal cache를 수용 기준에 추가했다. |
| Security | unknown tenant가 default DB로 fallback하지 않고, key·URL·credential을 로그/예외에 복제하지 않는다. authorization은 caller 책임으로 분리된다. | P2 | 고정 오류·log redaction 회귀와 Ktor context 선행 검사를 계획에 포함한다. |
| Operator/Ops | adapter와 shared registry의 ownership 경계, close 순서, failure aggregation이 명시되어야 shutdown에서 pool을 이중 종료하지 않는다. | P1 (해결) | `createBorrowed`/`createOwned` 이름, manager-unregister→registry-close 순서, ordinary/fatal aggregate 규칙, lifecycle log 규칙을 명세에 고정했다. |
| Developer/API | 기존 resolver overload를 지우면 ABI와 consumer migration이 깨진다. `bt4k.r2dbc.pool`과 `bt4k.bluetape4k.r2dbc` alias를 혼동할 위험이 있었다. | P1 (해결) | 기존 overload를 보존하고 additive registry overload를 추가한다. public registry API에는 `bt4k.bluetape4k.r2dbc`를 사용하며 catalog 변경 없음으로 명시했다. |
| User/caller | caller가 `suspendTransaction {}`을 사용하면 Exposed global primary DB로 drift할 수 있다. startup·shutdown 호출 위치가 예제에서 모호하면 ownership을 잘못 선택할 수 있다. | P2 (해결) | `databaseFor`/`withTenantTransaction`의 명시적 DB 계약, startup coroutine 요구, borrowed/owned 선택 규칙과 no-default 문서를 DoD에 포함했다. |

## 통합 점검

1. **경계 중복**: shared registry가 factory ownership/alias/close를 소유하고 adapter는 Exposed
   database manager와 tenant lookup만 소유한다. 두 state machine을 합치지 않는다.
2. **비동기 cleanup**: `createOwned` 조립 실패를 `suspend` factory 안에서 정리하므로 provider가
   event-loop를 동기 차단하지 않는다. `closeSuspending`도 `NonCancellable` cleanup 후 원래
   cancellation을 보존하도록 계획한다.
3. **기존 호환성**: `ktor/tenant-r2dbc`의 resolver signature, meter/error mapping과 기존 테스트를
   유지한다. 새 core module은 opt-in artifact다.
4. **등록/출시 증거**: settings auto-discovery만 믿지 않고 BOM, publication inventory, ABI,
   CI/Nightly path filter, Kover non-empty report와 dependency boundary를 계획에 명시했다.
5. **소비자 예제**: #285와 #249는 provider merge 이후 별도 작업이며, provider branch에서
   workshop 소스를 수정하지 않는다.
6. **문서 품질**: 한국어 technical register와 source ledger를 유지하고 terminology audit에서
   발견한 `snapshot` loanword를 불변 매핑/키 집합으로 교정했다.

## 잔여 위험과 계획 연결

| 위험 | 구현 계획의 검증 위치 |
|---|---|
| `TransactionManager.closeAndUnregister` 실패가 다른 database cleanup을 중단 | lifecycle failure test에서 역순·best effort와 suppressed identity 검증 |
| shared registry close signal 재사용 또는 이미 닫힌 registry | borrowed/owned close race와 pre-closed registry test |
| Ktor context와 registry lookup 순서 역전 | missing/unknown/cancelled/A-B concurrent Ktor test |
| public API/README/ABI drift | `updateKotlinAbi`, `checkKotlinAbi`, EN/KO README parity, dependency graph task |

## 판정

- P0: 0
- P1: 0 (stability/operator/API의 설계 결함을 명세에 반영해 해소)
- P2: 0 (계획·문서 검증으로 모두 추적)
- P3: 0
- 설계 관점 리뷰: **PASS**
- 다음 게이트: 구현 계획 작성 → 6관점 계획 리뷰 → 사용자 문서 승인

## Writer gate

- SPW-01: PASS — 대상 spec, reader, 기준 ref, source ledger와 연계 이슈를 고정했다.
- SPW-02: PASS — 관점별 finding, 조치, 통합 점검, 잔여 위험과 판정을 포함했다.
- SPW-03: PASS — 한국어 technical register와 정확한 API/identifier 보존을 확인했다.
- SPW-04: PASS — 각 P1/P2 finding이 spec의 구체적인 계약·계획 연결로 추적된다.
- SPW-05: PASS — 표·heading·code token을 재독했고 미해결 placeholder가 없다.
