configurations {
    testImplementation.get().extendsFrom(compileOnly.get(), runtimeOnly.get())
}

dependencies {
    api(platform(bt4k.kotlinx.coroutines.bom))
    api(platform(bt4k.exposed.bom))

    // Exposed R2DBC and the shared tenant-keyed ConnectionFactory registry.
    api(bt4k.exposed.r2dbc)
    api(bt4k.bluetape4k.r2dbc)

    // Coroutine-native transaction and reactive cleanup boundaries.
    api(bt4k.bluetape4k.coroutines)
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.coroutines.reactive)

    // Bluetape4k modules for deterministic H2 and assertion tests.
    testImplementation(bt4k.bluetape4k.assertions)
    testImplementation(bt4k.bluetape4k.junit5)
    testImplementation(libs.kotlinx.coroutines.test)
    testRuntimeOnly(bt4k.r2dbc.h2)
}
