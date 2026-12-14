# #1006 tenant별 Exposed R2DBC resource adapter Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 공유 `R2dbcConnectionFactoryRegistry<K>`를 Exposed 1.6.1의 `R2dbcDatabase`와 연결하는 framework-neutral `bluetape4k-exposed-tenant-r2dbc` 모듈을 추가하고, 기존 Ktor tenant R2DBC helper에 호환 가능한 registry overload를 제공한다.

**Architecture:** `exposed/tenant-r2dbc`가 tenant key별 `R2dbcDatabase`와 Exposed transaction-manager 등록을 소유한다. 입력 factory와 pool의 실제 종료 책임은 공유 registry의 `BORROWED`/`OWNED` entry에 남긴다. `createBorrowed`는 Exposed manager만 해제하고, `createOwned`는 manager 해제 뒤 공유 registry의 비동기 close signal을 기다린다. `ktor/tenant-r2dbc`는 Ktor context를 읽는 얇은 bridge로 남기며 기존 resolver overload를 유지한다.

**Tech Stack:** Kotlin/JVM, Gradle version catalog, JetBrains Exposed 1.6.1 R2DBC API, Reactor `Mono`, Kotlin coroutines/reactive bridge, H2 R2DBC, Bluetape4k assertions/JUnit5, Kotlin ABI validator, Kover, Detekt, GitHub Actions.

---

## 실행 전 고정 사항

- 기준 ref는 `origin/develop`의 `a33e35600421d4ce5df8ee8bf93c1b1def84dc1c`다.
- 구현은 `.worktrees/feat/issue-1006-tenant-r2dbc-adapter`에서만 수행하고 canonical worktree의 변경은 건드리지 않는다.
- central catalog는 변경하지 않는다. `bt4k.bluetape4k.r2dbc`는 공유 `io.github.bluetape4k:bluetape4k-r2dbc` alias이고, `bt4k.r2dbc.pool`은 다른 `io.r2dbc:r2dbc-pool` artifact다.
- core 모듈은 Spring, Ktor, Micrometer, HikariCP, tenant context를 의존하지 않는다.
- `exposed-workshop#285`와 `exposed-r2dbc-workshop#249`는 provider artifact에 의존하는 별도 consumer 작업으로 유지한다. 이 계획은 두 저장소의 파일을 수정하지 않는다.
- public API와 reader-facing KDoc/README/CHANGELOG는 한국어로 작성하고, package/class/method/command/URL은 원형을 보존한다.
- 모든 테스트는 raw JUnit assertion 대신 저장소의 Bluetape4k assertions DSL을 사용한다.
- 단일 개발자 lane이므로 별도 human reviewer subgate는 `N/A (single-developer lane)`로 기록하되, exact-head CI, review/thread read-back, ABI, dependency boundary, 독립적인 6-perspective self-review와 merge approval gate는 생략하지 않는다.

## 작업 순서

### Task 1: module scaffold와 publication 경계를 먼저 고정한다

**Files:**

- Create: `exposed/tenant-r2dbc/build.gradle.kts`
- Create: `exposed/tenant-r2dbc/README.md`
- Create: `exposed/tenant-r2dbc/README.ko.md`
- Create: `exposed/tenant-r2dbc/src/test/resources/junit-platform.properties`
- Create: `exposed/tenant-r2dbc/src/test/resources/logback-test.xml`
- Modify: `AGENTS.md` (module layout table에 `exposed/tenant-r2dbc/` 추가)
- Modify: `build.gradle.kts` (publishable JVM ABI inventory의 fail-closed module count)
- Modify: `README.md`
- Modify: `README.ko.md`
- Modify: `CHANGELOG.md`

**Steps:**

