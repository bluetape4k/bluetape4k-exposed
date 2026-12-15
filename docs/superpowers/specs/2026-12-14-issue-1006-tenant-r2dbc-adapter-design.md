# #1006 tenant별 Exposed R2DBC resource adapter 설계

## 상태와 승인 범위

- 상태: 설계 문서 작성·6관점 리뷰 완료, 구현 계획 리뷰와 사용자 계획 승인 대기
- 이슈: <https://github.com/bluetape4k/bluetape4k-exposed/issues/1006>
- 상위 Epic: <https://github.com/bluetape4k/bluetape4k-exposed/issues/1003>
- 기준 ref: `a33e35600421d4ce5df8ee8bf93c1b1def84dc1c` (`origin/develop`)
- 작업 branch: `feat/issue-1006-tenant-r2dbc-adapter`
- 작업 worktree: `.worktrees/feat/issue-1006-tenant-r2dbc-adapter`
- PR 대상: `bluetape4k/bluetape4k-exposed`의 `develop`. PR 생성과 merge는 구현·CI·merge-ready 게이트 이후 별도 승인이다.
- 이번 작업은 production provider 모듈과 기존 Ktor bridge를 다룬다. `exposed-workshop#285`와
  `exposed-r2dbc-workshop#249`는 provider artifact에 의존하는 별도 consumer 작업으로 유지하며,
  이 branch에서는 두 저장소를 변경하지 않는다.
- 사용자 승인: 2026-12-14, 격리 worktree에서 설계 문서와 구현 계획을 작성하라는 승인.

## 문제와 현재 근거

현재 `ktor/tenant-r2dbc`의 공개 함수는 caller가 제공한
`(TenantId) -> R2dbcDatabase` resolver를 호출한다.

```text
ktor/tenant-r2dbc/src/main/kotlin/
  io/bluetape4k/exposed/ktor/tenant/r2dbc/ExposedTenantR2dbcTransactions.kt
```

이 함수는 `KtorTenantContext.requireCurrent(call)`로 tenant를 확인한 뒤 resolver에서
database를 찾고 `exposedR2dbcTransaction`에 위임한다. resolver와 database lifecycle은
호출자 소유이며, Ktor context가 없거나 resolver가 실패하면 transaction을 시작하지 않는다.
이 계약은 Ktor에서는 충분하지만 비-Ktor consumer가 같은 tenant resource 조립·종료 정책을
재사용할 수 없다.

공유 `bluetape4k-projects/data/r2dbc`에는 다음 framework-neutral registry가 이미 있다.

```text
io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryEntry
io.bluetape4k.r2dbc.pool.ConnectionFactoryOwnership
```

registry는 key별 `ConnectionFactory` 불변 매핑, exact lookup, alias identity 검증,
borrowed/owned entry, cached `Mono<Void>` close와 suppressed failure 집계를 담당한다.
tenant context, authorization, Exposed `R2dbcDatabase` 등록은 담당하지 않는다.

JetBrains Exposed 1.6.1 소스의 `R2dbcDatabase`는
`R2dbcDatabase.connect(connectionFactory, databaseConfig, manager)` overload를 제공하고,
연결 factory를 즉시 열지 않고 Exposed transaction manager를 등록한다.
등록된 database는 `org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager.closeAndUnregister`
로 명시적으로 해제해야 한다. 따라서 adapter가 factory registry를 복제하거나 global
primary database를 선택하게 두면 tenant routing과 lifecycle이 분리된다.

현재 저장소의 JDBC 선례도 확인했다.

```text
exposed/tenant-jdbc/src/main/kotlin/io/bluetape4k/exposed/tenant/jdbc/
  TenantJdbcResource.kt
  TenantJdbcResourceRegistry.kt
  TenantJdbcResourceExceptions.kt
```

