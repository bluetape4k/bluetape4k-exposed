val supportedMigrationDriftDatabases = setOf("H2", "POSTGRESQL", "MYSQL_V8")
val migrationDriftDatabase = providers.environmentVariable("EXPOSED_TEST_DB")
    .map {
        val selected = it.trim().uppercase().ifEmpty { "H2" }
        require(selected in supportedMigrationDriftDatabases) {
            "EXPOSED_TEST_DB must be one of ${supportedMigrationDriftDatabases.joinToString()}"
        }
        selected
    }
    .orElse("H2")

tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("migration-drift")
    }
}

tasks.register<Test>("migrationDriftTest") {
    group = "verification"
    description = "Runs live R2DBC schema migration drift tests."

    val testSourceSet = sourceSets.named("test").get()
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath

    inputs.property("exposedTestDb", migrationDriftDatabase)
    environment("EXPOSED_TEST_DB", migrationDriftDatabase.get())
    outputs.upToDateWhen { false }
    outputs.cacheIf { false }

    maxParallelForks = 1
    systemProperty("junit.jupiter.execution.parallel.enabled", "false")
    useJUnitPlatform {
        includeTags("migration-drift")
    }
    jvmArgs(
        "-Xshare:off",
        "-Xms2M",
        "-Xmx2G",
        "-XX:+UseG1GC",
        "-XX:+UnlockExperimentalVMOptions",
        "-XX:+EnableDynamicAgentLoading",
        "--enable-preview",
        "-Didea.io.use.nio2=true",
    )

    binaryResultsDirectory.set(layout.buildDirectory.dir("test-results/migrationDriftTest/binary"))
    reports.junitXml.required.set(true)
    reports.junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/migrationDriftTest"))
    reports.junitXml.includeSystemOutLog.set(false)
    reports.junitXml.includeSystemErrLog.set(false)
    reports.html.required.set(false)
}

configurations {
    testImplementation.get().extendsFrom(compileOnly.get(), runtimeOnly.get())
}

val issue882LegacyR2dbcTests by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

repositories {
    ivy {
        name = "issue882ReleasedR2dbcTests"
        url = uri("https://repo.maven.apache.org/maven2/io/github/bluetape4k/exposed/bluetape4k-exposed-r2dbc-tests")
        patternLayout {
            artifact("[revision]/bluetape4k-exposed-r2dbc-tests-[revision].[ext]")
        }
        metadataSources {
            artifact()
        }
    }
}

dependencies {
    add(issue882LegacyR2dbcTests.name, "io.github.bluetape4k.exposed.fixture:released-r2dbc-tests:2.0.0@jar") {
        isTransitive = false
    }

    implementation(platform(bt4k.spring.boot4.dependencies))
    // Exposed
    implementation(platform(bt4k.exposed.bom))
    api(platform(bt4k.kotlinx.coroutines.bom))
    api(platform(bt4k.testcontainers.bom))

    api(bt4k.exposed.core)
    api(bt4k.exposed.r2dbc)
    implementation(libs.exposed.migration.r2dbc)
    testImplementation(libs.exposed.json)
    testImplementation(libs.exposed.crypt)
    testRuntimeOnly(bt4k.bouncycastle.bcprov)
    testRuntimeOnly("org.springframework:spring-core")
    implementation(bt4k.exposed.java.time)

    // Id Generators
    implementation(bt4k.bluetape4k.idgenerators)
    implementation(bt4k.java.uuid.generator)

    // Coroutines
    compileOnly(bt4k.bluetape4k.coroutines)
    compileOnly(libs.kotlinx.coroutines.core)
    compileOnly(libs.kotlinx.coroutines.reactor)
    testImplementation(libs.kotlinx.coroutines.test)

    // R2DBC
    api(bt4k.r2dbc.spi)
    api(bt4k.r2dbc.pool)
    implementation(bt4k.r2dbc.h2)
    implementation(bt4k.r2dbc.mariadb)
    implementation(bt4k.r2dbc.mysql)
    implementation(bt4k.r2dbc.postgresql)

    // Netty
    implementation(bt4k.bluetape4k.netty)

    // Bluetape4k Modules for Testing
    api(bt4k.bluetape4k.assertions)
    api(bt4k.bluetape4k.junit5)
    api(bt4k.bluetape4k.testcontainers)
    api(libs.testcontainers.mariadb)
    api(libs.testcontainers.mysql)
    api(libs.testcontainers.postgresql)

    // Database Drivers for Testcontainers Database
    compileOnly(bt4k.h2.v2)
    compileOnly(bt4k.mariadb.java.client)
    compileOnly(bt4k.mysql.connector.j)
    compileOnly(bt4k.postgresql)

    testImplementation("org.springframework.boot:spring-boot-starter-test") {
        exclude(group = "junit", module = "junit")
        exclude(group = "org.junit.vintage", module = "junit-vintage-engine")
        exclude(module = "mockito-core")
    }
}

val compileIssue882LegacyConsumer by tasks.registering(JavaCompile::class) {
    source(fileTree("src/test/legacy-consumer/java") { include("**/*.java") })
    classpath = files(issue882LegacyR2dbcTests, configurations.getByName("testCompileClasspath"))
    destinationDirectory.set(layout.buildDirectory.dir("classes/java/issue882LegacyConsumer"))
    options.encoding = "UTF-8"
}

tasks.named<Test>("test") {
    dependsOn(compileIssue882LegacyConsumer)
    classpath = classpath.plus(files(compileIssue882LegacyConsumer.flatMap { it.destinationDirectory }))
}