- [ ] 기존 `exposed/r2dbc/build.gradle.kts`와 `exposed/tenant-jdbc/build.gradle.kts`를 나란히 읽고 alias, configuration, publication convention을 고정한다.
- [ ] `api(platform(bt4k.kotlinx.coroutines.bom))`, `api(platform(bt4k.exposed.bom))`, `api(bt4k.exposed.r2dbc)`, `api(bt4k.bluetape4k.r2dbc)`, `api(bt4k.bluetape4k.coroutines)`, `api(libs.kotlinx.coroutines.core)`, `api(libs.kotlinx.coroutines.reactive)`를 선언한다. 테스트에는 `bt4k.bluetape4k.assertions`, `bt4k.bluetape4k.junit5`, `bt4k.r2dbc.h2`, `libs.kotlinx.coroutines.test`를 선언하고 H2 driver는 test runtime으로 둔다.
- [ ] `settings.gradle.kts`의 `includeModules("exposed", ...)`가 새 directory를 자동 포함하는지 `./gradlew projects --no-configuration-cache --console=plain`으로 확인하고 수동 include를 추가하지 않는다.
- [ ] 새 publishable JVM module이 root의 fail-closed `productionAbiProjects` inventory에 포함되도록 고정 count를 46에서 47로 갱신한다. 이 count를 넓은 범위의 wildcard로 바꾸거나 ABI 검사를 우회하지 않는다.
- [ ] README 두 언어에 artifact coordinate, `createBorrowed`/`createOwned`, 명시적 `databaseFor` transaction, shutdown 순서, default tenant 금지, core가 context/authorization을 제공하지 않는다는 사용 경계를 기록한다.
- [ ] root README 두 언어의 exposed module 표와 dependency example에 새 모듈을 추가한다. 버전은 BOM에 맡기고 example에 개별 버전을 넣지 않는다.
- [ ] `CHANGELOG.md`의 현재 unreleased 영역에 한국어 `추가` 항목으로 새 provider와 Ktor registry overload 계획을 기록한다.
- [ ] `AGENTS.md` layout에 새 directory와 Gradle module 이름을 추가해 이후 작업자가 실제 layout을 오인하지 않게 한다.

**Verification:**

```bash
./gradlew projects --no-configuration-cache --console=plain
git diff --check
```

Expected: `:bluetape4k-exposed-tenant-r2dbc`가 한 번만 열거되고, diff check가 성공한다. module이 중복 등록되면 `settings.gradle.kts` 변경을 되돌리고 자동 discovery만 사용한다.

**Commit:** `tenant R2DBC adapter의 모듈 경계를 먼저 고정한다` (Lore trailers 포함).

**Rollback:** 이 task의 파일만 제거하고 `git diff --check`와 `./gradlew projects`를 다시 실행한다. 기존 module 목록과 root README 항목은 복구 전후 동일해야 한다.

### Task 2: exact lookup과 Exposed database assembly API를 RED부터 구현한다

**Files:**

- Create: `exposed/tenant-r2dbc/src/main/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResource.kt`
- Create: `exposed/tenant-r2dbc/src/main/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResourceExceptions.kt`
- Create: `exposed/tenant-r2dbc/src/main/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResourceRegistry.kt`
- Create: `exposed/tenant-r2dbc/src/main/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcTransactions.kt`
- Create: `exposed/tenant-r2dbc/src/test/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcTestFixtures.kt`
- Create: `exposed/tenant-r2dbc/src/test/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResourceRegistryTest.kt`

**RED steps:**

- [ ] 먼저 공개 API를 호출하는 테스트를 작성한다. 테스트는 두 tenant의 H2 R2DBC `ConnectionFactory`를 공유 registry에 넣고 `configuredTenants`, `resourceFor`, `databaseFor`가 immutable exact mapping을 유지하는지 검증한다.
- [ ] 등록되지 않은 key, 열린 registry에서의 stable hash collision key, close 시작 후 lookup이 각각 고정 문구의 `UnknownTenantR2dbcResourceException` 또는 `IllegalStateException`으로 실패하는 테스트를 추가한다. 예외 메시지에는 key나 URL을 넣지 않는다.
- [ ] `withTenantTransaction`이 `suspendTransaction(db = databaseFor(tenant))`로 위임되어 tenant A/B의 테이블 또는 marker가 섞이지 않는 테스트를 작성한다. 인자 없는 Exposed global transaction은 테스트 코드에 사용하지 않는다.
- [ ] `./gradlew :bluetape4k-exposed-tenant-r2dbc:test --no-configuration-cache --no-parallel --max-workers=1 --console=plain`을 실행해 API 미구현으로 RED를 확인한다.

