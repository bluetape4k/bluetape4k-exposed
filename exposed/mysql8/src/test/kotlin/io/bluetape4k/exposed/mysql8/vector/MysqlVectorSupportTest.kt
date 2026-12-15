package io.bluetape4k.exposed.mysql8.vector

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import org.jetbrains.exposed.v1.core.Table
import org.junit.jupiter.api.Test

class MysqlVectorSupportTest {

    private object Vectors : Table("mysql_vector_red") {
        val embedding = mysqlVector("embedding", 3)
    }

    private object UndefinedVectors : Table("mysql_vector_undefined") {
        val embedding = mysqlVector("embedding", null)
    }

    @Test
    fun `support is false without an active transaction`() {
        MysqlVectorSupport.isSupported().shouldBeFalse()
    }

    @Test
    fun `requireSupported fails without an active transaction`() {
        val exception = assertFailsWith<IllegalStateException> {
            MysqlVectorSupport.requireSupported()
        }

        exception.message.orEmpty().contains("transaction") shouldBeEqualTo true
    }

    @Test
    fun `table registration remains lazy outside transaction`() {
        Vectors.embedding.name shouldBeEqualTo "embedding"
    }

    @Test
    fun `undefined dimension registration remains lazy outside transaction`() {
        UndefinedVectors.embedding.name shouldBeEqualTo "embedding"
    }

    @Test
    fun `distance helper fails before rendering without transaction`() {
        assertFailsWith<IllegalStateException> {
            Vectors.embedding.mysqlCosineDistance(floatArrayOf(0f, 0f, 0f))
        }
    }
}
