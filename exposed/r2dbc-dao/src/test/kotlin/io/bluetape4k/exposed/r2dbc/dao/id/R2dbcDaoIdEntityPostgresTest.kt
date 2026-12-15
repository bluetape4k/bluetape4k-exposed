@file:OptIn(
    org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class,
    kotlin.uuid.ExperimentalUuidApi::class,
)

package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeGreaterThan
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.exposed.r2dbc.tests.Containers
import io.bluetape4k.exposed.r2dbc.tests.TestDB
import io.bluetape4k.junit5.coroutines.runSuspendIO
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** PostgreSQL R2DBC에서 동일한 ID wrapper contract를 검증합니다. */
class R2dbcDaoIdEntityPostgresTest {
    @Test
    // 모든 ID 전략과 관계·삭제 lifecycle을 하나의 PostgreSQL transaction에서 함께 검증합니다.
    @Suppress("LongMethod")
    @EnabledIfEnvironmentVariable(named = "EXPOSED_TEST_DB", matches = "POSTGRESQL")
    fun `PostgreSQL R2DBC ID 전략과 관계·삭제 계약을 검증한다`() = runSuspendIO {
        Containers.Postgres
        val previousDatabase = TestDB.POSTGRESQL.db
        val database = TestDB.POSTGRESQL.connect()

        try {
            suspendTransaction(database) {
                dropTables()
                SchemaUtils.create(
                    R2dbcDaoIdEntityContractTest.KotlinUuidRows,
                    R2dbcDaoIdEntityContractTest.JavaUuidRows,
                    R2dbcDaoIdEntityContractTest.Base62Rows,
                    R2dbcDaoIdEntityContractTest.UlidRows,
                    R2dbcDaoIdEntityContractTest.KsuidRows,
                    R2dbcDaoIdEntityContractTest.KsuidMillisRows,
                    R2dbcDaoIdEntityContractTest.SnowflakeRows,
                    R2dbcDaoIdEntityContractTest.RelationshipParents,
                    R2dbcDaoIdEntityContractTest.RelationshipChildren,
                )

                val kotlinUuid = R2dbcDaoIdEntityContractTest.KotlinUuidRow.newSuspend { name = "postgres-kotlin" }
                val javaUuid = R2dbcDaoIdEntityContractTest.JavaUuidRow.newSuspend { name = "postgres-java" }
                val base62 = R2dbcDaoIdEntityContractTest.Base62Row.newSuspend { name = "postgres-base62" }
                val ulid = R2dbcDaoIdEntityContractTest.UlidRow.newSuspend { name = "postgres-ulid" }
                val ksuid = R2dbcDaoIdEntityContractTest.KsuidRow.newSuspend { name = "postgres-ksuid" }
                val ksuidMillis = R2dbcDaoIdEntityContractTest.KsuidMillisRow.newSuspend {
                    name = "postgres-ksuid-millis"
                }
                val snowflake = R2dbcDaoIdEntityContractTest.SnowflakeRow.newSuspend {
                    name = "postgres-snowflake"
                }

                R2dbcDaoIdEntityContractTest.KotlinUuidRow
                    .forIds(listOf(kotlinUuid.id.value))
                    .toList()
                    .single()
                    .name shouldBeEqualTo "postgres-kotlin"
                R2dbcDaoIdEntityContractTest.JavaUuidRow.findById(javaUuid.id)
                    .shouldNotBeNull()
                    .name shouldBeEqualTo "postgres-java"
                R2dbcDaoIdEntityContractTest.Base62Row.findById(base62.id)
                    .shouldNotBeNull()
                    .name shouldBeEqualTo "postgres-base62"
                R2dbcDaoIdEntityContractTest.UlidRow.findById(ulid.id)
                    .shouldNotBeNull()
                    .name shouldBeEqualTo "postgres-ulid"
                R2dbcDaoIdEntityContractTest.KsuidRow.findById(ksuid.id)
                    .shouldNotBeNull()
                    .name shouldBeEqualTo "postgres-ksuid"
                R2dbcDaoIdEntityContractTest.KsuidMillisRow.findById(ksuidMillis.id)
                    .shouldNotBeNull()
                    .name shouldBeEqualTo "postgres-ksuid-millis"
                R2dbcDaoIdEntityContractTest.SnowflakeRow.findById(snowflake.id)
                    .shouldNotBeNull()
                    .name shouldBeEqualTo "postgres-snowflake"
                snowflake.id.value shouldBeGreaterThan 0L

                val parent = R2dbcDaoIdEntityContractTest.RelationshipParent.newSuspend {
                    name = "postgres-parent"
                }
                R2dbcDaoIdEntityContractTest.RelationshipChild.newSuspend {
                    name = "postgres-child"
                    this.parent.set(parent)
                }
                parent.children.toList().map { it.name } shouldBeEqualTo listOf("postgres-child")

                base62.delete()
                R2dbcDaoIdEntityContractTest.Base62Row.findById(base62.id) shouldBeEqualTo null
            }
        } finally {
            try {
                suspendTransaction(database) { dropTables() }
            } finally {
                TestDB.POSTGRESQL.db = previousDatabase
                TransactionManager.closeAndUnregister(database)
            }
        }
    }

    private suspend fun org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction.dropTables() {
        SchemaUtils.drop(
            R2dbcDaoIdEntityContractTest.RelationshipChildren,
            R2dbcDaoIdEntityContractTest.RelationshipParents,
            R2dbcDaoIdEntityContractTest.SnowflakeRows,
            R2dbcDaoIdEntityContractTest.KsuidMillisRows,
            R2dbcDaoIdEntityContractTest.KsuidRows,
            R2dbcDaoIdEntityContractTest.UlidRows,
            R2dbcDaoIdEntityContractTest.Base62Rows,
            R2dbcDaoIdEntityContractTest.JavaUuidRows,
            R2dbcDaoIdEntityContractTest.KotlinUuidRows,
        )
    }
}
