package io.bluetape4k.exposed.r2dbc.dao

import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.junit5.coroutines.runSuspendIO
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.vendors.H2Dialect
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntity
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntityClass
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import org.junit.jupiter.api.Test
import java.util.UUID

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

                repository.findById(first.id.value).shouldNotBeNull().name shouldBeEqualTo "first"
                repository.findByIdOrNull(first.id.value).shouldNotBeNull().name shouldBeEqualTo "first"
                repository.findAll { RepositoryRows.name eq "first" }.toList().map { it.name } shouldBeEqualTo
                    listOf("first")
                repository.findAll().toList().map { it.name } shouldBeEqualTo listOf("first", "second")
                repository.count() shouldBeEqualTo 2L
                repository.count { RepositoryRows.name eq "first" } shouldBeEqualTo 1L
                repository.exists { RepositoryRows.name eq "first" }.shouldBeTrue()
                repository.existsById(first.id.value).shouldBeTrue()

                repository.deleteById(second.id.value)
                repository.existsById(second.id.value).shouldBeFalse()
                repository.findAllAsList()
            }

            materialized.map { it.name } shouldBeEqualTo listOf("first")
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
