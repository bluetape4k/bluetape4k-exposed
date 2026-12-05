package issue731.consumer

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import kotlin.test.Test

class ConsumerTest {
    @Test
    fun runsWithoutJackson() {
        runtimeProbe() shouldBeEqualTo "without-jackson"
    }

    @Test
    fun keepsOptionalAndBackendDependenciesOffRuntimeClasspath() {
        listOf(
            "tools.jackson.databind.json.JsonMapper",
            "com.fasterxml.jackson.databind.ObjectMapper",
            "org.jetbrains.exposed.sql.Database",
            "io.r2dbc.spi.ConnectionFactory",
        ).forEach { className ->
            assertFailsWith<ClassNotFoundException> { Class.forName(className) }
        }
    }
}
