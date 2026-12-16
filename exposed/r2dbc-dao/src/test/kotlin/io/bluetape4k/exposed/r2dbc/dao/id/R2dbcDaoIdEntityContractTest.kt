@file:OptIn(
    org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class,
    kotlin.uuid.ExperimentalUuidApi::class,
)

package io.bluetape4k.exposed.r2dbc.dao.id

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeGreaterThan
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.exposed.core.dao.id.KotlinUuidTable
import io.bluetape4k.exposed.core.dao.id.KsuidMillisTable
import io.bluetape4k.exposed.core.dao.id.KsuidTable
import io.bluetape4k.exposed.core.dao.id.SnowflakeIdTable
import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDBase62Table
import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDBase62TableMySql
import io.bluetape4k.exposed.core.dao.id.TimebasedUUIDTable
import io.bluetape4k.exposed.core.dao.id.UlidTable
import io.bluetape4k.junit5.coroutines.runSuspendIO
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction
import org.junit.jupiter.api.Test
import java.util.UUID

class R2dbcDaoIdEntityContractTest {
    @Test
    fun `ID 전략별 EntityClass가 H2 R2DBC에서 create find delete를 제공한다`() = runSuspendIO {
        withH2Database { database ->
            suspendTransaction(database) {
                SchemaUtils.create(
                    KotlinUuidRows,
                    JavaUuidRows,
                    Base62Rows,
                    UlidRows,
                    KsuidRows,
                    KsuidMillisRows,
                    SnowflakeRows,
                )

                val kotlinUuid = KotlinUuidRow.newSuspend { name = "kotlin" }
                val javaUuid = JavaUuidRow.newSuspend { name = "java" }
                val base62 = Base62Row.newSuspend { name = "base62" }
                val ulid = UlidRow.newSuspend { name = "ulid" }
                val ksuid = KsuidRow.newSuspend { name = "ksuid" }
                val ksuidMillis = KsuidMillisRow.newSuspend { name = "ksuid-millis" }
                val snowflake = SnowflakeRow.newSuspend { name = "snowflake" }

                KotlinUuidRow.findById(kotlinUuid.id).shouldNotBeNull().name shouldBeEqualTo "kotlin"
                JavaUuidRow.findById(javaUuid.id).shouldNotBeNull().name shouldBeEqualTo "java"
                Base62Row.findById(base62.id).shouldNotBeNull().name shouldBeEqualTo "base62"
                UlidRow.findById(ulid.id).shouldNotBeNull().name shouldBeEqualTo "ulid"
                KsuidRow.findById(ksuid.id).shouldNotBeNull().name shouldBeEqualTo "ksuid"
                KsuidMillisRow.findById(ksuidMillis.id).shouldNotBeNull().name shouldBeEqualTo "ksuid-millis"
                SnowflakeRow.findById(snowflake.id).shouldNotBeNull().name shouldBeEqualTo "snowflake"

                listOf(ulid.id.value, ksuid.id.value, ksuidMillis.id.value).forEach {
                    it.length shouldBeGreaterThan 20
                }
                snowflake.id.value shouldBeGreaterThan 0L
                base62.delete()
                Base62Row.findById(base62.id) shouldBeEqualTo null
            }
        }
    }

    @Test
    fun `Kotlin UUID와 Java UUID wrapper는 서로 다른 EntityID ABI를 유지한다`() {
        KotlinUuidRow.table shouldBeSameInstanceAs KotlinUuidRows
        JavaUuidRow.table shouldBeSameInstanceAs JavaUuidRows
        KotlinUuidRow::class.java.simpleName shouldBeEqualTo "KotlinUuidRow"
        JavaUuidRow::class.java.simpleName shouldBeEqualTo "JavaUuidRow"
    }

    @Test
    fun `Kotlin UUID Entity 관계 Flow는 transaction 안에서 수집된다`() = runSuspendIO {
        withH2Database { database ->
            suspendTransaction(database) {
                SchemaUtils.create(RelationshipParents, RelationshipChildren)
                val parent = RelationshipParent.newSuspend { name = "parent" }
                RelationshipChild.newSuspend {
                    name = "child"
                    this.parent.set(parent)
                }

                parent.children.toList().map { it.name } shouldBeEqualTo listOf("child")
            }
        }
    }

    @Test
    fun `ID별 forIds count와 삭제 후 cache 재조회 경계를 유지한다`() = runSuspendIO {
        withH2Database { database ->
            suspendTransaction(database) {
                SchemaUtils.create(Base62Rows, UlidRows)
                val base62 = Base62Row.newSuspend { name = "base62-query" }
                val ulid = UlidRow.newSuspend { name = "ulid-query" }

                Base62Row.forIds(listOf(base62.id.value, base62.id.value, "missing"))
                    .toList()
                    .map { it.id.value } shouldBeEqualTo listOf(base62.id.value)
                UlidRow.forIds(listOf(ulid.id.value)).toList().single().name shouldBeEqualTo "ulid-query"
                Base62Row.forIds(emptyList()).empty().shouldBeTrue()
                Base62Row.count() shouldBeEqualTo 1L

                base62.delete()
                Base62Row.findById(base62.id) shouldBeEqualTo null
                Base62Row.count() shouldBeEqualTo 0L
            }
        }
    }

