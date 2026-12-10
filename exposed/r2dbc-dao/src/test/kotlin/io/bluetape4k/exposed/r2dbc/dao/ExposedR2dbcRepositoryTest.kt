package io.bluetape4k.exposed.r2dbc.dao

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEmpty
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldBeNull
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.r2dbc.pool.ConnectionPool
import io.r2dbc.pool.ConnectionPoolConfiguration
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.R2dbcTransientException
import io.r2dbc.spi.Statement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.vendors.H2Dialect
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntity
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntityClass
import org.jetbrains.exposed.v1.dao.r2dbc.exceptions.EntityNotFoundException
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import org.junit.jupiter.api.Test
import org.reactivestreams.Publisher
import reactor.core.publisher.Flux

@OptIn(ExperimentalR2dbcDaoApi::class)
class ExposedR2dbcRepositoryTest {
    @Test
    fun `Entity repository는 생성 조회 Flow materialization count exists와 삭제를 제공한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)
            val repository = Repository()

            val materialized = support.withTransaction {
                SchemaUtils.create(RepositoryRows)
                val first = repository.newSuspend { name = "first" }
                val second = repository.newSuspend { name = "second" }
                val explicit = repository.newSuspend(42L) { name = "explicit" }

                repository.findById(first.id.value).shouldNotBeNull().name shouldBeEqualTo "first"
                repository.findByIdOrNull(first.id.value).shouldNotBeNull().name shouldBeEqualTo "first"
                explicit.id.value shouldBeEqualTo 42L
                repository.findByIdOrNull(404L).shouldBeNull()
                repository.findAll { RepositoryRows.name eq "first" }.toList().map { it.name } shouldBeEqualTo
                    listOf("first")
                repository.findAll { RepositoryRows.name eq "missing" }.toList().shouldBeEmpty()
                repository.findAll().toList().map { it.name } shouldBeEqualTo listOf("first", "second", "explicit")
                repository.count() shouldBeEqualTo 3L
                repository.count { RepositoryRows.name eq "first" } shouldBeEqualTo 1L
                repository.exists { RepositoryRows.name eq "first" }.shouldBeTrue()
                repository.existsById(first.id.value).shouldBeTrue()
                repository.existsById(404L).shouldBeFalse()

                repository.deleteById(second.id.value)
                repository.existsById(second.id.value).shouldBeFalse()
                repository.findAllAsList()
            }

            materialized.map { it.name } shouldBeEqualTo listOf("first", "explicit")
        }
    }

    @Test
    fun `Entity repository는 다중 ID 조회 update callback과 reload flush를 제공한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)
            val repository = Repository()

            val ids = support.withTransaction {
                SchemaUtils.create(RepositoryRows)
                val first = repository.newSuspend { name = "first" }
                val second = repository.newSuspend { name = "second" }
                val third = repository.newSuspend { name = "duplicate" }
                repository.newSuspend { name = "duplicate" }

                Triple(first.id.value, second.id.value, third.id.value)
            }

            support.withTransaction {
                val (firstId, secondId, thirdId) = ids

                repository.findByIds(listOf(firstId, 404L, firstId, thirdId))
                    .toList()
                    .map { it.id.value }.sorted() shouldBeEqualTo listOf(firstId, thirdId).sorted()
                repository.forIds(emptyList()).toList().shouldBeEmpty()

                repository.findByIdAndUpdate(firstId) { name = "updated" }
                    .shouldNotBeNull()
                    .name shouldBeEqualTo "updated"
                repository.findSingleByAndUpdate({ RepositoryRows.name eq "updated" }) {
                    name = "single-updated"
                }.shouldNotBeNull().name shouldBeEqualTo "single-updated"
                repository.findSingleByAndUpdate({ RepositoryRows.name eq "missing" }) {
                    name = "not-applied"
                }.shouldBeNull()
                repository.findSingleByAndUpdate({ RepositoryRows.name eq "duplicate" }) {
                    name = "not-applied"
                }.shouldBeNull()
                repository.findById(secondId).shouldNotBeNull().name shouldBeEqualTo "second"
            }

            support.withTransaction {
                val current = repository.findById(ids.first).shouldNotBeNull()
                current.name = "database-value"
            }

            support.withTransaction {
                val detached = repository.findById(ids.first).shouldNotBeNull()
                repository.reload(detached).shouldNotBeNull().name shouldBeEqualTo "database-value"

                val pending = repository.findById(ids.second).shouldNotBeNull()
                pending.name = "flushed"
                repository.reload(pending, flush = true).shouldNotBeNull().name shouldBeEqualTo "flushed"
            }

            support.withTransaction {
                repository.findAllAsList().map { it.name }.toSet() shouldBeEqualTo
                    setOf("database-value", "flushed", "duplicate")
                repository.count { RepositoryRows.name eq "duplicate" } shouldBeEqualTo 2L
            }
        }
    }

    @Test
    fun `Entity repository transaction 실패는 insert를 rollback하고 caller database를 재사용한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)
            val repository = Repository()
            val expected = IllegalStateException("repository rollback")

            support.withTransaction { SchemaUtils.create(RepositoryRows) }

            val actual = assertFailsWith<IllegalStateException> {
                support.withTransaction {
                    repository.newSuspend { name = "rolled-back" }
                    throw expected
                }
            }
            actual.message shouldBeEqualTo expected.message

            support.withTransaction {
                repository.findAllAsList().shouldBeEmpty()
                repository.newSuspend { name = "reused" }
            }
            support.withTransaction { repository.count() shouldBeEqualTo 1L }
        }
    }

    @Test
    fun `Entity repository transient 실패는 중복 insert 없이 transaction을 재시도한다`() = runSuspendIO {
        val url = "r2dbc:h2:mem:///repository_retry_${UUID.randomUUID().toString().replace("-", "")};" +
            "DB_CLOSE_DELAY=-1;"
        val remainingFailures = AtomicInteger(0)
        val pool = ConnectionPool(
            ConnectionPoolConfiguration.builder(ConnectionFactories.get(url))
                .maxSize(1)
                .build(),
        )
        val database = R2dbcDatabase.connect(
            transientFailingConnectionFactory(pool, remainingFailures),
            R2dbcDatabaseConfig.Builder().apply {
                setUrl(url)
                explicitDialect = H2Dialect()
                defaultMaxAttempts = 2
            },
        )

        try {
            val support = ExposedR2dbcDaoSupport(database)
            val repository = Repository()
            support.withTransaction { SchemaUtils.create(RepositoryRows) }
            remainingFailures.set(1)

            val created = support.withTransaction {
                repository.newSuspend { name = "retry-once" }
            }

            created.name shouldBeEqualTo "retry-once"
            support.withTransaction {
                repository.count() shouldBeEqualTo 1L
                repository.findAllAsList().single().id shouldBeEqualTo created.id
            }
            pool.isDisposed.shouldBeFalse()
        } finally {
            TransactionManager.closeAndUnregister(database)
            pool.dispose()
        }
    }

    @Test
    fun `Entity repository는 새 transaction의 attach force와 change tracking을 위임한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)
            val repository = Repository()

            val detached = support.withTransaction {
                SchemaUtils.create(RepositoryRows)
                repository.newSuspend { name = "before" }
            }

            support.withTransaction {
                val dirty = RepositoryEntity.findById(detached.id).shouldNotBeNull()
                dirty.name = "discarded"

                repository.attach(detached, force = true)
                repository.save(detached) shouldBeSameInstanceAs detached
                detached.name = "after"
            }

            support.withTransaction {
                repository.findByIdOrNull(detached.id.value).shouldNotBeNull().name shouldBeEqualTo "after"
                repository.delete(detached)
                repository.existsById(detached.id.value).shouldBeFalse()
            }
        }
    }

    @Test
    fun `Entity repository attach는 dirty conflict와 삭제된 entity 오류를 전달한다`() = runSuspendIO {
        withH2Database { database ->
            val support = ExposedR2dbcDaoSupport(database)
            val repository = Repository()

            val detached = support.withTransaction {
                SchemaUtils.create(RepositoryRows)
                repository.newSuspend { name = "persisted" }
            }

            assertFailsWith<IllegalStateException> {
                support.withTransaction {
                    RepositoryEntity.findById(detached.id).shouldNotBeNull().name = "dirty"
                    repository.attach(detached)
                }
            }

            support.withTransaction {
                repository.findByIdOrNull(detached.id.value).shouldNotBeNull().name shouldBeEqualTo "persisted"
                repository.deleteById(detached.id.value)
            }

            assertFailsWith<EntityNotFoundException> {
                support.withTransaction { repository.attach(detached) }
            }
        }
    }

    private fun transientFailingConnectionFactory(
        delegate: ConnectionFactory,
        remainingFailures: AtomicInteger,
    ): ConnectionFactory = object : ConnectionFactory {
        override fun getMetadata() = delegate.metadata

        override fun create(): Publisher<out Connection> = Flux.from(delegate.create()).map { connection ->
            proxy(connection) { method, args ->
                if (method.name != "createStatement") {
                    return@proxy invoke(connection, method, args)
                }

                val statement = invoke(connection, method, args) as Statement
                proxy(statement) { statementMethod, statementArgs ->
                    if (statementMethod.name != "execute") {
                        return@proxy invoke(statement, statementMethod, statementArgs)
                    }

                    @Suppress("UNCHECKED_CAST")
                    val publisher = invoke(statement, statementMethod, statementArgs) as Publisher<Any>
                    val shouldFail = remainingFailures.getAndUpdate { current ->
                        if (current > 0) current - 1 else current
                    } > 0
                    if (shouldFail) {
                        Flux.error<Any>(object : R2dbcTransientException("transient repository failure") {})
                    } else {
                        Flux.from(publisher)
                    }
                }
            }
        }
    }

    private inline fun <reified T : Any> proxy(
        target: T,
        crossinline handler: (Method, Array<out Any?>?) -> Any?,
    ): T =
        Proxy.newProxyInstance(target.javaClass.classLoader, arrayOf(T::class.java)) { _, method, args ->
            handler(method, args)
        } as T

    private fun invoke(target: Any, method: Method, args: Array<out Any?>?): Any? = try {
        method.invoke(target, *args.orEmpty())
    } catch (cause: InvocationTargetException) {
        throw cause.targetException
    }

    private suspend fun withH2Database(block: suspend (R2dbcDatabase) -> Unit) {
        val url = "r2dbc:h2:mem:///repository_${UUID.randomUUID().toString().replace("-", "")};" +
            "DB_CLOSE_DELAY=-1;"
        val database = R2dbcDatabase.connect(
            databaseConfig = R2dbcDatabaseConfig.Builder().apply {
                setUrl(url)
                explicitDialect = H2Dialect()
                defaultMaxAttempts = 1
            },
        )
        try {
            block(database)
        } finally {
            TransactionManager.closeAndUnregister(database)
        }
    }

    private object RepositoryRows : LongIdTable("r2dbc_repository_rows") {
        val name = varchar("name", 100)
    }

    class RepositoryEntity(id: EntityID<Long>) : LongEntity(id) {
        companion object : LongEntityClass<RepositoryEntity>(RepositoryRows)

        var name by RepositoryRows.name
    }

    private class Repository(
        override val entityClass: LongEntityClass<RepositoryEntity> = RepositoryEntity,
    ) : ExposedR2dbcRepository<RepositoryEntity, Long>
}
