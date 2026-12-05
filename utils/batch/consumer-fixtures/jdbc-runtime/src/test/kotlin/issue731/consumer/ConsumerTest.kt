package issue731.consumer

import io.bluetape4k.assertions.shouldHaveSize
import kotlin.test.Test

class ConsumerTest {
    @Test
    fun loadsJdbcRuntimeSurface() {
        compileProbe() shouldHaveSize 2
    }
}