`TenantJdbcResourceRegistry`는 immutable exact lookup, unknown tenant 고정 예외,
Exposed manager unregister, 역순 cleanup, 동시 close와 failure aggregation을 공개한다.
R2DBC 설계는 이 경계를 참고하되, 비동기 `ConnectionFactory` 종료를 JDBC처럼 blocking
callback으로 복제하지 않는다.

### 연구·검증 근거

| 근거 | 확인한 계약 | 설계에 미치는 영향 |
|---|---|---|
| `ktor/tenant-r2dbc/.../ExposedTenantR2dbcTransactions.kt` | Ktor context 확인 후 resolver exact lookup, 명시적 `exposedR2dbcTransaction` 위임 | 기존 resolver overload는 호환성을 위해 보존하고 registry overload를 추가한다 |
| `exposed/tenant-jdbc/.../TenantJdbcResourceRegistry.kt` | resource 불변 매핑, 고정 unknown 오류, Exposed unregister, close 상태 기계 | public resource view와 lifecycle 검증을 동일한 수준으로 맞춘다 |
| `bluetape4k-projects/data/r2dbc/.../R2dbcConnectionFactoryRegistry.kt` | borrowed/owned factory, alias identity, cached close signal, failure aggregation | shared registry를 조립 부품으로 재사용하고 구현을 복제하지 않는다 |
| `/Users/debop/work/jdbc/Exposed/exposed-r2dbc/.../R2dbcDatabase.kt` | 외부 `ConnectionFactory` 연결 overload와 `TransactionManager.registerManager` | tenant별 database를 adapter가 생성하고 close 때 unregister한다 |
| `/Users/debop/work/jdbc/Exposed/exposed-r2dbc/.../TransactionManager.kt` | `closeAndUnregister(database)` | Exposed global manager에 남는 database를 종료 경로에서 제거한다 |
| `gradle/libs.versions.toml` (중앙 catalog) | `bt4k.bluetape4k.r2dbc`, `bt4k.exposed.r2dbc` alias 존재 | catalog/버전 추가 없이 공개 registry와 Exposed R2DBC를 선언한다 |
| GNO `bluetape4k-docs`의 #39 tenant R2DBC 설계 | 명시적 database 사용, default database drift 방지, pool lifecycle 분리 | implicit default routing을 금지하고 pool 소유자를 문서화한다 |
| 기준 ref baseline | `:bluetape4k-exposed-tenant-jdbc:test` 28개, `:bluetape4k-exposed-ktor-tenant-r2dbc:test` 7개 성공 | 기존 계약은 깨지지 않은 상태에서 새 RED/GREEN을 시작한다 |

## 목표와 비목표

### 목표

- framework-neutral `bluetape4k-exposed-tenant-r2dbc` artifact를 추가한다.
- 공유 `R2dbcConnectionFactoryRegistry<K>`에서 tenant key별 `R2dbcDatabase`를 만들고,
  `resourceFor`·`databaseFor` exact lookup을 제공한다.
- caller가 `ConnectionFactory` registry lifecycle을 빌리거나 adapter에 맡기는지를 API 이름으로
  명시한다. adapter는 Exposed database manager 등록을 항상 소유한다.
- unknown tenant, duplicate key, adapter close race, Exposed unregister 실패와 shared factory
  close failure의 순서·identity·suppressed 관계를 테스트로 고정한다.
- Ktor tenant transaction helper가 동일한 core registry contract를 사용하도록 additive
  overload를 제공한다.
- public KDoc, 영문·한국어 README, API baseline, Gradle publication/CI/Kover 등록을 함께
  갱신한다.

### 비목표

- tenant header parsing, authorization, request/coroutine context, default tenant, global
  database routing, readiness/health check를 core module에 넣지 않는다.
