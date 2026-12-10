import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BuildSrcAssertionPolicyTest {
    @Test
    fun `current buildSrc tests stay within the documented bootstrap assertion policy`() {
        val projectDirectory = findBuildSrcRoot()
        val sourceRoot = File(projectDirectory, "src/test/kotlin")

        val violations = findBuildSrcAssertionPolicyViolations(
            sourceRoot = sourceRoot,
            projectDirectory = projectDirectory,
        )

        assertEquals(emptyList(), violations, violations.joinToString("\n"))
        assertTrue(File(projectDirectory, "ASSERTION_POLICY.md").isFile)
    }

    @Test
    fun `non-approved assertion imports are rejected with a relative location`() {
        val projectDirectory = createTempDirectory("buildsrc-assertion-policy").toFile()
        val sourceRoot = File(projectDirectory, "src/test/kotlin").apply { mkdirs() }
        File(sourceRoot, "ForbiddenAssertionsTest.kt").writeText(
            """
            import kotlin.test.assertEquals
            import org.junit.jupiter.api.Assertions.assertTrue
            import io.bluetape4k.assertions.shouldBeEqualTo
            """.trimIndent(),
        )

        val violations = findBuildSrcAssertionPolicyViolations(
            sourceRoot = sourceRoot,
            projectDirectory = projectDirectory,
        )

        assertEquals(2, violations.size)
        assertContains(violations[0], "ForbiddenAssertionsTest.kt:2")
        assertContains(violations[1], "ForbiddenAssertionsTest.kt:3")
        projectDirectory.deleteRecursively()
    }

    @Test
    fun `buildSrc dependency boundary does not declare published assertion artifacts`() {
        val buildScript = File(findBuildSrcRoot(), "build.gradle.kts").readText()

        assertTrue("testImplementation(kotlin(\"test\"))" in buildScript)
        assertTrue("bluetape4k-assertions" !in buildScript)
        assertTrue("bt4k.bluetape4k.assertions" !in buildScript)
    }

    private fun findBuildSrcRoot(): File {
        val start = File(System.getProperty("user.dir")).canonicalFile
        return generateSequence(start) { it.parentFile }
            .first { candidate ->
                File(candidate, "build.gradle.kts").isFile &&
                    File(candidate, "src/main/kotlin").isDirectory &&
                    File(candidate, "src/test/kotlin").isDirectory
            }
    }
}