**GREEN implementation steps:**

- [ ] `TenantR2dbcResource`는 `ConnectionFactory`와 `R2dbcDatabase`만 노출하고, pool configuration이나 context 타입을 노출하지 않는다.
- [ ] `TenantR2dbcResourceRegistry<K : Any>`는 shared registry의 `keys`를 insertion-order immutable set으로 복사한다. `resourceFor`는 열린 상태에서 `resources[tenant]`만 exact lookup하고 unknown exception을 고정 문구로 생성한다.
- [ ] key 순서대로 `R2dbcDatabase.connect(connectionFactory, databaseConfigFactory(key))`를 호출하고, 연결 성공 직후 provisional resource를 기록한다. `R2dbcDatabaseConfig` 반환과 connect 실패 모두 이미 등록한 manager를 역순으로 정리한다.
- [ ] `databaseFor`는 `resourceFor(tenant).database`와 동일 object를 반환하고, `withTenantTransaction`은 해당 object를 명시해 Exposed `suspendTransaction`에 위임한다.
- [ ] Exposed transaction manager를 항상 adapter가 소유하도록 `org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager.closeAndUnregister(database)`를 cleanup primitive로 사용한다.
- [ ] public API signature를 아래 형태로 유지한다.

```kotlin
public suspend fun <K : Any> createBorrowed(
    connectionFactories: R2dbcConnectionFactoryRegistry<K>,
    databaseConfigFactory: (K) -> R2dbcDatabaseConfig,
): TenantR2dbcResourceRegistry<K>

public suspend fun <K : Any> createOwned(
    connectionFactories: R2dbcConnectionFactoryRegistry<K>,
    databaseConfigFactory: (K) -> R2dbcDatabaseConfig,
): TenantR2dbcResourceRegistry<K>

public suspend fun <K : Any, T> TenantR2dbcResourceRegistry<K>.withTenantTransaction(
    tenant: K,
    block: suspend R2dbcTransaction.() -> T,
): T
```

- [ ] `createBorrowed`는 assembly/close에서 shared registry를 close하지 않고, `createOwned`만 Exposed manager 역순 해제 뒤 `connectionFactories.close()`를 `awaitSingleOrNull`로 기다린다. 두 경로 모두 shared entry의 `BORROWED`/`OWNED` ownership을 덮어쓰지 않는다.
- [ ] assembly failure에서는 `NonCancellable` 경계에서 provisional manager를 정리하고, owned 경로의 shared close를 기다린 뒤 원래 failure를 primary로 재전파한다. borrowed 경로의 caller resource는 건드리지 않는다.
- [ ] 생성 함수가 event-loop에서 `.block()` 또는 `runBlocking`을 호출하지 않도록 `kotlinx.coroutines.reactive.awaitSingleOrNull`만 사용한다.

**Verification:**

