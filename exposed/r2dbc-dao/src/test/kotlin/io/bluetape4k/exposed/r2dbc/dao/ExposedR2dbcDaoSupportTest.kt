package io.bluetape4k.exposed.r2dbc.dao

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.r2dbc.pool.ConnectionPool
import io.r2dbc.pool.ConnectionPoolConfiguration
import io.r2dbc.spi.IsolationLevel
import io.r2dbc.spi.ConnectionFactories
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.launch
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.insert
import org.jetbrains.exposed.v1.r2dbc.selectAll
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import org.junit.jupiter.api.Test
import java.util.UUID

@OptIn(ExperimentalR2dbcDaoApi::class)
class ExposedR2dbcDaoSupportTest {
    @Test
    fun `withTransaction은 결과를 반환하고 caller database를 재사용한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)

            support.withTransaction {
                SchemaUtils.create(SupportRows)
                SupportRows.insert { it[name] = "committed" }
                "committed"
            } shouldBeEqualTo "committed"

            support.database shouldBeSameInstanceAs database
            support.withTransaction { SupportRows.selectAll().count() } shouldBeEqualTo 1L
        }
    }

    @Test
    fun `withTransaction은 예외를 원래대로 전파하고 변경을 rollback한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)
            val expected = IllegalStateException("rollback")

            support.withTransaction { SchemaUtils.create(SupportRows) }

            val actual = assertFailsWith<IllegalStateException> {
                support.withTransaction {
                    SupportRows.insert { it[name] = "rolled-back" }
                    throw expected
                }
            }
            actual.message shouldBeEqualTo expected.message

            support.withTransaction { SupportRows.selectAll().count() } shouldBeEqualTo 0L
        }
    }

    @Test
    fun `withTransaction은 취소 시 rollback하고 caller database를 다시 사용할 수 있다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)
            support.withTransaction { SchemaUtils.create(SupportRows) }
            val entered = CompletableDeferred<Unit>()

            coroutineScope {
                val job = launch {
                    support.withTransaction {
                        SupportRows.insert { it[name] = "cancelled" }
                        entered.complete(Unit)
                        awaitCancellation()
                    }
                }

                entered.await()
                job.cancelAndJoin()
            }

            support.withTransaction { SupportRows.selectAll().count() } shouldBeEqualTo 0L
            support.withTransaction { SupportRows.insert { it[name] = "reused" } }
            support.withTransaction { SupportRows.selectAll().count() } shouldBeEqualTo 1L
        }
    }

    @Test
    fun `withTransaction은 caller-owned pool을 닫지 않고 후속 transaction에서 재사용한다`() = runSuspendIO {
        val url = h2Url()
        val pool = ConnectionPool(
            ConnectionPoolConfiguration.builder(ConnectionFactories.get(url))
                .maxSize(1)
                .build(),
        )
        val database = R2dbcDatabase.connect(
            pool,
            R2dbcDatabaseConfig.Builder().apply {
                setUrl(url)
                defaultMaxAttempts = 1
            },
        )

        try {
            val support = ExposedR2dbcDaoSupport(database)
            support.withTransaction {
                SchemaUtils.create(SupportRows)
                SupportRows.insert { it[name] = "pooled" }
            }

            pool.isDisposed.shouldBeFalse()
            support.withTransaction { SupportRows.selectAll().count() } shouldBeEqualTo 1L
            pool.isDisposed.shouldBeFalse()
        } finally {
            TransactionManager.closeAndUnregister(database)
            pool.dispose()
        }
    }

    @Test
    fun `withTransaction은 isolation과 readOnly 설정을 전달한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)

            support.withTransaction(
                transactionIsolation = IsolationLevel.READ_COMMITTED,
                readOnly = true,
            ) { readOnly }.shouldBeTrue()

            support.withTransaction(readOnly = false) { readOnly }.shouldBeFalse()
        }
    }

    @Test
    fun `withTransaction은 database의 defaultReadOnly를 기본값으로 상속한다`() = runSuspendIO {
        val url = h2Url()
        val database = R2dbcDatabase.connect(
            databaseConfig = R2dbcDatabaseConfig.Builder().apply {
                setUrl(url)
                defaultMaxAttempts = 1
                defaultReadOnly = true
            },
        )

        try {
            ExposedR2dbcDaoSupport(database)
                .withTransaction { readOnly }
                .shouldBeTrue()
        } finally {
            TransactionManager.closeAndUnregister(database)
        }
    }

    private suspend fun withH2Database(block: suspend (R2dbcDatabase) -> Unit) {
        val url = h2Url()
        val database = R2dbcDatabase.connect(
            databaseConfig = R2dbcDatabaseConfig.Builder().apply {
                setUrl(url)
                defaultMaxAttempts = 1
            },
        )
        try {
            block(database)
        } finally {
            TransactionManager.closeAndUnregister(database)
        }
    }

    private fun h2Url(): String =
        "r2dbc:h2:mem:///dao_support_${UUID.randomUUID().toString().replace("-", "")};DB_CLOSE_DELAY=-1;"

    private object SupportRows : LongIdTable("r2dbc_dao_support_rows") {
        val name = varchar("name", 100)
    }
}
