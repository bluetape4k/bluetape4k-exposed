# 이슈 #1022 R2DBC 게시 의존성 경계 7-Tier 검토

## 검토 범위와 provenance

- 저장소: `bluetape4k/bluetape4k-exposed`
- 이슈: [#1022](https://github.com/bluetape4k/bluetape4k-exposed/issues/1022)
- 기준 구현 commit: `61af34ef`
- 검토 범위: `exposed/r2dbc` 의존성 경계, staged publication POM/Gradle metadata,
  Kotlin consumer fixture, publication validator, EN/KO README와 R2DBC DAO 문서,
  R2DBC Redisson 테스트의 legacy DAO 전이 제거
- 검토 방식: single-developer lane의 inline 7-Tier review. 독립 reviewer와
  별도 human reviewer는 이 lane에서 실행하지 않았으며, 이 문서는 독립 승인으로
  간주하지 않는다.

## 7-Tier 결과

| Tier | 상태 | 검토 근거 | 미해결 finding |
|---|---|---|---:|
| 1. Source/ownership | PASS | production R2DBC source는 변경하지 않고 `api(project(":bluetape4k-exposed-dao"))`만 제거했다. DAO Entity 경로는 `exposed-r2dbc-dao`로 분리했다. | 0 |
| 2. Dependency/build | PASS | staged POM과 compile/runtime graph에서 `bluetape4k-exposed-dao`, upstream `exposed-dao`·`exposed-jdbc`, 내부 JDBC 모듈을 fail-closed로 거부한다. Gradle metadata 전용 저장소도 유지하며, Redisson 테스트는 legacy DAO cache API에 기대지 않는다. | 0 |
| 3. API/ABI | PASS | `R2dbcRepository` 공개 API 소스는 그대로이며 module `checkKotlinAbi`와 전체 `checkProductionAbi`가 통과했다. DAO Entity 사용자는 `bluetape4k-exposed-r2dbc-dao`를 명시해야 한다는 migration 경계를 문서화했다. | 0 |
| 4. Runtime/lifecycle | PASS | production runtime 로직은 변경하지 않았다. H2 R2DBC 테스트 236개가 통과했고 staged Kotlin consumer의 `JavaExec`도 성공했다. | 0 |
| 5. Test/verification | PASS | R2DBC repository 전용 fixture가 published coordinate를 compile/run하고 compile 29·runtime 39 좌표를 검사한다. 기존 R2DBC DAO 양성·음성 fixture와 R2DBC Redisson H2 테스트도 함께 통과했다. | 0 |
| 6. Docs/migration | PASS | `exposed/r2dbc`와 `exposed-r2dbc-dao` EN/KO README의 DTO/DAO 경계, exclusion 제거 절차, experimental API 선택을 갱신했다. 링크와 Korean terminology audit도 확인했다. | 0 |
| 7. CI/release | WATCH | local publication, ABI, detekt, Ruby contract와 diff 검사는 통과했다. PR exact-head hosted CI와 `exposed-r2dbc-workshop#248`의 exclusion 제거는 게시 후 별도 확인이 필요하다. | 0 |

## 검증 증거

- `./gradlew :bluetape4k-exposed-r2dbc:dependencies --configuration runtimeClasspath`
  → `exposed-r2dbc:1.6.1`만 남고 legacy DAO/JDBC 좌표가 없다.
- baseline staged validator → legacy
  `io.github.bluetape4k.exposed:bluetape4k-exposed-dao:2.2.0`를 발견해 exit 1
  (RED).
- `ruby scripts/publication/validate_downstream_consumer.rb` → exit 0;
  R2DBC repository consumer `compile=29`, `runtime=39`, POM/Gradle graph에
  legacy JDBC DAO/JDBC artifact 없음 (GREEN).
- `EXPOSED_TEST_DB=H2 ./gradlew :bluetape4k-exposed-r2dbc:test` → 236 tests,
  8 skipped, `BUILD SUCCESSFUL`.
- `./gradlew :bluetape4k-exposed-r2dbc:checkKotlinAbi
  :bluetape4k-exposed-r2dbc:detekt` 및 `./gradlew checkProductionAbi` →
  `BUILD SUCCESSFUL`.
- `ruby scripts/publication/validate_downstream_consumer_test.rb` → 9 runs,
  124 assertions, failures/errors 0.
- PR의 첫 hosted CI에서 Redisson 테스트가 `org.jetbrains.exposed.v1.dao.flushCache`
  컴파일 오류로 실패했으며, 이는 제거한 legacy DAO 전이에 기대던 테스트 잔재였다.
  `ExposedEntityRedissonCodecTest`에서 불필요한 DAO cache flush import/call을
  제거한 뒤 `:bluetape4k-exposed-r2dbc-redisson:test`가 269 passing, 1 pending으로
  통과했다.
- Korean terminology audit → 2 files, findings 0; `git diff --check`와 Ruby
  syntax 검사도 통과했다.

## 판정과 경계

P0=0, P1=0, P2=0, P3=0. 이번 변경의 의도적인 migration 경계는
`bluetape4k-exposed-r2dbc`에서 DAO 타입을 전이로 사용하던 consumer가
`bluetape4k-exposed-r2dbc-dao`를 명시해야 한다는 점이다. 이는 이슈 #1022의
R2DBC-only 계약이며 문서와 staged consumer로 고정했다.

Hosted exact-head CI, GitHub review/thread read-back과 mergeability는 PR 생성
후 다시 확인해야 한다. Workshop #248의 기존 exclusion 제거는 이 PR이 게시된
뒤 consumer 저장소에서 별도 검증할 후속 범위다.

## Writer DoD

- SPW-01: 독자, 범위, 기준 commit과 inline review provenance를 고정했다.
- SPW-02: 7개 tier의 근거, finding 수, migration 경계를 기록했다.
- SPW-03: API token과 한국어 기술 문체를 유지했다.
- SPW-04: source, staged publication, consumer graph, test와 ABI 결과를 대조했다.
- SPW-05: 표, 링크, 명령과 잔여 hosted 검증 경계를 다시 확인했다.
