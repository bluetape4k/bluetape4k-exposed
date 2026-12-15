# AGENTS.md - bluetape4k-exposed

## Guidance hierarchy

Before applying this repository overlay, read and follow the guidance in this
order:

1. User scope: `${CODEX_HOME:-$HOME/.codex}/AGENTS.md`.
2. Workspace scope: `/Users/debop/work/bluetape4k/.github/docs/workspace/AGENTS.md`.

Apply both broader scopes before repository-specific rules.

This repository inherits the workspace guidance from `../AGENTS.md`.
Read and follow the workspace root guide first. This file only adds
repo-specific layout, commands, domain rules, and local exceptions.


JetBrains Exposed ORM extensions for Kotlin: JDBC/R2DBC repositories, cache
integrations, JSON serialization, encryption columns, and Spring Boot 4
auto-configuration.

- Group: `io.github.bluetape4k.exposed`
- Publishing: Maven Central through NMCP

## Layout

```text
exposed/
  core/
  dao/
  jdbc/
  tenant-jdbc/           # framework-neutral tenant DataSource/Exposed Database registry
  tenant-r2dbc/          # framework-neutral tenant ConnectionFactory/Exposed R2dbcDatabase registry
  r2dbc/
  r2dbc-dao/
  jdbc-tests/
  r2dbc-tests/
  cache/
  jdbc-caffeine/
  jdbc-lettuce/
  jdbc-redisson/
  r2dbc-caffeine/
  r2dbc-lettuce/
  r2dbc-redisson/
  jackson2/
  jackson3/
  fastjson2/
  tink/
  measured/
  mysql8/
  postgresql/
  bigquery/
  clickhouse/
  trino/
  starrocks/
  cockroachdb/
  duckdb/
  druid/
  timefold-solver-persistence/
  bom/
utils/
  batch/
    core/                 # API, runner/DSL, in-memory repository, CheckpointJson
    jdbc/                 # JDBC tables, mapper, repository, reader, writer
    r2dbc/                # R2DBC-owned tables, mapper, repository, reader, writer
    consumer-fixtures/    # isolated published-coordinate consumers
examples/
  jdbc-demo/
  r2dbc-demo/
  ktor-exposed-demo/
benchmark/
  exposed-benchmark/
docs/
  manual/
spring-boot/
  jdbc/
  r2dbc/
  batch-exposed/
  spring-modulith/
ktor/
  core/                  # backend-neutral Ktor contracts, probes, and routes
  jdbc/                  # JDBC-specific Ktor adapter
  r2dbc/                 # R2DBC-specific Ktor adapter
  cache/                 # cache-specific Ktor adapter
  exposed/
buildSrc/
```

## Module Naming

`settings.gradle.kts` maps directories to published-style Gradle names. Examples:

| Directory | Gradle module |
|---|---|
| `exposed/core` | `:bluetape4k-exposed-core` |
| `exposed/jdbc` | `:bluetape4k-exposed-jdbc` |
| `exposed/tenant-jdbc` | `:bluetape4k-exposed-tenant-jdbc` |
| `exposed/tenant-r2dbc` | `:bluetape4k-exposed-tenant-r2dbc` |
| `exposed/r2dbc` | `:bluetape4k-exposed-r2dbc` |
| `exposed/r2dbc-dao` | `:bluetape4k-exposed-r2dbc-dao` |
| `spring-boot/jdbc` | `:bluetape4k-exposed-spring-boot-jdbc` |
| `spring-boot/r2dbc` | `:bluetape4k-exposed-spring-boot-r2dbc` |
| `ktor/core` | `:bluetape4k-exposed-ktor-core` |
| `ktor/jdbc` | `:bluetape4k-exposed-ktor-jdbc` |
| `ktor/r2dbc` | `:bluetape4k-exposed-ktor-r2dbc` |
| `ktor/cache` | `:bluetape4k-exposed-ktor-cache` |
| `ktor/exposed` | `:bluetape4k-exposed-ktor` (compatibility aggregator) |
| `examples/jdbc-demo` | `:exposed-spring-boot-jdbc-demo` |
| `examples/r2dbc-demo` | `:exposed-spring-boot-r2dbc-demo` |
| `utils/batch/core` | `:bluetape4k-exposed-batch-core` |
| `utils/batch/jdbc` | `:bluetape4k-exposed-batch-jdbc` |
| `utils/batch/r2dbc` | `:bluetape4k-exposed-batch-r2dbc` |
| `utils/batch` | `:bluetape4k-exposed-batch` (compatibility aggregator) |

## Commands