```bash
./gradlew :bluetape4k-exposed-tenant-r2dbc:test \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

Expected: Task 2 RED 테스트가 GREEN으로 전환되고, H2 R2DBC에서 tenant A/B 결과가 분리된다. 실패하면 production code보다 먼저 fixture와 Exposed 1.6.1 overload를 재확인한다.

**Commit:** `tenant별 Exposed R2DBC assembly와 exact transaction 경계를 구현한다` (Lore trailers 포함).

**Rollback:** 이 task의 production/test 파일을 이전 commit으로 되돌리고 Task 1의 scaffold만 남긴다. shared registry를 복제하는 구현은 허용하지 않는다.

### Task 3: lifecycle, close race, failure aggregation을 고정한다

**Files:**

- Modify: `exposed/tenant-r2dbc/src/main/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResourceRegistry.kt`
- Create: `exposed/tenant-r2dbc/src/test/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResourceRegistryLifecycleTest.kt`
- Create: `exposed/tenant-r2dbc/src/test/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResourceRegistryFailureTest.kt`
- Create: `exposed/tenant-r2dbc/src/test/kotlin/io/bluetape4k/exposed/tenant/r2dbc/TenantR2dbcResourceRegistryConcurrencyTest.kt`

**RED steps:**

- [ ] borrowed registry close 후 shared `R2dbcConnectionFactoryRegistry` lookup가 계속 성공하고 close action count가 0인지 검증한다.
- [ ] owned registry close가 먼저 Exposed manager를 unregister하고 그 다음 shared registry close를 호출하는 순서를 barrier/event list로 고정한다. owned entry만 실제 close action을 한 번 호출해야 한다.
- [ ] 여러 coroutine이 동시에 `close()` signal을 subscribe하고 `resourceFor`를 조회하는 테스트를 작성한다. 모든 close subscriber가 동일 성공/실패 결과를 보고, close action과 unregister가 한 번만 실행되어야 한다.
- [ ] manager unregister failure와 shared close failure가 함께 발생할 때 첫 non-fatal failure identity가 primary이고 뒤 failure가 발생 순서대로 `suppressed`에 있는지 검증한다. `Error` cleanup은 가능한 항목을 계속 시도한 뒤 fatal contract를 확인한다.
- [ ] close 중 cancellation을 주입해 `closeSuspending`이 cleanup을 중단하지 않고 원래 `CancellationException`을 다시 전달하는 테스트를 추가한다.

**GREEN implementation steps:**

- [ ] `AtomicReference<Mono<Void>?>` 또는 동등한 선형화 지점으로 cached close signal을 단 한 번 생성하고, close 시작 즉시 lookup을 거부한다.
- [ ] cleanup sequence를 `resources.values.reversed()`의 Exposed unregister → owned shared registry close 순으로 구성한다. 각 단계는 독립적으로 실행하고 failure를 수집한다.
- [ ] Reactor signal은 `cache()`하여 성공, ordinary failure, fatal failure를 재시도 없이 재생한다. caller별 `block()`이나 synchronous wait를 추가하지 않는다.
- [ ] `closeSuspending()`은 `NonCancellable`에서 signal을 기다리되 caller cancellation을 저장했다가 cleanup 뒤 원래 취소를 전파한다.
- [ ] log는 KLogging lazy message로 lifecycle transition과 terminal failure class만 기록한다. tenant key, URL, credential, factory `toString()`은 기록하지 않는다.

**Verification:**

```bash
./gradlew :bluetape4k-exposed-tenant-r2dbc:test \
  --tests '*LifecycleTest' --tests '*FailureTest' --tests '*ConcurrencyTest' \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

Expected: close count=1, unregister-before-factory-close, borrowed/owned 분리, suppressed identity, cancellation cleanup이 모두 통과한다. race가 불안정하면 barrier를 deterministic latch로 바꾸고 반복 횟수를 무작정 늘리지 않는다.

**Commit:** `tenant R2DBC lifecycle과 동시 종료 계약을 고정한다` (Lore trailers 포함).

**Rollback:** lifecycle 구현만 되돌리고 Task 2의 assembly contract와 RED tests를 유지한다. close를 blocking callback으로 되돌리는 변경은 롤백 기준을 위반한다.

### Task 4: 기존 Ktor bridge에 additive registry overload를 연결한다

**Files:**

- Modify: `ktor/tenant-r2dbc/build.gradle.kts`
- Modify: `ktor/tenant-r2dbc/src/main/kotlin/io/bluetape4k/exposed/ktor/tenant/r2dbc/ExposedTenantR2dbcTransactions.kt`
- Modify: `ktor/tenant-r2dbc/src/test/kotlin/io/bluetape4k/exposed/ktor/tenant/r2dbc/ExposedTenantR2dbcTransactionsTest.kt`
- Modify: `ktor/tenant-r2dbc/README.md`
- Modify: `ktor/tenant-r2dbc/README.ko.md`
- Modify: `scripts/verification/ktor-dependency-allowlist.json`
- Modify: `scripts/verification/ktor_dependency_allowlist_test.rb` (allowlist contract가 새 core artifact를 명시해야 할 때만)

