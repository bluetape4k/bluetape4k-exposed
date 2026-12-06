# bluetape4k-exposed-ktor-core

선택형 Exposed 아티팩트가 공유하는 backend-neutral Ktor health/readiness 계약입니다. JDBC, R2DBC, cache backend 의존성을 포함하지 않습니다.

```kotlin
implementation(platform("io.github.bluetape4k:bluetape4k-dependencies:<version>"))
implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-ktor-core")
```

호출자가 소유한 cooperative probe와 `Route.bluetape4kExposedHealthRoutes`를 사용하세요. [모듈 매뉴얼](https://bluetape4k.github.io/ko/manual/bluetape4k-exposed/2.0/modules/bluetape4k-exposed-ktor-core/)을 참고하세요.

route extension은 health와 readiness handler를 등록하고 `Unit`을 반환합니다. dispatcher, scope, probe, database 또는 resource를 생성하지 않으며, status-page mapping은 core 또는 선택한 backend adapter extension을 별도로 조합하세요.
