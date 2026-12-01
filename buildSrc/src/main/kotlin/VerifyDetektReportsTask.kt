import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** Gradle script 객체를 캡처하지 않고 모든 subproject의 Detekt XML 보고서를 검증합니다. */
abstract class VerifyDetektReportsTask : DefaultTask() {
    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val reportDirectories: ConfigurableFileCollection

    @TaskAction
    fun verify() {
        val reports = reportDirectories.files
            .flatMap { directory ->
                directory.walkTopDown()
                    .filter { file -> file.isFile && file.extension == "xml" && file.length() > 0L }
                    .toList()
            }
        check(reports.isNotEmpty()) {
            "Detekt aggregate completed without any non-empty subproject XML report"
        }
    }
}