    /**
     * `newSuspend`의 transaction flush와 rollback을 upstream R2DBC DAO에 위임하고,
     * JDBC `new`의 flush 동작을 wrapper가 재구현하지 않는지 확인합니다.
     */
    @Test
    fun `newSuspend rollback 후 동일 database에서 ID 생성과 조회를 재사용한다`() = runSuspendIO {
        withH2Database { database ->
            suspendTransaction(database) { SchemaUtils.create(SnowflakeRows) }
            val expected = IllegalStateException("r2dbc id rollback")

            val actual = assertFailsWith<IllegalStateException> {
                suspendTransaction(database) {
                    SnowflakeRow.newSuspend { name = "rolled-back" }
                    throw expected
                }
            }
            actual.message shouldBeEqualTo expected.message

            suspendTransaction(database) {
                SnowflakeRow.count() shouldBeEqualTo 0L
                val recovered = SnowflakeRow.newSuspend { name = "recovered" }
                SnowflakeRow.findById(recovered.id).shouldNotBeNull().name shouldBeEqualTo "recovered"
            }
        }
    }

    @Test
    fun `MySQL Base62 wrapper는 전용 Table 타입과만 컴파일된다`() {
        MySqlBase62Row.table shouldBeSameInstanceAs MySqlBase62Rows
    }

    private suspend fun withH2Database(block: suspend (R2dbcDatabase) -> Unit) {
        val database = R2dbcDatabase.connect(
            databaseConfig = R2dbcDatabaseConfig.Builder().apply {
                setUrl("r2dbc:h2:mem:///r2dbc_dao_id_red_${UUID.randomUUID()};DB_CLOSE_DELAY=-1;")
                defaultMaxAttempts = 1
            },
        )
        try {
            block(database)
        } finally {
            TransactionManager.closeAndUnregister(database)
        }
    }

    object KotlinUuidRows : KotlinUuidTable("r2dbc_dao_kotlin_uuid") {
        val name = varchar("name", 40)
    }

    class KotlinUuidRow(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
        companion object : KotlinUuidEntityClass<KotlinUuidRow>(KotlinUuidRows)

        var name by KotlinUuidRows.name
    }

    object JavaUuidRows : TimebasedUUIDTable("r2dbc_dao_java_uuid") {
        val name = varchar("name", 40)
    }

    class JavaUuidRow(id: JavaUuidEntityID) : JavaUuidEntity(id) {
        companion object : JavaUuidEntityClass<JavaUuidRow>(JavaUuidRows)

        var name by JavaUuidRows.name
    }

    object Base62Rows : TimebasedUUIDBase62Table("r2dbc_dao_base62") {
        val name = varchar("name", 40)
    }

    class Base62Row(id: TimebasedUUIDBase62EntityID) : TimebasedUUIDBase62Entity(id) {
        companion object : TimebasedUUIDBase62EntityClass<Base62Row>(Base62Rows)

        var name by Base62Rows.name
    }

    object MySqlBase62Rows : TimebasedUUIDBase62TableMySql("r2dbc_dao_base62_mysql")

    class MySqlBase62Row(id: TimebasedUUIDBase62EntityID) : TimebasedUUIDBase62EntityMySql(id) {
        companion object : TimebasedUUIDBase62EntityClassMySql<MySqlBase62Row>(MySqlBase62Rows)
    }

    object UlidRows : UlidTable("r2dbc_dao_ulid") {
        val name = varchar("name", 40)
    }

    class UlidRow(id: UlidEntityID) : UlidEntity(id) {
        companion object : UlidEntityClass<UlidRow>(UlidRows)

        var name by UlidRows.name
    }

    object KsuidRows : KsuidTable("r2dbc_dao_ksuid") {
        val name = varchar("name", 40)
    }

    class KsuidRow(id: KsuidEntityID) : KsuidEntity(id) {
        companion object : KsuidEntityClass<KsuidRow>(KsuidRows)

        var name by KsuidRows.name
    }

    object KsuidMillisRows : KsuidMillisTable("r2dbc_dao_ksuid_millis") {
        val name = varchar("name", 40)
    }

    class KsuidMillisRow(id: KsuidMillisEntityID) : KsuidMillisEntity(id) {
        companion object : KsuidMillisEntityClass<KsuidMillisRow>(KsuidMillisRows)

        var name by KsuidMillisRows.name
    }

    object SnowflakeRows : SnowflakeIdTable("r2dbc_dao_snowflake") {
        val name = varchar("name", 40)
    }

    class SnowflakeRow(id: SnowflakeIdEntityID) : SnowflakeIdEntity(id) {
        companion object : SnowflakeIdEntityClass<SnowflakeRow>(SnowflakeRows)

        var name by SnowflakeRows.name
    }

    object RelationshipParents : KotlinUuidTable("r2dbc_dao_id_parents") {
        val name = varchar("name", 40)
    }

    object RelationshipChildren : KotlinUuidTable("r2dbc_dao_id_children") {
        val parent = reference("parent_id", RelationshipParents)
        val name = varchar("name", 40)
    }

    class RelationshipParent(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
        companion object : KotlinUuidEntityClass<RelationshipParent>(RelationshipParents)

        var name by RelationshipParents.name
        val children by RelationshipChild referrersOn RelationshipChildren.parent
    }

    class RelationshipChild(id: KotlinUuidEntityID) : KotlinUuidEntity(id) {
        companion object : KotlinUuidEntityClass<RelationshipChild>(RelationshipChildren)

        var name by RelationshipChildren.name
        val parent by RelationshipParent referencedOn RelationshipChildren.parent
    }
}