- 공유 `R2dbcConnectionFactoryRegistry` 또는 `TenantConnectionRegistry` 구현을 복제하지 않는다.
- Spring, Ktor, Micrometer, pool configuration binding을 core module의 runtime API로 끌어오지 않는다.
- 기존 `exposedTenantR2dbcTransaction(databaseResolver, ...)`의 signature 또는 예외 계약을 제거하지 않는다.
- 동적 tenant onboarding, key mutation, request lease/drain coordinator, secret storage를 추가하지 않는다.
- `exposed-workshop#285`와 `exposed-r2dbc-workshop#249`의 consumer 예제를 이 provider PR에 합치지 않는다.
- PostgreSQL Testcontainers를 production adapter의 필수 startup 경로로 만들지 않는다. provider는 H2 기반
  deterministic proof를 기본으로 하고 PostgreSQL consumer proof는 연결된 workshop 이슈에서 수행한다.

## 대안과 결정

### 대안 A: Ktor resolver overload만 추가

`ktor/tenant-r2dbc`에 `R2dbcConnectionFactoryRegistry<TenantId>`를 받는 함수를 추가하고,
그 안에서 database를 구성한다. 변경은 작지만 database manager 등록과 close 계약이 Ktor
모듈에 묶이고 비-Ktor consumer가 같은 조립 정책을 사용할 수 없다. #1006의
framework-neutral contract 목표를 충족하지 못하므로 채택하지 않는다.

### 대안 B: 완성된 `Map<K, R2dbcDatabase>`를 받는 core registry

caller가 이미 연결한 database를 map으로 넘기면 adapter는 lookup만 담당한다. 그러나
`R2dbcDatabase.connect`가 등록한 Exposed manager와 factory registry의 lifecycle 소유자가
분리되고, 부분 초기화·중복 key·close failure를 provider가 검증할 수 없다. 기존 resolver를
새 wrapper로 이름만 바꾸는 결과가 되므로 채택하지 않는다.

### 대안 C: adapter가 자체 `ConnectionFactory` map/registry를 재구현

adapter가 entries를 받아 자체 borrowed/owned state machine을 구현하면 API를 한곳에서
보이기 쉽다. 하지만 shared registry와 alias identity·close aggregation 계약이 갈라지고,
수정 때 두 repository의 lifecycle 버그가 재발한다. `R2dbcConnectionFactoryRegistry`를
공개 입력으로 재사용하는 편이 ownership 단일화에 유리하므로 채택하지 않는다.

### 결정: shared registry를 주입하는 framework-neutral Exposed adapter + Ktor bridge

새 `exposed/tenant-r2dbc` 모듈이 아래 책임을 소유한다.

1. caller가 만든 `R2dbcConnectionFactoryRegistry<K>`의 불변 key-to-factory 매핑을 입력으로 받는다.
2. `databaseConfigFactory: (K) -> R2dbcDatabaseConfig`로 tenant별 Exposed 연결 설정을 명시한다.
3. 각 factory에 대해 `R2dbcDatabase.connect(factory, config)`를 호출하고, 성공한 manager 등록을
   adapter resource에 기록한다.
4. `createBorrowed(...)` 생성 경로는 shared registry를 닫지 않고 Exposed database manager만 해제한다.
   `createOwned(...)` 생성 경로는 manager 해제 후 shared registry의 `close()` signal을 `suspend`
   경계에서 기다려 registry lifecycle까지 종료한다. 이때 `createOwned`는 factory 자체의 ownership을
   바꾸지 않으며, 각 entry의
   `ConnectionFactoryOwnership`이 실제 pool 종료 여부를 결정한다.
5. `ktor/tenant-r2dbc`는 `TenantId` context를 읽은 뒤 `registry.databaseFor(tenantId)`를 호출하는
   overload를 제공한다. 기존 resolver overload는 내부 공통 실행 경로를 재사용한다.

이 구조는 Exposed manager와 factory registry의 수명을 분리해 테스트할 수 있고, Ktor가 없는
consumer도 동일한 exact lookup contract를 사용할 수 있다.

## 모듈·의존성·등록 경계

