# 후보 1 구현 7-tier 검토

검토 기준 head: `429fdea6adc93222a50656c615f74786ad3dcc8e`에서 시작한
`feat/issue-1004-r2dbc-dao-advanced-api`의 현재 작업 트리

## 1. 소스·계약

- `ExposedR2dbcRepository`는 `EntityClass`의
  `forIds`/update/reload를 얇게 위임한다.
- 빈 ID 입력은 upstream의 수집 불가능한 empty wrapper 대신
  `emptyFlow()`를 반환한다.
- update callback은 non-suspend receiver DSL이고 transaction/commit ownership은
  기존 계약과 같다.
- `warmUp*`, transaction-aware cache, JDBC DAO dependency는 변경하지 않았다.

판정: P0=0, P1=0.

## 2. 테스트·실패/재실행·skip

| 구분 | 결과 | 근거 |
| --- | --- | --- |
| RED | PASS | API 구현 전 `compileTestKotlin`이 새 메서드 unresolved reference로 실패 |
| H2 repository | PASS | `ExposedR2dbcRepositoryTest` 6 passing |
| H2/PG contract | PASS | `EXPOSED_TEST_DB=POSTGRESQL`에서 13 passing, PG 2개 포함 |
| cancellation | PASS | repository `findByIds` Flow 취소 후 rollback/connection release 검증 |
| ABI | PASS | `checkKotlinAbi` 및 갱신된 `api/bluetape4k-exposed-r2dbc-dao.api` |
| detekt/check | PASS | module `check` 21 tasks 성공, detekt 포함 |
| consumer | PASS | staged validator `positive=PASS`, `negative=EXPECTED_FAILURE` |
| 재실행 | PASS | publication inventory의 configuration-cache 실패를 `--no-configuration-cache`로 재실행해 통과 |

실패한 첫 실행은 재현 가능한 로컬 configuration-cache 제약으로 분리 기록했으며,
retry-green 결과가 첫 실패를 숨기지 않도록 위 표에 함께 남겼다.

## 3. CI·toolchain

- PR이 아직 없어 GitHub CI는 실행하지 않았다.
- Gradle/JDK 로컬 module check와 staged publication consumer를 실행했다.
- consumer validator가 `gradle/verification-metadata.xml` 부재를
  `N/A`로 보고했으며, 새 dependency를 추가하지 않았으므로 이 변경의 실패로
  간주하지 않는다.

판정: CI는 PR 단계 pending, 로컬 toolchain P0/P1=0.

## 4. API·ABI·호환성

- 기존 public method와 동작은 그대로 두고 default method만 추가했다.
- baseline delta는 `findByIds`, `forIds`, 두 update callback, `reload`와
  Kotlin synthetic default에 한정된다.
- `ExperimentalR2dbcDaoApi` opt-in과 JDBC DAO 비유입 consumer 검증을 유지했다.

판정: P0=0, P1=0.

## 5. 생명 주기·보안

- 반환 Flow는 caller transaction 안에서 수집하도록 KDoc/README와 테스트에
  명시했다.
- cancellation은 rollback과 pool release 순서를 확인했다.
- SQL 문자열 조합, 인증 정보, 새 외부 dependency, resource ownership 변경이
  없다.

판정: P0=0, P1=0.

## 6. 사용자·문서

- `README.md`, `README.ko.md`에 advanced API 표와 transaction/Flow 예제를
  추가했다.
- published Kotlin fixture가 multi-ID/update/reload와 negative opt-in 경계를
  compile/runtime 검증한다.
- public KDoc은 한국어로 작성했다.

판정: P0=0, P1=0.

## 7. 역사·이슈 추적

- JetBrains Exposed 1.6.1 local source와 #1004 acceptance criteria를
  대조했다.
- Epic #1003과 workshop #283/#252가 live issue로 연결되어 있다.
- 후보 5는 독립 issue로 유지했고, Oracle 범위는 후보 4에만 제외로 기록했다.

판정: P0=0, P1=0.

## 통합 판정

단일 maintainer lane의 human review는 `N/A`이며, 독립 human attestation을
주장하지 않는다. exact diff inline review와 모든 실행 증거를 확인한 결과
P0=0/P1=0이다. PR 생성 전 남은 항목은 GitHub CI와 exact-head PR review뿐이다.