```bash
./gradlew clean build
./gradlew build -x test --parallel
./gradlew :bluetape4k-exposed-core:build
./gradlew :bluetape4k-exposed-jdbc:test
./gradlew :bluetape4k-exposed-r2dbc:test
./gradlew :bluetape4k-exposed-ktor:test
./gradlew :bluetape4k-exposed-ktor-core:test
./gradlew :bluetape4k-exposed-ktor-jdbc:test
./gradlew :bluetape4k-exposed-ktor-r2dbc:test
./gradlew :bluetape4k-exposed-ktor-cache:test
./gradlew :bluetape4k-exposed-jdbc-lettuce:test
./gradlew :bluetape4k-exposed-batch-core:test
./gradlew :bluetape4k-exposed-batch-jdbc:test
./gradlew :bluetape4k-exposed-batch-r2dbc:test
./gradlew :bluetape4k-exposed-batch:test
./gradlew test --tests "io.bluetape4k.exposed.jdbc.ExposedJdbcRepositoryTest"
./gradlew :bluetape4k-exposed-spring-boot-jdbc:test
./gradlew exportManualModuleInventory
MANUAL_SITE_ROOT=${MANUAL_SITE_ROOT:-../bluetape4k.github.io}
TOOL_ROOT="$MANUAL_SITE_ROOT/scripts/manual/repositories/bluetape4k-exposed"
MANUAL_ROOT="$MANUAL_SITE_ROOT/docs/manual/bluetape4k-exposed"
ruby "$TOOL_ROOT/validate_manuals.rb" build/manual/module-inventory-1.11.0.json "$MANUAL_ROOT/manifest.yaml"
ruby "$TOOL_ROOT/validate_release_manuals.rb" 1.11.0 <release-commit>
./gradlew detekt
./gradlew publishAggregationToCentralSnapshots
./gradlew publishAggregationToCentralPortal
```

## Design Contracts

- JDBC repository code runs inside Exposed `transaction {}`.
- R2DBC repository code uses `suspendTransaction {}`.
- Cache-backed repositories use decorator-style wrappers around repository
  delegates.
- DDD contracts in this repository must stay Spring-neutral and JaVers-neutral.
  `AggregateRoot`, `DomainEvent`, and event-publishing helpers may support
  repository lifecycle integration, but they must not depend on JaVers audit
  types or encode JaVers commit semantics.
- This repository owns Exposed repository execution, cache behavior,
  transaction boundaries, and Spring Boot/Ktor adapters. Audit history and
  JaVers snapshot persistence belong in `bluetape4k-javers`.
- JSON/encryption column helpers should match existing module-specific DSL
  styles.
- Ktor integration is explicit opt-in only. Applications own `Database`,
  `R2dbcDatabase`, dispatchers, pools, content negotiation, status page
  composition, metrics registries, and resource shutdown.
- Spring Boot modules expose enable annotations and conditional auto-config.
- The central site owns user-facing module behavior under
  `bluetape4k.github.io/docs/manual/bluetape4k-exposed`; this repository must
  not recreate a second `docs/manual/` tree. Keep the English and Korean
  central landings in parity, pin stable manuals to an exact release ref and
  commit, and link only files that exist in that release tree.
- Consumers declare the `bluetape4k-dependencies` BOM version; manual and README
  examples omit individual bluetape4k library versions.
- Manual diagrams use the approved dark family and keep SVG/PNG pairs. Run the
  `bluetape-diagram` checklist, CairoSVG render, connector audits, and full-size
  PNG inspection after the final SVG change.

## Test Environment

| Variable | Values | Purpose |
|---|---|---|
| `EXPOSED_TEST_DB` | `H2`, `POSTGRESQL`, `MYSQL_V8` | Select test DB |
| `TESTCONTAINERS_RYUK_DISABLED` | `true` | Disable Ryuk in CI |
| `DOCKER_HOST` | Docker socket | CI Docker host |

## Publishing

- Snapshot: `./gradlew publishAggregationToCentralSnapshots`
- Release: clear `snapshotVersion`, then run
  `./gradlew publishAggregationToCentralPortal`.

## CI

- CI is optimized for fast modules without Docker.
- Nightly covers PostgreSQL, MySQL, Redis, and broader Testcontainers paths.
- Snapshot publishing follows successful nightly or manual dispatch.

## Repo-Specific Guards

- For module or artifact moves, scan workflows for both old and new names, then
  update generated catalog/check scripts with the same branch.
- Run PostgreSQL, MySQL, Redis, and other Exposed Testcontainers-backed
  verification sequentially.