- 새 디렉터리: `exposed/tenant-r2dbc`
- Gradle module: `:bluetape4k-exposed-tenant-r2dbc`
- published artifact: `io.github.bluetape4k.exposed:bluetape4k-exposed-tenant-r2dbc`
- public package: `io.bluetape4k.exposed.tenant.r2dbc`
- public API dependency: `bt4k.exposed.r2dbc`, `bt4k.bluetape4k.r2dbc`
- coroutine/reactive implementation dependency: 기존 `bt4k.kotlinx.coroutines` BOM과 repository
  convention에 맞춘 `kotlinx-coroutines-reactive`/Reactor 지원
- 금지된 core runtime dependency: Spring, Ktor, Micrometer, HikariCP

`settings.gradle.kts`의 `includeModules("exposed", ...)`가 새 디렉터리를 자동으로 project에
포함한다. 하지만 BOM publication, root README module inventory, API baseline, CI/Nightly path
filter와 test/Kover shard는 자동 등록을 가정하지 않고 구현 계획에서 각각 검증한다.

central catalog에는 이미 `bt4k.bluetape4k.r2dbc` alias가 있으며, 이는 shared
`bluetape4k-r2dbc` artifact를 가리킨다. `bt4k.r2dbc.pool`은 별도의 `io.r2dbc:r2dbc-pool`
alias이므로 registry API를 위해 잘못 선택하지 않는다. 이번 provider 작업은 중앙 catalog나
버전 pin을 변경하지 않는다.

## 공개 API 초안

아래는 설계 의도를 고정하는 Kotlin 형태다. 실제 descriptor와 default argument bridge는
구현 전 ABI task와 Kotlin compiler로 확정한다.

```kotlin
package io.bluetape4k.exposed.tenant.r2dbc

import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.Closeable as R2dbcCloseable
import io.bluetape4k.r2dbc.pool.R2dbcConnectionFactoryRegistry
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import reactor.core.publisher.Mono

public interface TenantR2dbcResource {
    public val connectionFactory: ConnectionFactory
    public val database: R2dbcDatabase
}

public class TenantR2dbcResourceRegistry<K : Any> private constructor() : R2dbcCloseable {
    public val configuredTenants: Set<K>
    public fun resourceFor(tenant: K): TenantR2dbcResource
    public fun databaseFor(tenant: K): R2dbcDatabase
    public suspend fun closeSuspending(): Unit
    override public fun close(): Mono<Void>

    public companion object {
        public suspend fun <K : Any> createBorrowed(
            connectionFactories: R2dbcConnectionFactoryRegistry<K>,
            databaseConfigFactory: (K) -> R2dbcDatabaseConfig,
        ): TenantR2dbcResourceRegistry<K>

        public suspend fun <K : Any> createOwned(
            connectionFactories: R2dbcConnectionFactoryRegistry<K>,
            databaseConfigFactory: (K) -> R2dbcDatabaseConfig,
        ): TenantR2dbcResourceRegistry<K>
    }
}

public suspend fun <K : Any, T> TenantR2dbcResourceRegistry<K>.withTenantTransaction(
    tenant: K,
    block: suspend R2dbcTransaction.() -> T,
): T
```

### API 세부 계약

- `K : Any`와 `configuredTenants` immutable key set으로 null key와 registry 외부 map 변경을
  차단한다. key의 `equals`/`hashCode` 안정성은 caller 계약이다. duplicate key와 동일 factory
  alias 검증은 shared `R2dbcConnectionFactoryRegistry` 생성 단계의 선행 계약이며, adapter는
  그 예외를 감싸거나 무시하지 않는다.
- `createBorrowed`와 `createOwned`는 같은 입력 타입을 사용하지만 adapter가 shared registry를 닫을지
  여부를 API 이름으로 명시한다. 두 factory는 R2DBC cleanup 실패를 비동기적으로 기다릴 수 있도록
  `suspend` 함수다. `createOwned`는 shared registry 내부 entry의 `BORROWED`/`OWNED` 정책을
  덮어쓰지 않는다.
