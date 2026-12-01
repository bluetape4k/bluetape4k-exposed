# #954 R2DBC repository helper와 DAO의 모듈 경계 설계

## 문서 상태

- 저장소: `bluetape4k-exposed`
- 이슈: [#954](https://github.com/bluetape4k/bluetape4k-exposed/issues/954)
- 상위 추적: [#941](https://github.com/bluetape4k/bluetape4k-exposed/issues/941), [#964](https://github.com/bluetape4k/bluetape4k-exposed/issues/964)
- 선행 설계: [#942 설계](2026-11-24-issue-942-r2dbc-dao-design.md)
- 연결 구현 이슈: [#956](https://github.com/bluetape4k/bluetape4k-exposed/issues/956), [#957](https://github.com/bluetape4k/bluetape4k-exposed/issues/957), [#958](https://github.com/bluetape4k/bluetape4k-exposed/issues/958), [#959](https://github.com/bluetape4k/bluetape4k-exposed/issues/959), [#960](https://github.com/bluetape4k/bluetape4k-exposed/issues/960), [#961](https://github.com/bluetape4k/bluetape4k-exposed/issues/961), [#962](https://github.com/bluetape4k/bluetape4k-exposed/issues/962), [#963](https://github.com/bluetape4k/bluetape4k-exposed/issues/963)
- 설계 승인: 사용자 승인 완료 (2026-12-02)
- 기준 ref: `origin/develop` / `5518a04b1e1c8a8acac072338e2a33c607fad5da`
- 작업 branch: `docs/issue-954-r2dbc-dao-boundary`
- 현재 범위: 설계·호환성 계약·검증 계획. production 구현, PR 생성, 병합, 배포는 포함하지 않는다.

## 문제와 결정

Exposed 1.6.1의 `exposed-dao-r2dbc`는 `exposed-dao`와 같은 단순 이름의
DAO 타입을 제공한다. 현재 `bluetape4k-exposed-r2dbc`는 자체 production
source나 공개 ABI에서 JDBC DAO를 사용하지 않지만
`bluetape4k-exposed-dao`를 `api` 의존성으로 노출한다. 그 결과 일반 R2DBC
repository helper를 사용하는 소비자에게 JDBC DAO가 자동 유입되고,
`bluetape4k-exposed-r2dbc-dao`를 추가하면 JDBC DAO와 R2DBC DAO의 타입 이름이
충돌한다.

**결정:** 기존 `bluetape4k-exposed-r2dbc`에서
`bluetape4k-exposed-dao`의 `api` 의존성만 제거해 helper와 upstream R2DBC DAO가
같은 소비자 classpath에 놓일 수 있는 최소 경계를 만든다. 이 변경은 기존
R2DBC helper의 선언된 source/API/ABI를 바꾸지 않지만, JDBC DAO를 우연히
transitive dependency로 사용하던 소비자에게는 명시적 의존성 추가가 필요한
POM migration이다.

Spring Boot R2DBC 어댑터는 이 설계에서 새 DAO 경로로 전환하지 않는다.
`spring-boot/common`의 공개 `ExposedPersistentEntity.getEntityClass()`가
upstream JDBC `EntityClass`를 반환하므로, Spring Data DTO/`ResultRow` 경로와
Exposed R2DBC Entity 경로는 서로 다른 지원 조합으로 유지한다.

## 현재 근거

### 모듈과 공개 경계

| 경로 | 현재 근거 | 설계 판정 |
|---|---|---|
| `exposed/r2dbc/build.gradle.kts:15-16` | `:bluetape4k-exposed-core`와 `:bluetape4k-exposed-dao`를 `api`로 선언한다. | `exposed-dao` `api` edge를 제거한다. |
| `exposed/r2dbc/src/main/kotlin/.../R2dbcRepository.kt:109-123` | helper는 `IdTable`, `ResultRow`, Exposed R2DBC DSL만 사용한다. | JDBC DAO dependency가 production source/API에 필요하지 않다. |
| `api/bluetape4k-exposed-r2dbc.api` | 선언된 helper와 Exposed core/R2DBC 타입만 포함하며 DAO 타입은 없다. | ABI dump는 변경하지 않는다. |
| `exposed/r2dbc-dao/build.gradle.kts:9-10` | upstream `exposed-dao-r2dbc`와 `bluetape4k-exposed-core`만 `api`로 노출한다. | DAO 전용 artifact의 독립 경계를 유지한다. |
| `api/bluetape4k-exposed-r2dbc-dao.api` | 현재 0줄인 dependency-only 모듈 baseline이다. | production API 추가 시 [#962]에서 allowlist와 baseline을 전환한다. |

### 게시 POM과 의존성 그래프

기준 ref에서 `generatePomFileForBluetapeExposedPublication`을 실행해 얻은
POM은 다음과 같다.

- `bluetape4k-exposed-r2dbc` POM에
  `io.github.bluetape4k.exposed:bluetape4k-exposed-dao`가 compile dependency로
  들어간다. 해당 artifact가 upstream `org.jetbrains.exposed:exposed-dao`를
  다시 노출하므로 JDBC DAO가 소비자 그래프에 전파된다.
- `bluetape4k-exposed-r2dbc-dao` POM에는 DAO 관련 API dependency로
  `org.jetbrains.exposed:exposed-dao-r2dbc:1.6.1`과
  `bluetape4k-exposed-core`가 들어간다. 기존
  `bluetape4k-exposed-r2dbc`나 JDBC DAO는 직접 포함하지 않는다.

따라서 문제의 직접 원인은 `r2dbc` production API가 아니라 게시 POM의
불필요한 transitive edge다. #954 구현에서는 before/after POM과 Gradle
Module Metadata를 모두 비교하고, resolved compile/runtime graph에서도
`org.jetbrains.exposed:exposed-dao`와
`io.github.bluetape4k.exposed:bluetape4k-exposed-dao`가 사라졌는지 확인한다.

### Spring Boot 경로

- `spring-boot/common/build.gradle.kts:24`는
  `org.jetbrains.exposed:exposed-dao`를 `api`로 노출한다.
- `spring-boot/common/.../ExposedPersistentEntity.kt:13-19`는 공개 메서드
  `getEntityClass(): EntityClass<*, *>?`를 제공한다.
- `spring-boot/r2dbc/build.gradle.kts:25,37`는 common과
  `bluetape4k-exposed-r2dbc`에 의존한다.
- `spring-boot/r2dbc/.../ExposedR2dbcRepository.kt:29-80`는
  `CoroutineCrudRepository`, `ResultRow`, `IdTable` 기반 DTO 계약이다.

이 경로는 현재 Spring Data DTO 어댑터의 공개 계약이다. 이를 R2DBC DAO
Entity API로 바꾸거나 common에서 JDBC DAO를 제거하는 것은 #954의 최소 경계를
넘으며, 별도 API/ABI·Spring Data migration 설계가 필요하다.

### 기존 소비자 검증의 공백

현재 `scripts/publication/fixtures/r2dbc-dao-kotlin`은
`bluetape4k-exposed-r2dbc-dao`만 게시 좌표로 소비하고
`newSuspend`, relation `Flow`, `attach()`와 experimental opt-in을 검증한다.
그러나 `bluetape4k-exposed-r2dbc` helper를 같은 fixture에 추가해 함께
컴파일·실행하는 경로는 없다. 기존 fixture의 JDBC DAO 금지 검사는 유지하고,
두 artifact를 함께 사용하는 별도 fixture를 추가해야 한다.

### Catalog·BOM·모듈 등록

- `settings.gradle.kts:170-174`가 `exposed/*`를 자동 등록하므로
  `bluetape4k-exposed-r2dbc-dao`는 이미 등록되어 있다.
- 중앙 dependencies의 `exposed-dao-r2dbc` alias와 `exposed = 1.6.1` version
  ref는 [dependencies#298](https://github.com/bluetape4k/bluetape4k-dependencies/pull/298)에서
  준비되어 있다. 이번 경계 수정에는 version key, catalog tag, 새 module을
  추가하지 않는다.
- BOM은 두 게시 좌표를 계속 포함한다. 변경 대상은 `r2dbc`의 dependency edge,
  publication validator, consumer fixture, CI 및 양언어 문서다.

## 지원 조합과 호환성 계약

| 소비자 구성 | 현재 상태 | 설계 후 상태 | 근거와 사용 규칙 |
|---|---|---|---|
| `bluetape4k-exposed-r2dbc` + `bluetape4k-exposed-r2dbc-dao` | 미지원 | **지원** | 일반 `R2dbcRepository` helper와 upstream R2DBC DAO를 함께 사용한다. resolved graph에 JDBC DAO가 없어야 한다. |
| `bluetape4k-exposed-r2dbc-dao` 단독 | 지원 | 지원 | Exposed R2DBC DAO의 experimental opt-in과 caller-owned lifecycle을 따른다. |
| `bluetape4k-exposed-r2dbc` + 명시적 `bluetape4k-exposed-dao` | 우연히 가능 | **레거시 지원** | JDBC DAO를 실제로 사용하는 소비자는 의존성을 직접 선언한다. 이 조합에는 R2DBC DAO를 추가하지 않는다. |
| `spring-boot-r2dbc` 단독 | 지원 | 지원 | 기존 Spring Data DTO/`ResultRow` API와 common의 JDBC `EntityClass` 계약을 유지한다. |
| `spring-boot-r2dbc` + `bluetape4k-exposed-r2dbc-dao` | 미지원 | **계속 미지원** | common의 JDBC DAO 공개 API와 upstream R2DBC DAO의 타입 충돌을 피한다. 새 Entity 경로는 Spring Boot adapter와 분리한다. |

지원 조합은 artifact 이름만이 아니라 resolved dependency graph로 판정한다.
`spring-boot-r2dbc`를 fixture에 넣지 않는 것은 누락이 아니라, 현재 공개
Spring Data 계약을 보존하기 위한 명시적 경계다.

## 대안과 선택 이유

### A. 기존 `r2dbc`의 불필요한 `api` edge 제거 — 선택

`exposed/r2dbc/build.gradle.kts`에서
`api(project(":bluetape4k-exposed-dao"))`를 제거한다. production source,
패키지, 클래스, ABI baseline은 그대로 두고 POM/Module Metadata의 직접
의존성만 줄인다.

- 장점: 가장 작은 변경으로 현재 helper의 공개 ABI를 보존한다.
- 장점: 별도 compatibility artifact나 새 catalog alias가 필요 없다.
- 장점: 기존 `r2dbc-dao` dependency-only 모듈과 generic helper를 같은
  consumer에서 검증할 수 있다.
- 제약: JDBC DAO를 transitive dependency로만 사용하던 소비자는 명시적
  `bluetape4k-exposed-dao` 선언으로 migration해야 한다.
- 제약: `spring-boot-r2dbc`의 JDBC `EntityClass` 경계는 해결하지 않으므로,
  그 조합은 계속 지원하지 않는다.

### B. 새 repository module을 만들고 기존 artifact를 compatibility aggregator로 유지 — 보류

기존 source를 `bluetape4k-exposed-r2dbc-repository`로 옮기고 기존
`bluetape4k-exposed-r2dbc`를 `r2dbc-dao`와 섞이지 않는 compatibility
aggregator로 남기는 방법이다.

- 장점: 기존 POM의 transitive DAO edge를 유지할 수 있다.
- 제약: 새 published coordinate, catalog/BOM inventory, ABI baseline, CI,
  consumer fixture와 문서가 추가된다.
- 제약: 사용자가 기존 artifact를 계속 선택하면 helper와 R2DBC DAO 공존
  문제를 해결하지 못한다.
- 판정: 현재 source가 DAO를 사용하지 않는다는 근거에 비해 migration surface가
  크므로 선택하지 않는다. A로 해결할 수 없는 실제 consumer break가 발견될
  때만 재검토한다.

### C. Gradle exclusion/capability 또는 shading으로 충돌 회피 — 제외

소비자마다 transitive exclusion을 요구하거나 package relocation을 적용하면
Maven POM, Gradle Module Metadata, Kotlin source와 runtime의 해석 결과가
달라진다. Exposed의 동일 타입 이름 충돌을 게시 artifact 수준에서 해결하지
못하며, 숨은 설정을 지원 계약으로 만들게 되므로 채택하지 않는다.

## 선택안의 실행 계약

### 모듈·의존성 변경

1. `exposed/r2dbc`의 `bluetape4k-exposed-dao` `api` 선언을 제거한다.
2. `exposed/r2dbc`의 공개 source, package, Kotlin ABI와 일반 R2DBC helper
   동작은 변경하지 않는다.
3. `exposed/r2dbc-dao`는 upstream `exposed-dao-r2dbc`를 재노출하는 얇은
   경계를 유지한다. 새 wrapper나 안정 Bluetape DAO API는 #956/#958의 별도
   설계·구현에서 다룬다.
4. `spring-boot/common`과 `spring-boot/r2dbc`는 이번 issue에서 변경하지
   않는다. 이 모듈들은 기존 Spring Data DTO 경로의 ABI owner다.

### Migration

기존 소비자가 `bluetape4k-exposed-r2dbc`만 선언하고 우연히 따라온 JDBC DAO
타입을 사용했다면 다음 중 하나를 선택한다.

```kotlin
// 기존 JDBC DAO를 계속 사용할 때
implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-dao")

// Exposed R2DBC DAO로 전환할 때
implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-r2dbc-dao")
```

두 번째 경로는 `ExperimentalR2dbcDaoApi` opt-in, `suspendTransaction()` 안의
DAO 작업과 relation `Flow` 최종 수집, `attach()` 계약을 따른다. 첫 번째와
두 번째 dependency를 동시에 선언하지 않으며, `spring-boot-r2dbc`를 두
번째 경로의 adapter로 사용하지 않는다.

이 migration은 `bluetape4k-exposed-r2dbc`가 선언한 API/ABI의 변경이 아니라
기존 POM의 우연한 transitive edge 제거에 대한 조치다. release note와
README에는 기존 소비자의 영향과 지원하지 않는 Spring Boot 조합을 명시한다.

### 게시 좌표 consumer fixture

기존 DAO-only fixture는 upstream DAO의 단독 경계를 계속 검증한다. 여기에
`scripts/publication/fixtures/r2dbc-helper-dao-kotlin`을 별도로 추가한다.

- BOM 게시 좌표를 사용하고 `bluetape4k-exposed-r2dbc`와
  `bluetape4k-exposed-r2dbc-dao`를 함께 선언한다.
- Kotlin source에서 `LongR2dbcRepository`의 간단한 `IdTable` helper와
  `LongEntity`/`LongEntityClass` 기반 Exposed R2DBC DAO를 함께 사용한다.
- H2 `suspendTransaction()`에서 helper의 insert/read와 DAO의
  `newSuspend`/relation `Flow`/`attach()`를 실행해 두 경로가 같은 consumer
  process에서 컴파일·실행되는지 확인한다.
- compile/runtime coordinates를 출력하고 다음을 fail-closed로 검사한다.
  - 반드시 `org.jetbrains.exposed:exposed-dao-r2dbc:1.6.1`과
    `org.jetbrains.exposed:exposed-r2dbc:1.6.1`이 존재한다.
  - `org.jetbrains.exposed:exposed-dao`와
    `io.github.bluetape4k.exposed:bluetape4k-exposed-dao`가 없어야 한다.
  - `spring-boot-r2dbc`, `spring-boot-common`, JDBC adapter가 없어야 한다.
- 기존 `r2dbc-dao-kotlin` fixture는 DAO-only POM이 `r2dbc` helper를
  transitive로 끌어오지 않는지 계속 검사한다. 두 fixture의 목적을 합치지
  않아 standalone 경계와 combined 경계를 모두 보존한다.

`scripts/publication/validate_downstream_consumer.rb`는 fixture별 허용
좌표를 분리한다. DAO-only 검사에서 `bluetape4k-exposed-r2dbc`를 금지하는
규칙을 유지하고, combined 검사에서는 해당 helper만 허용하며 JDBC DAO 금지
규칙은 공통으로 적용한다.

### ABI·CI·catalog·문서

- `api/bluetape4k-exposed-r2dbc.api`는 변경 전후 byte-identical이어야 한다.
  `checkProductionAbi`가 이를 확인하고, `r2dbc-dao`의 빈 ABI allowlist는
  #962에서 production API가 생길 때만 전환한다.
- publication POM과 Gradle Module Metadata audit에 `r2dbc`의 JDBC DAO
  유입 금지 검사를 추가한다. POM에만 의존하지 않고 staged repository의
  resolved compile/runtime graph도 검사한다.
- 기존 `test-r2dbc-h2`는 module test를 계속 실행한다. 별도의 publication
  consumer 단계에서 combined fixture를 실행해 “테스트 classpath가 아닌
  게시 좌표” 경계를 확인한다. 실패한 첫 실행과 retry-green 실행을 하나의
  성공으로 합치지 않고 결과를 분리한다.
- 중앙 catalog의 `exposed = 1.6.1`과 기존 `exposed-dao-r2dbc` alias를
  재사용한다. 새 version ref나 catalog tag를 만들지 않는다.
- `exposed/r2dbc`와 `exposed/r2dbc-dao` README EN/KR, 중앙 매뉴얼 EN/KR에
  지원 조합 표와 migration 경고를 추가한다. Spring Boot DTO 경로와
  Exposed R2DBC Entity 경로를 같은 classpath에 넣지 않는다는 문구를
  동일하게 유지한다.

## 실패 모드와 복구

| 실패 모드 | 관찰 가능한 신호 | 대응 |
|---|---|---|
| `r2dbc` POM에 JDBC DAO가 남음 | generated POM 또는 module metadata에 `bluetape4k-exposed-dao`가 존재 | 변경을 실패시키고 dependency edge 제거 여부를 확인한다. fixture를 녹색으로 만들기 위해 금지 검사를 약화하지 않는다. |
| combined fixture가 JDBC DAO를 해석함 | compile/runtime coordinate에 `org.jetbrains.exposed:exposed-dao` 또는 Bluetape JDBC DAO가 존재 | `spring-boot` 경로가 유입됐는지와 POM/metadata를 분리해 조사한다. |
| 기존 소비자가 DAO 타입을 찾지 못함 | migration 전 source compile 실패 | release 전에 명시적 `bluetape4k-exposed-dao` dependency 추가를 문서화하고, 실제 downstream fixture를 추가한다. 광범위한 compatibility aggregator는 A가 불충분하다는 증거가 있을 때만 재검토한다. |
| `spring-boot-r2dbc`와 새 DAO를 함께 검증하려 함 | JDBC `EntityClass`와 R2DBC DAO 타입 충돌 또는 graph에 common이 포함됨 | 해당 조합을 지원하지 않는 negative graph 계약으로 분류하고 Spring Boot adapter 변경을 별도 issue로 분리한다. |
| upstream Exposed patch가 DAO API를 변경함 | `newSuspend`, `Flow`, `attach()` fixture compile/test 실패 | 지원 version `1.6.1`을 유지하고 catalog/version 변경을 별도 호환성 검토로 보낸다. |
| ABI dump가 변함 | `checkProductionAbi`의 `r2dbc` diff | source/API 변경이 없는 boundary fix에서는 실패로 처리한다. 의도된 API 변경이면 #956/#962의 별도 승인과 baseline 갱신이 필요하다. |

롤백은 `exposed/r2dbc`의 dependency edge와 fixture·validator·문서 변경을
같은 commit 단위로 되돌리는 방식으로 수행한다. database schema, runtime
resource, central catalog version을 변경하지 않으므로 데이터 롤백이나
catalog tag 폐기는 필요하지 않다. 롤백하면 combined helper+DAO 조합은 다시
미지원으로 돌아가며, 그 상태를 문서와 issue에 남긴다.

## 수용 기준과 후속 순서

### #954 설계 수용 기준

- [x] 선택안 A/B/C와 선택 이유, migration 영향, 호환성 및 rollback 경계를
  기록했다.
- [x] `r2dbc`의 source/API/ABI와 현재 POM의 JDBC DAO 유입 근거를 연결했다.
- [x] generic helper + upstream R2DBC DAO combined consumer와 DAO-only
  consumer의 검증 경계를 분리했다.
- [x] Spring Boot DTO/`EntityClass` 경로를 별도 지원 조합으로 명시했다.
- [x] CI, ABI, POM/Module Metadata, BOM/catalog, EN/KR 문서의 후속 변경을
  담당 issue에 연결했다.
- [x] #957 구현 전에 필요한 설계 read-back과 중단 조건을 정의했다.

### 후속 실행 순서

1. **#954 (현재):** 이 문서와 issue read-back으로 모듈 경계를 확정한다.
2. **#957 → #958 → #959:** caller-owned helper와 Exposed Entity API를
   `exposed/r2dbc-dao` 안에서 구현하고 lifecycle 회귀 계약을 추가한다.
3. **#960:** 이 문서의 combined published-coordinate fixture와 graph
   validator를 구현한다.
4. **#961:** README·KDoc·중앙 매뉴얼 EN/KR에 지원 조합과 migration을 반영한다.
5. **#962 → #963:** ABI/dependency governance와 7-Tier 최종 검증을 수행한다.

#954 read-back이 끝나기 전에는 #957 구현 branch, production API, PR, merge,
publish를 시작하지 않는다.

## 참고 자료와 추적성

- Local design: [#942 Exposed 1.6.1 R2DBC DAO 연동 설계](2026-11-24-issue-942-r2dbc-dao-design.md)
- Local review: `docs/superpowers/reviews/2026-11-26-issue-942-7-tier-review.md`
- JetBrains Exposed: [Adding dependencies](https://www.jetbrains.com/help/exposed/adding-dependencies.html#modules), [R2DBC DAO migration](https://www.jetbrains.com/help/exposed/migrating-from-jdbc-to-r2dbc-dao.html), [What's new in 1.6.0](https://www.jetbrains.com/help/exposed/whats-new-160.html#r2dbc-dao-support)
- Pinned upstream Exposed 1.6.1: [`exposed-dao-r2dbc` build](https://github.com/JetBrains/Exposed/blob/73ddea063d539e4f98f01c5130b0bbcfe694f925/exposed-dao-r2dbc/build.gradle.kts), [`ExperimentalR2dbcDaoApi`](https://github.com/JetBrains/Exposed/blob/73ddea063d539e4f98f01c5130b0bbcfe694f925/exposed-dao-r2dbc/src/main/kotlin/org/jetbrains/exposed/v1/dao/r2dbc/ExperimentalR2dbcDaoApi.kt)
- Local source anchors: `exposed/r2dbc/build.gradle.kts`, `exposed/r2dbc-dao/build.gradle.kts`, `spring-boot/common/build.gradle.kts`, `spring-boot/r2dbc/build.gradle.kts`, `build.gradle.kts:1447-1453`, `scripts/publication/validate_downstream_consumer.rb`, `scripts/publication/fixtures/r2dbc-dao-kotlin/`
- Central catalog precedent: [bluetape4k-dependencies#298](https://github.com/bluetape4k/bluetape4k-dependencies/pull/298)

## Superpowers writer gate

- **SPW-01 — PASS:** artifact kind(설계), 독자(maintainer·구현자·reviewer), 한국어 범위, 기준 ref, issue/PR 식별자, source/POM/ABI 근거와 미확정 범위를 기록했다.
- **SPW-02 — PASS:** 문제, 경계, 대안, 결정, migration, 실패 모드, rollback, acceptance, 후속 순서와 담당 issue를 포함했다.
- **SPW-03 — PASS:** 한국어 기술 문체와 자연스러움 checklist를 적용하고 API·식별자·명령·경로·URL·버전·불확실성을 보존했다. 용어 audit 결과는 `findings: []`다.
- **SPW-04 — PASS:** 현재 `origin/develop` source, ABI dump, generated POM, existing fixture, live #954/#962를 대조했다.
- **SPW-05 — PASS:** 최종 Markdown을 다시 읽고 제목·표·목록·코드 블록·링크를 확인했다. `git diff --check`, Korean terminology audit, commit·push와 #954 issue comment read-back을 완료했다.

## Korean naturalness checklist

- **KO-01 — PASS:** 사실, 버전, 경로, issue/PR 링크와 지원/미지원 불확실성을 보존했다.
- **KO-02 — PASS:** 효과를 추상적인 중요성 대신 POM edge, resolved graph, ABI와 fixture 증거로 설명했다.
- **KO-03 — PASS:** 번역투와 기계적인 전환어를 제거하고 결정·제약·실패 신호를 직접 서술했다.
- **KO-04 — PASS:** `repository helper`, `Entity`, `DAO`, `POM`, `ABI`, `transitive`와 같은 domain term을 문서 전체에서 동일하게 사용했다.
- **KO-05 — PASS:** 비유·홍보 표현 없이 기술적 실패와 대응을 직접 기술했다.
- **KO-06 — PASS:** 제목, 표, 링크, 코드 블록, 참고 자료와 상태 항목을 최종 read-back 대상에 포함했다.
- **KO-07 — PASS:** `audit-korean-terms.mjs --json` 결과 `findings: []`를 확인했다.
