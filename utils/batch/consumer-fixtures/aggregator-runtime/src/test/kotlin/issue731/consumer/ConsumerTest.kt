package issue731.consumer

import io.bluetape4k.batch.jdbc.ExposedJdbcBatchJobRepository
import io.bluetape4k.batch.r2dbc.ExposedR2dbcBatchJobRepository
import io.bluetape4k.assertions.shouldBeEqualTo
import kotlin.test.Test

class ConsumerTest {
    @Test
    fun loadsAggregatorSurfaceAtRuntime() {
        compileProbe().removeSurrounding("\"") shouldBeEqualTo "io.bluetape4k.batch.core.BatchJob"
        ExposedJdbcBatchJobRepository::class.qualifiedName shouldBeEqualTo "io.bluetape4k.batch.jdbc.ExposedJdbcBatchJobRepository"
        ExposedR2dbcBatchJobRepository::class.qualifiedName shouldBeEqualTo "io.bluetape4k.batch.r2dbc.ExposedR2dbcBatchJobRepository"
    }
}