- `databaseConfigFactory`는 key별 `R2dbcDatabaseConfig`를 명시적으로 반환한다. adapter는 URL,
  dialect, credentials를 추론하거나 secret을 로그에 기록하지 않는다. factory가 실패하면 이미
  구성한 database manager와 owned registry를 조립 실패 순서의 역순으로 정리한다.
- `resourceFor`는 열린 상태에서 exact match만 수행한다. unknown key는 key 문자열을 예외에 넣지 않는
  `UnknownTenantR2dbcResourceException("Unknown tenant R2DBC resource.")`으로 실패한다.
- `databaseFor`는 `resourceFor(tenant).database`의 동일 object를 반환한다. caller는 반드시
  `suspendTransaction(db = registry.databaseFor(tenant))` 또는 `withTenantTransaction`처럼
  database를 명시해야 하며, 인자 없는 Exposed `suspendTransaction {}`은 tenant routing API가 아니다.
- `withTenantTransaction`은 lookup한 database로 Exposed `suspendTransaction`에 위임한다. registry,
  connection factory, pool, Exposed manager를 transaction마다 생성하거나 닫지 않는다. block의
  취소·원래 예외·rollback 계약은 Exposed에 그대로 위임한다.
- `close()`는 adapter가 등록한 database를 생성 역순으로 `TransactionManager.closeAndUnregister`한
  뒤, `createOwned`인 경우에만 shared registry의 cached close signal을 이어 붙인다. `createBorrowed`는
  factory registry를 건드리지 않는다.
- close signal은 한 번만 구성하고 동시 subscriber가 동일한 결과를 관찰한다. close 시작 이후
  `resourceFor`/`databaseFor`는 lookup하지 않고 고정 `IllegalStateException`으로 실패한다.
- manager unregister와 shared registry close가 모두 실패하면 첫 non-fatal failure를 primary로
  유지하고 이후 failure를 발생 순서대로 `suppressed`에 추가한다. `Error`는 cleanup을 가능한 범위에서
  계속한 뒤 원형으로 전파하고, 이후 subscriber는 fatal 종료 고정 오류를 관찰한다.
- `closeSuspending()`은 `close()` signal을 coroutine으로 기다리는 opt-in convenience다. 취소된
  caller에서도 cleanup은 `NonCancellable` 경계에서 끝낸 뒤 원래 `CancellationException`을 다시
  전파하며, close failure는 suppressed로 보존한다. event-loop에서 blocking `.block()`을 호출하지 않는다.
- adapter는 authorization, tenant context, default fallback, request lease를 제공하지 않는다.
  Ktor overload는 `KtorTenantContext.requireCurrent` 실패를 resolver/registry lookup보다 먼저 전파한다.
- adapter는 lifecycle transition과 terminal close failure를 `KLogging`의 lazy low-cardinality
  메시지로 기록한다. 로그에는 tenant key, URL, credential, connection-factory 문자열을 넣지 않으며,
  deterministic lookup 자체에는 운영 로그를 남기지 않는다.

## 상태·생성·종료 모델

### 생성

1. shared registry의 immutable `keys` 집합을 복사한다. null/duplicate key와 alias 충돌은
   adapter가 factory를 조회하기 전 shared registry가 이미 거부한 상태여야 한다.
2. key 순서대로 `connectionFactory`와 `databaseConfigFactory`를 읽는다.
3. `R2dbcDatabase.connect(factory, config)` 성공 직후 manager 등록을 provisional resource로 기록한다.
4. 전부 성공한 뒤에만 immutable map과 `OPEN` registry를 공개한다.
5. config/database 조립 실패 시 현재와 이전 database를 역순으로 unregister한다. `createOwned`면 shared
   registry close signal도 `suspend` 경계에서 기다려 pool ownership을 누수하지 않는다. `createBorrowed`면 caller-owned
   factory registry를 닫지 않는다.

