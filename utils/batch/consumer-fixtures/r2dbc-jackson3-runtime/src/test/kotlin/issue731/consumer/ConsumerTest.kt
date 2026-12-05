package issue731.consumer

import io.bluetape4k.assertions.shouldHaveSize
import kotlin.test.Test

class ConsumerTest {
    @Test
    fun loadsR2dbcJackson3RuntimeSurface() {
        compileProbe() shouldHaveSize 2
    }
}
