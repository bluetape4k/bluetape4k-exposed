configurations {
    testImplementation.get().extendsFrom(compileOnly.get(), runtimeOnly.get())
}

dependencies {
    api(platform(bt4k.kotlinx.coroutines.bom))

    // Exposed
    api(platform(bt4k.exposed.bom))
    api(project(":bluetape4k-exposed-core"))
    api(libs.exposed.dao)
    compileOnly(bt4k.exposed.jdbc)
    compileOnly(bt4k.exposed.java.time)

    // Entity ID generators
    api(bt4k.bluetape4k.idgenerators)
    api(bt4k.java.uuid.generator)

    testImplementation(project(":bluetape4k-exposed-jdbc-tests"))

    testImplementation(bt4k.bluetape4k.junit5)
    testImplementation(bt4k.bluetape4k.testcontainers)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.testcontainers.mariadb)
    testImplementation(libs.testcontainers.mysql)
    testImplementation(libs.testcontainers.postgresql)

    // Database Drivers
    testRuntimeOnly(bt4k.h2.v2)
    testRuntimeOnly(bt4k.mariadb.java.client)
    testRuntimeOnly(bt4k.mysql.connector.j)
    testRuntimeOnly(bt4k.postgresql)
    testRuntimeOnly(bt4k.pgjdbc.ng)
}
