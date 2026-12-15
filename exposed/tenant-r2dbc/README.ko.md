# bluetape4k-exposed-tenant-r2dbc

[English](./README.md) | 한국어

JetBrains Exposed R2DBC를 위한 framework-neutral tenant resource lifecycle
모듈입니다. 공유 `R2dbcConnectionFactoryRegistry<K>`를 설정된 각 tenant의
Exposed `R2dbcDatabase`와 연결하고, 기본 tenant나 전역 tenant database 없이
exact-match 조회를 제공합니다.

이 모듈은 `2.2.0-SNAPSHOT` 개발선에 속하며 안정판 `2.1.0` BOM에는 포함되지
않습니다. `exposed-workshop`과 `exposed-r2dbc-workshop`의 consumer 예제를
진행하기 전에 API, lifecycle, ABI 계약을 작은 단계로 검증합니다.

## Dependency

중앙 BOM을 한 번 선언하고 module coordinate에는 개별 버전을 넣지 않습니다.

```kotlin
dependencies {
    implementation(platform("io.github.bluetape4k:bluetape4k-dependencies:2.2.0-SNAPSHOT"))
    implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-tenant-r2dbc")
}
```

이 모듈은 framework-neutral 경계를 유지합니다. Spring, Ktor, Micrometer,
pool 설정, tenant 인증·인가, request context는 호출자 또는 framework adapter의
책임입니다.

## 예정된 API 경계

provider는 `ConnectionFactory` ownership과 alias 검사를 다시 구현하지 않고,
이미 구성된 공유 registry를 입력으로 받습니다. 다음 두 lifecycle 선택을
제공하는 API를 구현합니다.

- `createBorrowed(...)`는 Exposed database를 unregister하지만 공유 registry와
  factory lifecycle은 호출자에게 남깁니다.
- `createOwned(...)`는 Exposed database를 unregister한 뒤 공유 registry close
  signal을 기다립니다. 실제 factory 종료 여부는 공유 registry entry의
  `BORROWED`/`OWNED` 정책이 결정합니다.

두 함수 모두 `suspend` 함수입니다. 비동기 R2DBC close를 event loop에서
`.block()`이나 `runBlocking`으로 우회하지 않기 위해서입니다.

```kotlin
val connectionFactories = R2dbcConnectionFactoryRegistry(
    mapOf(
        TenantId.ACME to R2dbcConnectionFactoryEntry.borrowed(acmeFactory),
        TenantId.GLOBEX to R2dbcConnectionFactoryEntry.borrowed(globexFactory),
    ),
)

val resources = TenantR2dbcResourceRegistry.createBorrowed(
    connectionFactories = connectionFactories,
    databaseConfigFactory = { tenantId -> configFor(tenantId) },
)

resources.withTenantTransaction(TenantId.ACME) {
    performTenantWork()
}

resources.closeSuspending()
```

tenant database는 `withTenantTransaction` 또는
`suspendTransaction(db = resources.databaseFor(tenant))`처럼 항상 명시하세요.
인자 없는 Exposed `suspendTransaction {}`은 전역 primary database를 사용하므로
tenant routing API가 아닙니다.

## 조회와 ownership 규칙

- `resourceFor`와 `databaseFor`는 exact lookup을 수행하며, 알 수 없는 tenant를
  다른 database나 기본 database로 fallback하지 않습니다.
- tenant key는 registry 수명 동안 안정적이어야 합니다. 공유 registry가 null,
  중복, 호환되지 않는 factory alias를 먼저 검증한 뒤 adapter가 Exposed database를
  조립합니다.
- Exposed transaction manager는 adapter가 항상 역순으로 unregister합니다.
- `createBorrowed`는 호출자가 소유한 공유 registry를 닫지 않습니다.
- `createOwned`는 Exposed manager cleanup 뒤 공유 registry를 닫고 일반·fatal
  cleanup 실패를 보존합니다.
- adapter는 tenant 인가, header parsing, request lease, readiness check를
  제공하지 않습니다. 애플리케이션 또는 framework 경계에서 lookup 전에 처리하세요.

## 종료 순서

애플리케이션이 admission과 drain을 소유합니다.

1. 새 tenant 작업 수락을 중단합니다.
2. 이미 resource를 획득한 활성 transaction을 drain합니다.
3. 애플리케이션 lifecycle coroutine에서 `closeSuspending()`을 await합니다.

close signal은 cache되므로 동시에 호출해도 하나의 cleanup 결과를 관찰합니다.
adapter는 tenant key, URL, credential, connection-factory 문자열 표현을 로그에
남기지 않습니다.

## 관련 작업

- provider issue: [#1006](https://github.com/bluetape4k/bluetape4k-exposed/issues/1006)
- Epic: [#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)
- JDBC/R2DBC 정책 비교 예제:
  [exposed-workshop#285](https://github.com/bluetape4k/exposed-workshop/issues/285)
- R2DBC consumer 예제:
  [exposed-r2dbc-workshop#249](https://github.com/bluetape4k/exposed-r2dbc-workshop/issues/249)

두 workshop issue는 별도의 consumer 작업으로 유지하며, 이번 provider module
scaffold에서는 변경하지 않습니다.
