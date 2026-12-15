# bluetape4k-exposed-tenant-r2dbc

English | [한국어](./README.ko.md)

Framework-neutral tenant resource lifecycle support for JetBrains Exposed R2DBC.
The module will connect the shared `R2dbcConnectionFactoryRegistry<K>` to one
Exposed `R2dbcDatabase` per configured tenant and provide exact-match lookup
without introducing a default or global tenant database.

This module is part of the `2.2.0-SNAPSHOT` development line. It is not included
in the stable `2.1.0` BOM. The public implementation is being delivered in
small steps so the API, lifecycle, and ABI contracts are verified before the
consumer examples in `exposed-workshop` and `exposed-r2dbc-workshop`.

## Dependency

Declare the central BOM once. Do not add an individual version to the module
coordinate.

```kotlin
dependencies {
    implementation(platform("io.github.bluetape4k:bluetape4k-dependencies:2.2.0-SNAPSHOT"))
    implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-tenant-r2dbc")
}
```

The artifact is intentionally framework-neutral. Spring, Ktor, Micrometer,
pool configuration, tenant authentication, and request context remain caller or
adapter responsibilities.

## Planned API boundary

The provider accepts the already configured shared registry rather than
reimplementing its `ConnectionFactory` ownership and alias checks. The upcoming
API exposes two lifecycle choices:

- `createBorrowed(...)` unregisters Exposed databases but leaves the shared
  registry and its factories owned by the caller.
- `createOwned(...)` unregisters Exposed databases and then awaits the shared
  registry close signal. The shared registry's `BORROWED`/`OWNED` entries still
  decide which factories are actually closed.

Both functions are `suspend` functions so an asynchronous R2DBC close never
requires `.block()` or `runBlocking` on an event loop.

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

Always pass the selected tenant database explicitly through
`withTenantTransaction` or `suspendTransaction(db = resources.databaseFor(tenant))`.
An argument-free Exposed `suspendTransaction {}` uses the global primary database
and is not a tenant routing API.

## Lookup and ownership rules

- `resourceFor` and `databaseFor` perform exact lookup; an unknown tenant never
  falls back to another or default database.
- Tenant keys must be stable for the lifetime of the registry. The shared
  registry validates null, duplicate, and incompatible factory aliases before
  this adapter assembles Exposed databases.
- Exposed transaction managers are always unregistered by this adapter during
  close, in reverse creation order.
- `createBorrowed` never closes the caller-owned shared registry.
- `createOwned` closes the shared registry after Exposed manager cleanup and
  preserves ordinary and fatal cleanup failures.
- The adapter does not authorize a tenant, parse headers, manage request leases,
  or run readiness checks. Perform those operations before lookup at the
  application or framework boundary.

## Shutdown order

The application owns admission and draining:

1. Stop accepting new tenant work.
2. Drain active transactions that already acquired a resource.
3. Await `closeSuspending()` from the application lifecycle coroutine.

The close signal is cached so concurrent callers observe one cleanup result.
The adapter never logs tenant keys, URLs, credentials, or connection-factory
string representations.

## Related work

- Provider issue: [#1006](https://github.com/bluetape4k/bluetape4k-exposed/issues/1006)
- Epic: [#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)
- JDBC/R2DBC policy example:
  [exposed-workshop#285](https://github.com/bluetape4k/exposed-workshop/issues/285)
- R2DBC consumer example:
  [exposed-r2dbc-workshop#249](https://github.com/bluetape4k/exposed-r2dbc-workshop/issues/249)

The workshop issues remain separate consumer work and are not changed by this
provider module scaffold.
