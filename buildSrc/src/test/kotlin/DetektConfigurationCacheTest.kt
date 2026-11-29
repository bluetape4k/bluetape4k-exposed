import org.gradle.testkit.runner.GradleRunner
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class DetektConfigurationCacheTest {
    @Test
    fun `detekt aggregate stores and reuses configuration cache`() {
        assertConfigurationCacheContract("detekt", ":detekt")
    }

    @Test
    fun `example detekt aggregate stores and reuses configuration cache`() {
        assertConfigurationCacheContract("exampleDetekt", ":exampleDetekt")
    }

    private fun assertConfigurationCacheContract(taskName: String, taskPath: String) {
        val repositoryRoot = findRepositoryRoot()
        val projectCacheDirectory = createTempDirectory("$taskName-gradle-cache").toFile()
        val arguments = listOf(
            "--configuration-cache",
            "--configuration-cache-problems=fail",
            "--console=plain",
            "--rerun-tasks",
            "-Dplatform.random.idempotence.check.rate=0",
            "--project-cache-dir",
            projectCacheDirectory.absolutePath,
            taskName,
        )

        try {
            val firstRun = runGradle(repositoryRoot, arguments)
            assertContains(firstRun.output, "Configuration cache entry stored")
            assertContains(firstRun.output, "BUILD SUCCESSFUL")
            assertContains(firstRun.output, "Task $taskPath")
            assertFalse(firstRun.output.contains("Task $taskPath UP-TO-DATE"))

            val secondRun = runGradle(repositoryRoot, arguments)
            assertContains(secondRun.output, "Reusing configuration cache")
            assertContains(secondRun.output, "BUILD SUCCESSFUL")
            assertContains(secondRun.output, "Task $taskPath")
            assertFalse(secondRun.output.contains("Task $taskPath UP-TO-DATE"))

            val noCacheRun = runGradle(
                repositoryRoot,
                listOf(
                    "--no-configuration-cache",
                    "--configuration-cache-problems=fail",
                    "--console=plain",
                    "--rerun-tasks",
                    "-Dplatform.random.idempotence.check.rate=0",
                    "--project-cache-dir",
                    projectCacheDirectory.absolutePath,
                    taskName,
                ),
            )
            assertContains(noCacheRun.output, "BUILD SUCCESSFUL")
            assertContains(noCacheRun.output, "Task $taskPath")
            assertFalse(noCacheRun.output.contains("Task $taskPath UP-TO-DATE"))
        } finally {
            projectCacheDirectory.deleteRecursively()
        }
    }

    private fun runGradle(repositoryRoot: File, arguments: List<String>) =
        GradleRunner.create()
            .withProjectDir(repositoryRoot)
            .withArguments(arguments)
            .build()

    private fun findRepositoryRoot(): File {
        val start = File(System.getProperty("user.dir")).canonicalFile
        return generateSequence(start) { it.parentFile }
            .first { candidate ->
                File(candidate, "settings.gradle.kts").isFile &&
                    File(candidate, "buildSrc").isDirectory
            }
    }
}
