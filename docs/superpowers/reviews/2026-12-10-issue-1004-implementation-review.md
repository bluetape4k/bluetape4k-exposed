# Issue #1004 후보 1 구현 7-tier 검토

## 검토 범위

- 저장소: `bluetape4k/bluetape4k-exposed`
- 기준 브랜치/commit: `develop` / `429fdea6adc93222a50656c615f74786ad3dcc8e`
- 구현 검토 head: `d7f8e49d07f077b1bdb62cbb7e626842e3ecf614`
- 변경 범위: `ExposedR2dbcRepository` 고급 Entity API, README 양 언어, Kotlin ABI, published consumer fixture, 테스트와 계획·설계 자료
- GitHub CI는 PR이 만들어진 뒤 이 구현을 포함한 exact head에서 확인한다.

## 여섯 관점 검토

| 관점 | 검토 출처 | 판정 |
| --- | --- | --- |
| 성능 | 독립 reviewer `review_performance_retry`; 구현 12개 파일과 Exposed 위임 경로 | `P0=0, P1=0`. 불필요한 eager loading, 중복 조회, 새 무제한 수집 경로가 없다. |
| 생명 주기·안정성 | 독립 reviewer `review_stability_retry`; transaction-bound Flow, cancellation, rollback, connection release, retry와 cleanup 경로 | `P0=0, P1=0`. 현 구현은 caller transaction 경계를 보존하고 관련 계약 테스트가 있다. |
| 보안 | 독립 reviewer `review_security_retry`; 입력·SQL·설정 경계와 문서 | `P0=0, P1=0`. typed Exposed query를 위임하며 SQL 문자열 조합, secret, 새 인증 경로가 없다. |
| 운영 | main session inline fallback | `P0=0, P1=0`. 새 connection pool·database 소유권, 설정, logging, metric 또는 배포 단계를 추가하지 않는다. 앱이 가진 `R2dbcDatabase`와 pool의 종료 책임을 문서에 명시한다. |
| 개발자 API·호환성 | main session inline fallback; API dump, KDoc, published consumer fixture | `P0=0, P1=0`. 기존 API를 바꾸지 않고 Exposed 1.6.1 DAO 동작을 추가 default API로 노출한다. `ExperimentalR2dbcDaoApi` opt-in 경계와 DTO repository 분리가 유지된다. |
| 사용자·호출자 | main session inline fallback; README 양 언어와 예제 | `P0=0, P1=0`. Flow 수집 시점, 빈 ID 입력, update callback, `reload(flush)`, `attach(force)`의 영향과 caller-owned transaction을 설명한다. |

독립 검토는 성능·생명 주기·보안 세 lane에서 완료됐다. 최초 여섯 예약은 startup 기한 안에 dispatch되지 않아 native agent 실행 없이 만료 증거를 붙여 취소했다. 재예약한 운영·개발자 API·사용자 관점도 dispatch 전에 기한이 만료되어 취소했다. 이 세 관점은 router의 독립 검토 fallback에 따라 main session이 정확한 diff를 다시 읽어 검토했다. 따라서 여섯 관점의 검토 결과는 기록하지만, 여섯 개 모두 독립 reviewer가 수행했다고 주장하지 않는다.

## 7-tier 증거

1. **소스와 요구사항:** #1004의 API parity 범위 및 Exposed 1.6.1 R2DBC `EntityClass` 구현을 대조했다. `findByIds`는 빈 입력에서 수집 가능한 `emptyFlow()`를 돌려주고, 나머지는 `forIds`, update, reload API에 위임한다.
2. **테스트 결과와 재실행:** 같은 구현 head에서 repository 테스트 6개와 PostgreSQL contract 선택 테스트 13개(그중 Testcontainers 2개), cancellation·rollback·connection release 계약 테스트가 통과했다. publication inventory의 configuration-cache 제약 실패는 `--no-configuration-cache`로 재실행해 통과한 기록이 있다. 리뷰 lane은 테스트를 실행하지 않았다.
3. **생략·실패된 테스트:** 이전 실행 기록은 선택한 테스트의 pass 수는 제공하지만 skipped 수 전체를 보존하지 않았다. 선택되지 않은 DB profile의 테스트까지 실행됐다고 주장하지 않는다. 현재 검토 과정에서 새 테스트는 실행하지 않았으며, PR exact-head CI 결과를 확인한다.
4. **CI와 toolchain:** module `check` 21개 task와 Detekt가 통과했다. PR이 아직 생성되지 않아 hosted CI 결과는 pending이다. 이 검토를 CI 성공으로 간주하지 않는다.
5. **API·ABI:** `checkKotlinAbi`가 통과했고 `api/bluetape4k-exposed-r2dbc-dao.api`에는 `findByIds`, `forIds`, update 두 메서드, `reload`의 additive signature가 반영됐다.
6. **생명 주기·보안:** transaction-bound Flow, cancellation과 rollback, retry 이후 connection 반환, cleanup 실패 시 primary exception 보존을 테스트한다. 리소스 종료는 호출자가 소유한다.
7. **문서·소비자·이력:** `README.md`와 `README.ko.md`, public KDoc, consumer fixture의 positive/negative opt-in 경계를 확인했다. #1004는 Epic #1003 및 대응 workshop 이슈와 연결돼 있다.

## 검증 근거와 남은 항목

- 구현 head `d7f8e49d07f077b1bdb62cbb7e626842e3ecf614`에서 `git diff --check`가 통과했다.
- ABI, module check, Detekt, H2 repository, PostgreSQL contract, consumer validator의 통과 결과는 위 구현 head에서 수집한 사전 검증이다.
- GitHub CI, PR 리뷰와 thread read-back은 PR 생성 후 exact head에서 확인한다.
- 단일 개발자 저장소이므로 추가 maintainer의 human review는 `N/A (single-developer lane)`이다. 이는 independent reviewer 결과와 구분한다.

## 통합 판정

해소되지 않은 P0/P1은 없다. 독립 reviewer 세 관점과 main session inline fallback 세 관점을 구분해 기록했다.

Inline verdict: PASS; P0=0, P1=0.
