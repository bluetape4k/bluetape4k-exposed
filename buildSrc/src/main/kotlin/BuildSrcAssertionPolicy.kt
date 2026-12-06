import java.io.File
import java.nio.file.Files

private val approvedBuildSrcAssertionImports = setOf(
    "kotlin.test.Test",
    "kotlin.test.assertContains",
    "kotlin.test.assertEquals",
    "kotlin.test.assertFailsWith",
    "kotlin.test.assertFalse",
    "kotlin.test.assertNotNull",
    "kotlin.test.assertTrue",
)

private val forbiddenBuildSrcAssertionImportPrefixes = listOf(
    "io.bluetape4k.assertions.",
    "io.bluetape4k.junit5.assertions.",
    "org.assertj.",
    "org.kluent.",
    "org.junit.jupiter.api.Assertions",
    "org.junit.jupiter.api.assertThrows",
)

/**
 * buildSrc bootstrap 테스트가 허용된 kotlin.test assertion 집합만 사용하는지 검증합니다.
 *
 * buildSrc는 독립 Gradle build이므로 published bluetape4k assertion artifact를
 * 의존성으로 추가하지 않습니다. 이 경계는 별도 Gradle task에서 fail-closed로
 * 검증하여 bootstrap 테스트가 다른 assertion 체계로 조용히 확장되지 않도록 합니다.
 */
fun findBuildSrcAssertionPolicyViolations(
    sourceRoot: File,
    projectDirectory: File,
): List<String> {
    val projectPath = projectDirectory.toPath().toRealPath()
    val rootPath = sourceRoot.toPath().toAbsolutePath().normalize()
    check(Files.isDirectory(rootPath)) { "Missing buildSrc Kotlin source root: $sourceRoot" }
    check(!Files.isSymbolicLink(rootPath)) { "buildSrc Kotlin source root must not be a symlink: $sourceRoot" }
    val realRoot = rootPath.toRealPath()
    check(realRoot.startsWith(projectPath)) {
        "buildSrc Kotlin source root must stay inside project directory: $sourceRoot"
    }

    return Files.walk(rootPath).use { paths ->
        val allPaths = paths.toList()
        check(allPaths.none { path -> Files.isSymbolicLink(path) }) {
            "Symlink path is forbidden below buildSrc Kotlin source root: $sourceRoot"
        }
        allPaths
            .filter { path ->
                Files.isRegularFile(path) &&
                    path.toRealPath().startsWith(realRoot) &&
                    path.fileName.toString().endsWith(".kt")
            }
            .flatMap { file ->
                var tripleQuotedStringOpen = false
                file.toFile().readLines().mapIndexedNotNull { index, line ->
                    var code = line
                    if (tripleQuotedStringOpen) {
                        val closingQuote = code.indexOf("\"\"\"")
                        if (closingQuote < 0) return@mapIndexedNotNull null
                        tripleQuotedStringOpen = false
                        code = code.substring(closingQuote + 3)
                    }
                    val openingQuote = code.indexOf("\"\"\"")
                    if (openingQuote >= 0) {
                        val closingQuote = code.indexOf("\"\"\"", openingQuote + 3)
                        if (closingQuote < 0) {
                            tripleQuotedStringOpen = true
                            code = code.substring(0, openingQuote)
                        } else {
                            code = code.removeRange(openingQuote, closingQuote + 3)
                        }
                    }
                    val imported = parseImport(code) ?: return@mapIndexedNotNull null
                    if (isForbiddenAssertionImport(imported)) {
                        "${file.toFile().relativeTo(projectDirectory)}:${index + 1}: ${code.trim()}"
                    } else {
                        null
                    }
                }
            }
    }
}

private fun parseImport(line: String): String? {
    val importLine = line.trim()
    if (!importLine.startsWith("import ")) return null

    return importLine
        .removePrefix("import")
        .trim()
        .replace(Regex("\\s+as\\s+[A-Za-z_][A-Za-z0-9_]*\\s*$"), "")
        .replace("`", "")
}

private fun isForbiddenAssertionImport(imported: String): Boolean {
    if (imported.startsWith("kotlin.test.")) {
        return imported !in approvedBuildSrcAssertionImports
    }
    return forbiddenBuildSrcAssertionImportPrefixes.any(imported::startsWith)
}
