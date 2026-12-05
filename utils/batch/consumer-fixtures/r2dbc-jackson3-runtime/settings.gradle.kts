import org.gradle.api.initialization.resolve.RepositoriesMode

pluginManagement {
    repositories { gradlePluginPortal(); mavenCentral() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    val consumerRepo = providers.gradleProperty("issue731ConsumerRepo")
        .orElse(providers.environmentVariable("ISSUE731_CONSUMER_REPO"))
        .get()
    repositories {
        maven { url = uri(consumerRepo) }
        maven {
            name = "central-snapshots"
            url = uri("https://central.sonatype.com/repository/maven-snapshots/")
            metadataSources { mavenPom() }
            content {
                includeGroupAndSubgroups("io.github.bluetape4k")
                excludeGroupAndSubgroups("io.github.bluetape4k.exposed")
            }
        }
        mavenCentral()
    }
}
rootProject.name = "issue731-r2dbc-jackson3-runtime"
