import org.gradle.api.tasks.testing.Test

repositories {
    mavenCentral()
    google()
}

plugins {
    `kotlin-dsl`
}

val verifyBuildSrcAssertionPolicy = tasks.register<Test>("verifyBuildSrcAssertionPolicy") {
    group = "verification"
    description = "Rejects assertion imports outside the documented buildSrc bootstrap policy."
    dependsOn(tasks.named("testClasses"))
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter {
        includeTestsMatching("BuildSrcAssertionPolicyTest")
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(gradleTestKit())
}

tasks.test {
    useJUnitPlatform()
}

tasks.named("check") {
    dependsOn(verifyBuildSrcAssertionPolicy)
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_4)
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_4)
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25)
    }
}