두 생성 factory가 `suspend`인 이유는 `createOwned` 조립 실패에서도 shared registry의 비동기
close signal을 완료까지 기다리기 위해서다. 따라서 생성은 application startup coroutine이나
별도의 lifecycle dispatcher에서 실행하며, event-loop에서 `runBlocking`이나 `.block()`으로
우회하지 않는다. `createBorrowed`도 같은 signature를 사용해 caller가 ownership 경계를
생성 방식만 보고 바꾸지 않도록 한다.

### 종료

- 외부 관찰 상태는 `OPEN`과 `CLOSED`이며, 구현은 `OPEN`, `CLOSING`, `CLOSED_SUCCESS`,
  `CLOSED_FAILURE`, `CLOSED_FATAL`과 cached completion signal을 사용한다.
- 첫 close subscriber가 선형화 지점을 선점한다. 이후 lookup은 닫힌 고정 오류로 실패하고,
  concurrent close subscriber는 같은 signal을 기다린다.
- cleanup은 database manager unregister를 항상 시도한 뒤 owned factory registry close를 시도한다.
  한 단계가 실패해도 독립된 나머지 resource를 계속 정리한다.
- close signal은 성공·ordinary failure·fatal failure를 cache하여 재시도나 double-close를 만들지 않는다.
  shared registry가 이미 닫힌 경우에도 adapter는 Exposed manager unregister를 먼저 수행한다.

## 실패 모드와 방어 계약

| 실패 모드 | 방어 계약 | 검증 |
|---|---|---|
| unknown tenant가 다른 tenant/default DB로 fallback | exact lookup과 고정 unknown 예외, global `suspendTransaction {}` 금지 | unknown lookup 및 default database drift 회귀 테스트 |
| database config/connection 조립 중 부분 초기화 누수 | provisional manager를 생성 역순으로 unregister하고 owned registry close를 이어서 실행 | 조립 실패·cleanup failure·suppressed 순서 테스트 |
| borrowed registry를 adapter close가 닫음 | `createBorrowed`는 manager만 해제하고 shared `R2dbcConnectionFactoryRegistry`를 조회/close하지 않음 | borrowed close 후 factory 조회 가능 테스트 |
| owned registry close와 manager unregister가 경쟁하거나 두 번 실행됨 | cached close signal과 state machine으로 한 번만 실행, concurrent subscriber는 동일 결과 관찰 | barrier 기반 close race 및 close count 테스트 |
| Exposed manager가 global registry에 남아 이후 transaction이 잘못된 DB를 사용 | `TransactionManager.closeAndUnregister`를 모든 정상·실패 종료 경로에서 호출 | close 후 explicit transaction fail/manager absence 테스트 |
| Ktor context가 없거나 취소된 요청이 다음 tenant에 오염됨 | context require를 lookup보다 먼저 수행하고 기존 cancellation helper를 재사용 | missing/cancelled/A-B concurrent routing 테스트 |
| 예외 메시지에 tenant key/secret가 노출됨 | unknown·closed 오류는 고정 문구, callback 예외는 provider log에 복제하지 않음 | message/log redaction 회귀 테스트 |

## 호환성·마이그레이션

- 기존 `ktor/tenant-r2dbc` resolver 함수는 삭제·deprecated 처리하지 않고 유지한다. registry overload는
  additive API이며 `TenantId`와 기존 `MeterRegistry`·block signature를 보존한다.
- 새 module은 별도 artifact이므로 기존 consumer의 classpath와 ABI를 변경하지 않는다. public API에
  등장하는 `R2dbcConnectionFactoryRegistry`, `R2dbcDatabaseConfig`, `R2dbcDatabase`는 `api` dependency로
  선언한다.
