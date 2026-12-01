import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/** Gradle script 객체를 캡처하지 않고 examples의 Detekt와 Kotlin 규칙을 검증합니다. */
abstract class VerifyExampleDetektTask : DefaultTask() {
    @get:Input
    abstract val exampleProjectPaths: SetProperty<String>

    @get:Input
    abstract val projectReportDirectories: MapProperty<String, String>

    @get:Input
    abstract val rootDirectoryPath: Property<String>

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val reportDirectories: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val productionSources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val testSources: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val projectPaths = exampleProjectPaths.get()
        check(projectPaths.isNotEmpty()) {
            "Example Detekt aggregate has no examples projects"
        }

        val reportsByProject = projectReportDirectories.get().mapValues { (_, reportDirectoryPath) ->
            File(reportDirectoryPath).walkTopDown()
                .filter { file -> file.isFile && file.extension == "xml" && file.length() > 0L }
                .toList()
        }
        val missingReports = reportsByProject
            .filterValues { reports -> reports.isEmpty() }
            .keys

        check(missingReports.isEmpty()) {
            "Example Detekt missing non-empty XML report for: ${missingReports.joinToString()}"
        }
        logger.lifecycle(
            "Example Detekt analyzed projects: ${reportsByProject.keys.joinToString()}",
        )

        val rootDirectory = File(rootDirectoryPath.get()).toPath()
        val productionPatternRules = listOf(
            "production println" to Regex("\\bprintln\\s*\\("),
            "production System output" to Regex("System\\.(out|err)"),
            "production non-null assertion" to Regex("!!"),
        )
        val testPatternRules = listOf(
            "test raw assertion" to Regex(
                "import\\s+(org\\.junit\\.jupiter\\.api\\.Assertions\\.assert|kotlin\\.test\\.assert)",
            ),
        )
        val ktorUuidPatternRule = "Ktor production direct UUID" to Regex("UUID\\.randomUUID\\s*\\(")
        val violations = buildList {
            productionSources.files.forEach { source ->
                val relative = rootDirectory.relativize(source.toPath()).toString()
                    .replace(File.separatorChar, '/')
                val rules = productionPatternRules +
                    if (relative.startsWith("examples/ktor-exposed-demo/")) {
                        listOf(ktorUuidPatternRule)
                    } else {
                        emptyList()
                    }
                rules.forEach { (name, pattern) ->
                    source.readLines().forEachIndexed { index, line ->
                        if (pattern.containsMatchIn(line)) {
                            add("$name: $relative:${index + 1}")
                        }
                    }
                }
            }
            testSources.files.forEach { source ->
                val relative = rootDirectory.relativize(source.toPath()).toString()
                    .replace(File.separatorChar, '/')
                testPatternRules.forEach { (name, pattern) ->
                    source.readLines().forEachIndexed { index, line ->
                        if (pattern.containsMatchIn(line)) {
                            add("$name: $relative:${index + 1}")
                        }
                    }
                }
            }
        }
        check(violations.isEmpty()) {
            "Example Kotlin pattern violations:\n${violations.joinToString("\n")}"
        }
        logger.lifecycle(
            "Example pattern rules passed: production=${productionSources.files.size}, " +
                "tests=${testSources.files.size}",
        )
    }
}
