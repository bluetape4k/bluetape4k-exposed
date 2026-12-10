@file:OptIn(org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi::class)

package probe

import io.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcDaoSupport
import io.bluetape4k.exposed.r2dbc.dao.ExposedR2dbcRepository
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntity
import org.jetbrains.exposed.v1.dao.r2dbc.LongEntityClass
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabaseConfig
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.transactions.TransactionManager

fun main() = runBlocking {
    val database = R2dbcDatabase.connect(
        databaseConfig = R2dbcDatabaseConfig.Builder().apply {
            setUrl("r2dbc:h2:mem:///r2dbc_dao_consumer;DB_CLOSE_DELAY=-1;")
        },
    )
    val support = ExposedR2dbcDaoSupport(database)

    try {
        val carriedOver = support.withTransaction {
            SchemaUtils.create(Parents, Children)
            val parent = ParentRepository.newSuspend { name = "before-attach" }
            val parentEntity = parent
            ChildRepository.newSuspend {
                name = "child"
                this.parent.set(parentEntity)
            }

            check(parent.id.value > 0L)
            check(parent.children.toList().single().name == "child")
            check(parent.children.count() == 1L)
            check(ParentRepository.findAllAsList().single().id == parent.id)
            check(ParentRepository.count() == 1L)
            check(ParentRepository.existsById(parent.id.value))
            check(ParentRepository.findByIds(listOf(parent.id.value, 404L, parent.id.value)).toList().size == 1)
            check(ParentRepository.forIds(emptyList()).toList().isEmpty())
            check(ParentRepository.findByIdAndUpdate(parent.id.value) { name = "updated" } != null)
            check(
                ParentRepository.findSingleByAndUpdate({ Parents.name eq "updated" }) {
                    name = "reloaded"
                } != null,
            )
            check(ParentRepository.reload(parent, flush = true)?.name == "reloaded")
            parent
        }

        support.withTransaction {
            ParentRepository.attach(carriedOver)
            carriedOver.name = "after-attach"
            check(ParentRepository.save(carriedOver) === carriedOver)
        }

        check(support.withTransaction { ParentRepository.findById(carriedOver.id.value)?.name } == "after-attach")
    } finally {
        TransactionManager.closeAndUnregister(database)
    }
}

private object Parents : LongIdTable("r2dbc_dao_consumer_parents") {
    val name = varchar("name", 100)
}

private object Children : LongIdTable("r2dbc_dao_consumer_children") {
    val parent = reference("parent_id", Parents)
    val name = varchar("name", 100)
}

class Parent(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Parent>(Parents)

    var name by Parents.name
    val children by Child referrersOn Children.parent
}

class Child(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<Child>(Children)

    var name by Children.name
    val parent by Parent referencedOn Children.parent
}

private object ParentRepository : ExposedR2dbcRepository<Parent, Long> {
    override val entityClass: LongEntityClass<Parent> = Parent
}

private object ChildRepository : ExposedR2dbcRepository<Child, Long> {
    override val entityClass: LongEntityClass<Child> = Child
}