- Exposed 1.6.1 `R2dbcDatabase.connect`와 `TransactionManager.closeAndUnregister`를 기준으로 구현한다.
  Exposed patch에서 해당 overload가 바뀌면 compile/API baseline이 먼저 실패하도록 한다.
- module API baseline은 `updateKotlinAbi`로 생성하고 `checkKotlinAbi`로 검증한다. ABI dump를 손으로
  작성하지 않는다.
- consumer 예제는 provider artifact가 publish graph에서 해결된 이후 `#285`와 `#249`에서 각각
  수행한다. 해당 작업은 H2와 PostgreSQL routing proof를 포함하지만 이 provider PR의 merge를
  기다린다.

## 수용 기준과 DoD

### 기능·수명

- [ ] `exposed/tenant-r2dbc`가 settings auto-discovery, publication inventory, BOM와 module API
  baseline에 정확히 한 번 등록된다.
- [ ] borrowed/owned 생성 경로가 shared registry의 factory ownership을 변경하지 않고 Exposed
  manager와 registry close 순서를 문서화한다.
- [ ] shared registry boundary의 duplicate/null/alias 방어가 선행되고, adapter의 unknown key,
  stable hash collision, config failure, close race, ordinary/fatal failure와 suppressed identity가
  테스트된다.
- [ ] `withTenantTransaction`과 Ktor registry overload가 매번 명시적 tenant database를 사용하고
  missing/unknown/cancelled context에서 fail-closed한다.

### 품질·경계

- [ ] core dependency graph에 Spring/Ktor/Micrometer/HikariCP가 없다.
- [ ] KDoc와 영문·한국어 README가 API, ownership, shutdown, default fallback 금지를 설명한다.
- [ ] 기존 Ktor resolver 테스트가 모두 통과하고 새 module 테스트도 H2 R2DBC에서 통과한다.
- [ ] Kotlin ABI, `git diff --check`, Detekt, publication POM/module metadata, CI/Nightly path/shard,
  Kover non-empty report 검증이 통과한다.
- [ ] `exposed-workshop#285`와 `exposed-r2dbc-workshop#249`가 provider issue와 연결된 상태를
  live GitHub에서 다시 읽는다. consumer 구현 자체는 별도 이슈로 남는다.

### 종료 조건

설계 리뷰와 구현 계획 리뷰에서 P0/P1이 0이고 사용자가 문서를 승인하면 구현 단계로 이동한다.
구현·검증·lesson·PR·CI까지 완료하기 전에는 issue close나 merge-ready를 주장하지 않는다.

## 문서 writer gate 기록

- SPW-01: PASS — 한국어 설계 문서, provider/consumer 독자, #1006·#285·#249·Exposed 1.6.1·공유 registry
  source ledger와 unresolved boundary를 명시했다.
- SPW-02: PASS — 문제, 제약, 대안, 선택안, API, lifecycle, 실패 모드, 호환성, 수용 기준과 종료 조건을
  포함했다.
- SPW-03: PASS — 한국어 technical register, 고정 API/명령/URL/식별자 보존, ownership·resource·registry
  용어 일관성을 확인했다.
- SPW-04: PASS — 현재 소스·중앙 catalog·GNO 설계·baseline 테스트 결과와 설계 주장을 대조했다.
- SPW-05: PASS — Markdown heading/table/code fence를 재독하고 미완성 표식과 의미 충돌이 없음을
  확인했다.

## 설계 리뷰 상태

performance, stability, security, operator/Ops, developer/API, user/caller의 6개 관점과
main-session 통합 리뷰를 실행했고 P0/P1=0으로 판정했다. 결과는
`docs/superpowers/reviews/2026-12-14-issue-1006-tenant-r2dbc-adapter-spec-review.md`에 기록했다.
다음 게이트는 구현 계획 6관점 리뷰와 사용자의 계획 승인이다. 구현·CI·merge-ready 증거가 수집되기
전에는 issue close나 merge-ready를 주장하지 않는다.