**RED steps:**

- [ ] 기존 7개 resolver 테스트를 먼저 실행해 baseline을 보존한다.
- [ ] `TenantR2dbcResourceRegistry<TenantId>` fixture로 context tenant A/B가 정확한 `databaseFor`를 선택하는 새 Ktor test를 추가한다.
- [ ] missing context가 registry lookup보다 먼저 `MissingTenantContextException`으로 실패하는지, unknown tenant가 고정 unknown 예외로 실패하는지, cancellation이 기존 transaction helper의 취소/rollback contract를 유지하는지 테스트한다.
- [ ] 새 dependency를 추가하기 전 테스트를 실행해 compile RED를 관찰한다.

**GREEN implementation steps:**

- [ ] `ktor/tenant-r2dbc/build.gradle.kts`에 `api(project(":bluetape4k-exposed-tenant-r2dbc"))`를 추가한다.
- [ ] 기존 `exposedTenantR2dbcTransaction(databaseResolver, meterRegistry, block)` signature와 resolver 호출 순서를 그대로 보존한다.
- [ ] 아래 additive overload는 `KtorTenantContext.requireCurrent(this)`를 먼저 호출한 뒤 `registry.databaseFor(tenantId)`와 기존 `exposedR2dbcTransaction`을 사용한다.

```kotlin
public suspend fun <T> ApplicationCall.exposedTenantR2dbcTransaction(
    registry: TenantR2dbcResourceRegistry<TenantId>,
    meterRegistry: MeterRegistry? = null,
    block: suspend R2dbcTransaction.() -> T,
): T {
    val tenantId = KtorTenantContext.requireCurrent(this)
    return exposedR2dbcTransaction(registry.databaseFor(tenantId), meterRegistry, block)
}
```

- [ ] README 두 언어에 resolver overload와 registry overload의 차이, registry ownership, context/auth 책임, shutdown 호출 위치를 함께 기록한다.
- [ ] Ktor dependency allowlist의 `tenant-r2dbc` module에 새 published coordinate를 추가하고 source/resolved/POM/Gradle metadata 검사가 같은 정책을 보도록 한다.

**Verification:**

```bash
./gradlew :bluetape4k-exposed-ktor-tenant-r2dbc:test \
  :bluetape4k-exposed-tenant-r2dbc:test \
  checkKtorDependencyBoundary \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

Expected: 기존 resolver contract와 새 registry overload가 모두 통과하고, `checkKtorDependencyBoundary`가 새 core artifact를 허용하되 Spring/Hikari/Micrometer leakage를 보고하지 않는다.

**Commit:** `Ktor tenant R2DBC가 공통 registry adapter를 사용하도록 연결한다` (Lore trailers 포함).

**Rollback:** Ktor overload와 dependency/README/allowlist 변경을 함께 되돌린다. 기존 resolver API가 삭제·deprecated 처리되면 rollback 대상이다.

### Task 5: public API 문서와 ABI baseline을 생성한다

**Files:**

- Create: `api/bluetape4k-exposed-tenant-r2dbc.api`
- Modify: `exposed/tenant-r2dbc/README.md`
- Modify: `exposed/tenant-r2dbc/README.ko.md`
- Modify: `ktor/tenant-r2dbc/README.md`
- Modify: `ktor/tenant-r2dbc/README.ko.md`
- Modify: public KDoc files under `exposed/tenant-r2dbc/src/main/kotlin/`

**Steps:**

- [ ] public KDoc에 exact lookup, immutable key contract, borrowed/owned 차이, Exposed manager unregister, close order, cancellation, no-default rule, secret redaction을 기록한다.
- [ ] README example은 `R2dbcConnectionFactoryRegistry`를 먼저 만들고 `createBorrowed`/`createOwned` 중 하나를 선택한 뒤 `withTenantTransaction`을 호출하는 완결된 startup/shutdown 예제로 작성한다.
- [ ] 예제에는 `.block()`, `runBlocking`, 인자 없는 global `suspendTransaction`, tenant key/credential 로그 출력이 없어야 한다.
- [ ] API dump를 손으로 작성하지 않고 `./gradlew :bluetape4k-exposed-tenant-r2dbc:updateKotlinAbi`로 생성한다.
- [ ] 생성 직후 `./gradlew :bluetape4k-exposed-tenant-r2dbc:checkKotlinAbi`를 실행하고, Ktor 기존 API dump가 additive overload만 반영하는지 확인한다.
- [ ] `node /Users/debop/.codex/skills/bluetape-writer/scripts/audit-korean-terms.mjs`를 새 README/KDoc/CHANGELOG에 실행하고, `git diff --check`를 실행한다.

**Verification:**

```bash
./gradlew :bluetape4k-exposed-tenant-r2dbc:updateKotlinAbi \
  :bluetape4k-exposed-tenant-r2dbc:checkKotlinAbi \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
