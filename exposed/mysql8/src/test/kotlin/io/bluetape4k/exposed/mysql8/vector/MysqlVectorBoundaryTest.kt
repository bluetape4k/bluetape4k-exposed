package io.bluetape4k.exposed.mysql8.vector

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeFalse
import io.mockk.every
import io.mockk.mockk
import org.jetbrains.exposed.v1.core.DatabaseApi
import org.jetbrains.exposed.v1.core.InternalApi
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.Transaction
import org.jetbrains.exposed.v1.core.vendors.DatabaseDialect
import org.jetbrains.exposed.v1.core.transactions.withThreadLocalTransaction
import org.junit.jupiter.api.Test

@OptIn(InternalApi::class)
class MysqlVectorBoundaryTest {

    private object Vectors : Table("mysql_vector_boundary") {
        val embedding = mysqlVector("embedding", 3)
    }

    @Test
    fun `support is false and vector SQL is rejected in non MySQL transaction`() {
        val transaction = mockk<Transaction>()
        val database = mockk<DatabaseApi>()
        val nonMysqlDialect = mockk<DatabaseDialect>()
        every { transaction.db } returns database
        every { transaction.transactionId } returns "non-mysql-test"
        every { database.dialect } returns nonMysqlDialect

        withThreadLocalTransaction(transaction) {
            MysqlVectorSupport.isSupported().shouldBeFalse()

            assertFailsWith<IllegalStateException> {
                MysqlVectorSupport.requireSupported()
            }
            assertFailsWith<IllegalStateException> {
                Vectors.embedding.columnType.sqlType()
            }
        }
    }

    @Test
    fun `dimension one is rejected before SQL rendering`() {
        assertFailsWith<IllegalArgumentException> {
            MysqlVectorColumnType(1)
        }
    }
}
