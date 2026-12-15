package io.bluetape4k.exposed.mysql8.vector

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldContain
import org.jetbrains.exposed.v1.core.QueryBuilder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test

class MysqlVectorJdbcIntegrationTest {

    private object VectorRows : Table("mysql_vector_roundtrip") {
        val id = integer("id")
        val embedding = mysqlVector("embedding", 3)
        val optionalEmbedding = mysqlVector("optional_embedding", 3).nullable()

        override val primaryKey = PrimaryKey(id)
    }

    private val database: Database by lazy {
        val container = MysqlVectorTestFixture.container
        Database.connect(
            url = container.jdbcUrl,
            driver = container.driverClassName,
            user = container.username,
            password = container.password,
        )
    }

    @Test
    fun `MySQL 9 fixture reports a vector capable server`() {
        val version = transaction(database) {
            exec("SELECT VERSION()") { resultSet ->
                resultSet.next()
                resultSet.getString(1)
            }
        }.orEmpty()

        MysqlVectorTestFixture.writeCapabilityReport(version)
        version shouldContain "9."
    }

    @Test
    fun `fixed and nullable vectors round trip through JDBC`() {
        withVectorTable {
            val original = floatArrayOf(0.1f, 0.2f, 0.3f)
            transaction(database) {
                VectorRows.insert {
                    it[id] = 1
                    it[embedding] = original
                    it[optionalEmbedding] = null
                }
            }

            transaction(database) {
                val row = VectorRows.selectAll().single()
                row[VectorRows.embedding] shouldBeEqualTo original
                row[VectorRows.optionalEmbedding] shouldBeEqualTo null
            }

            val updated = floatArrayOf(0.4f, 0.5f, 0.6f)
            transaction(database) {
                VectorRows.update({ VectorRows.id eq 1 }) {
                    it[embedding] = updated
                }
            }

            transaction(database) {
                VectorRows.selectAll().single()[VectorRows.embedding] shouldBeEqualTo updated
            }
        }
    }

    @Test
    fun `native DDL and distance SQL preserve the MySQL contract`() {
        withVectorTable {
            transaction(database) {
                VectorRows.embedding.columnType.sqlType() shouldBeEqualTo "VECTOR(3)"

                val ddl = VectorRows.createStatement().joinToString("\n")
                ddl shouldContain "VECTOR(3)"

                val queryBuilder = QueryBuilder(prepared = true)
                VectorRows.embedding
                    .mysqlCosineDistance(floatArrayOf(0.1f, 0.2f, 0.3f))
                    .toQueryBuilder(queryBuilder)
                queryBuilder.toString() shouldContain "DISTANCE("
                queryBuilder.toString() shouldContain "'COSINE'"
            }
        }
    }

    @Test
    fun `dimension mismatch is rejected before JDBC execution`() {
        withVectorTable {
            assertFailsWith<IllegalArgumentException> {
                transaction(database) {
                    VectorRows.insert {
                        it[id] = 2
                        it[embedding] = floatArrayOf(1f, 2f)
                    }
                }
            }
        }
    }

    private fun withVectorTable(block: () -> Unit) {
        transaction(database) {
            runCatching { SchemaUtils.drop(VectorRows) }
            SchemaUtils.create(VectorRows)
        }
        try {
            block()
        } finally {
            transaction(database) {
                runCatching { SchemaUtils.drop(VectorRows) }
            }
        }
    }
}
