# bluetape4k-exposed-ktor-core

Backend-neutral Ktor health and readiness contracts for selective Exposed artifacts. It has no JDBC, R2DBC, or cache backend dependency.

```kotlin
implementation(platform("io.github.bluetape4k:bluetape4k-dependencies:<version>"))
implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-ktor-core")
```

Use `Route.bluetape4kExposedHealthRoutes` with caller-owned cooperative probes. See the [module manual](https://bluetape4k.github.io/manual/bluetape4k-exposed/2.0/modules/bluetape4k-exposed-ktor-core/).

The route extension registers the health and readiness handlers and returns `Unit`. It creates no dispatcher, scope, probe, database, or resource; compose status-page mappings separately with the core or selected backend adapter extension.