node /Users/debop/.codex/skills/bluetape-writer/scripts/audit-korean-terms.mjs \
  exposed/tenant-r2dbc/README.md exposed/tenant-r2dbc/README.ko.md \
  ktor/tenant-r2dbc/README.md ktor/tenant-r2dbc/README.ko.md CHANGELOG.md
git diff --check
```

Expected: API dump가 compiler output과 일치하고 writer audit finding이 0이며 diff check가 성공한다.

**Commit:** `tenant R2DBC public API와 문서 계약을 ABI에 고정한다` (Lore trailers 포함).

**Rollback:** API dump는 compiler task로 다시 생성하고 수동 삭제하지 않는다. 문서 audit 실패 시 문서 표현만 수정하고 API signature를 임의로 바꾸지 않는다.

### Task 6: CI, Kover, nightly, dependency graph 계약을 등록한다

**Files:**

- Modify: `.github/workflows/ci.yml`
- Modify: `.github/workflows/nightly-tests.yml`
- Modify: `scripts/ci/validate_ci_matrix_contract.py`
- Modify: `scripts/verification/ktor-dependency-allowlist.json` (Task 4와 함께 반영한 경우 중복 변경 없이 검증)

**Steps:**

- [ ] path filters에 `exposed/tenant-r2dbc/**`를 추가한다. `gradle/**`, root `build.gradle.kts`, `settings.gradle.kts`, workflow 변경은 기존 global contract를 유지한다.
- [ ] `test-r2dbc-h2` 또는 저장소가 정한 R2DBC shard의 Gradle command에 `:bluetape4k-exposed-tenant-r2dbc:test`를 추가한다.
- [ ] 같은 shard의 Kover command, non-empty report check, artifact upload에 `exposed/tenant-r2dbc/build/reports/kover/report.xml`과 test results를 추가한다.
- [ ] nightly workflow에도 같은 module test/Kover/report contract를 추가하되 PostgreSQL Testcontainers를 provider 필수 startup으로 만들지 않는다.
- [ ] `scripts/ci/validate_ci_matrix_contract.py`에 새 tenant R2DBC required tokens와 path-to-shard expectation을 추가한다. 기존 tenant JDBC contract와 혼동되지 않도록 별도 상수/validator로 둔다.
- [ ] root `build.gradle.kts`의 manual inventory와 Ktor selective boundary가 자동 discovery/allowlist 변경만으로 새 artifact를 정확히 처리하는지 확인한다. 추가 root 변경이 필요하지 않으면 파일을 수정하지 않는다. central manual tree는 이 repository에 복제하지 않는다.

**Verification:**

```bash
python3 scripts/ci/validate_ci_matrix_contract.py
./gradlew exportManualModuleInventory \
  :bluetape4k-exposed-tenant-r2dbc:generatePomFileForBluetapeExposedPublication \
  :bluetape4k-exposed-tenant-r2dbc:generateMetadataFileForBluetapeExposedPublication \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

Expected: matrix validator가 성공하고, inventory/POM/metadata에 module이 한 번만 나타난다. fixture filter가 새 module을 잘못된 JDBC consumer output으로 확장하면 R2DBC shard로 수정한다.

**Commit:** `tenant R2DBC module을 CI와 publication 검증에 등록한다` (Lore trailers 포함).

**Rollback:** workflow와 validator 변경을 한 commit 단위로 되돌리되, production module/API 문서는 남겨 둘 수 있다. CI가 새 module을 실행하지 않는 상태를 merge-ready로 보고하지 않는다.

### Task 7: 통합 검증과 release-readiness evidence를 수집한다

**Files:**

- Modify only when verification exposes a defect: affected production/test/docs/CI file from Tasks 1–6
- Create: `docs/superpowers/reviews/2026-12-14-issue-1006-tenant-r2dbc-adapter-plan-review.md`

**Steps:**

- [ ] 먼저 좁은 테스트를 순서대로 실행한다.

```bash
./gradlew :bluetape4k-exposed-tenant-r2dbc:test \
  :bluetape4k-exposed-ktor-tenant-r2dbc:test \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

- [ ] 그 다음 dependency boundary, ABI, Detekt, relevant compile/test를 실행한다.

```bash
./gradlew checkKtorDependencyBoundary \
  :bluetape4k-exposed-tenant-r2dbc:checkKotlinAbi \
  :bluetape4k-exposed-tenant-r2dbc:detekt \
  :bluetape4k-exposed-ktor-tenant-r2dbc:detekt \
  --no-configuration-cache --no-parallel --max-workers=1 --console=plain
```

- [ ] `git diff --check`, API dump diff, generated POM/metadata, CI matrix validator, Korean writer audit를 다시 실행한다.
- [ ] 6-perspective inline plan review를 수행한다: performance(lookup/close hot path), stability(async cancellation/Exposed manager), security(secret/log redaction), operator(ownership/observability), developer(API/ABI/dependency boundary), user(caller startup/shutdown/default fallback). 단일 개발자 lane이므로 별도 reviewer agent를 만들지 않고 evidence와 residual risk를 문서에 남긴다.
- [ ] plan review 문서에는 각 acceptance criterion → task/file/test/command traceability 표, P0/P1/P2/P3 disposition, remaining risks, rollback trigger, `N/A (single-developer lane)` human-review note를 기록한다.
- [ ] issue #1006, Epic #1003, workshop #285/#249의 live 링크와 현재 상태를 read-back해 plan review에 기록한다. live GitHub가 바뀌었으면 문서의 stale fact만 갱신한다.
- [ ] 모든 task commit이 Lore protocol trailer를 갖는지 `git log -n`으로 확인하고, clean worktree 여부와 workflow receipt를 확인한다.

**Verification:**

```bash
git diff --check
git status --short
git log --oneline --decorate -n 8
```

Expected: targeted tests, ABI, dependency boundary, Detekt, matrix validator, docs audit가 모두 성공하고, 계획 review가 P0/P1=0을 판정한다. PostgreSQL consumer proof와 workshop code는 별도 issue의 unchecked item으로 명시한다.

**Commit:** `tenant R2DBC adapter 구현 계획과 검증 증거를 고정한다` (Lore trailers 포함).

**Rollback:** review에서 P0/P1이 발견되면 구현으로 넘어가지 않고 해당 task/spec를 수정한 뒤 영향을 받은 review lens만 재실행한다. CI/ABI 증거가 없으면 계획 승인 상태를 `PENDING`으로 유지한다.

## 수용 기준 추적표

| 설계 수용 기준 | 구현 task | 핵심 파일 | 증명 방법 |
|---|---:|---|---|
| 새 artifact가 settings/publication/BOM/API에 한 번 등록됨 | 1, 5, 6 | `exposed/tenant-r2dbc/build.gradle.kts`, `api/...`, workflow | `projects`, ABI, POM/metadata, inventory |
| borrowed/owned lifecycle이 shared registry ownership을 덮어쓰지 않음 | 2, 3 | `TenantR2dbcResourceRegistry.kt` | borrowed/owned close count와 순서 test |
| exact lookup, unknown/closed fail-closed, stable key collision | 2, 3 | registry tests/exceptions | 고정 message와 no-fallback test |
| Exposed manager unregister와 failure aggregation | 2, 3 | registry lifecycle implementation | reverse order, suppressed identity, fatal test |
| `withTenantTransaction`가 명시적 tenant DB 사용 | 2 | `TenantR2dbcTransactions.kt` | H2 A/B isolation test |
| 기존 Ktor resolver 호환 + registry overload | 4 | Ktor transaction helper/tests | existing 7 tests + new context/cancel tests |
| core에 framework dependency가 없음 | 1, 4, 6 | Gradle/allowlist | dependency boundary, generated POM/metadata |
| KDoc/EN+KO README와 shutdown 문서 | 1, 5 | module/Ktor/root docs | writer audit, diff check |
| CI/nightly/Kover가 새 module을 실행 | 6 | workflows/validator | matrix validator, non-empty Kover report |
| workshop consumer proof는 별도 issue 유지 | 1, 7 | plan/issue links only | live issue read-back; no workshop file mutation |

## 위험과 중단 기준

- **R2DBC close가 event-loop를 막는 경우:** `.block()`/`runBlocking`이 발견되면 즉시 구현을 중단하고 reactive await 경계를 수정한다.
- **Exposed manager가 close 후 남는 경우:** `TransactionManager.closeAndUnregister` 증거가 없으면 merge-ready를 선언하지 않고 manager lifecycle test를 보강한다.
- **borrowed resource가 닫히는 경우:** shared registry close count가 0이 아니면 ownership 경계를 수정하고 관련 lifecycle task를 재검토한다.
- **Ktor dependency boundary leakage:** core 또는 selective Ktor POM에 Spring/Hikari/Micrometer가 나타나면 dependency 선언을 되돌리고 allowlist를 넓혀 덮지 않는다.
- **ABI drift:** generated API dump가 의도하지 않은 public symbol을 포함하면 API surface를 줄이거나 설계를 갱신한다. dump를 손으로 맞추지 않는다.
- **flaky concurrency test:** sleep/retry를 늘리는 대신 latch/barrier와 cached signal을 deterministic하게 만든다.
- **CI path omission:** 새 module path가 아무 shard도 선택하지 못하면 workflow와 validator를 먼저 고치며, green local test만으로 완료를 주장하지 않는다.

## 구현 시작 전 승인 게이트

이 계획은 설계 문서 `docs/superpowers/specs/2026-12-14-issue-1006-tenant-r2dbc-adapter-design.md`와 설계 리뷰 `docs/superpowers/reviews/2026-12-14-issue-1006-tenant-r2dbc-adapter-spec-review.md`를 기반으로 한다. 다음 순서는 계획 review 문서에서 P0/P1=0, writer gate PASS, `git diff --check` PASS를 확인한 뒤 사용자가 계획을 승인하는 것이다. 그 승인 전에는 Task 1–7의 production/test/CI 구현을 시작하지 않는다.

## 계획 writer gate 기록

- SPW-01: PASS — 목표 독자, #1006/#1003 및 consumer issue 경계, source ledger와 검증 명령을 고정했다.
- SPW-02: PASS — module, API, TDD, lifecycle, Ktor bridge, docs, CI, ABI, review, rollback 순서를 모두 포함했다.
- SPW-03: PASS — 한국어 technical register와 고정 identifier/command/URL을 일관되게 사용했다.
- SPW-04: PASS — `tenant-jdbc`, shared R2DBC registry, Exposed 1.6.1 API, Ktor boundary, CI validator의 실제 경로에 각 task를 연결했다.
- SPW-05: PASS — 계획을 저장한 뒤 미완성 표식 검색, Markdown 구조, code fence, diff check를 실행했고 결과를 plan review 문서에 기록한다.
