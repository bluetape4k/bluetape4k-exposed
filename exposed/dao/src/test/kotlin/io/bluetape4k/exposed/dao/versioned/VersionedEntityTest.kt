package io.bluetape4k.exposed.dao.versioned

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.exposed.core.auditable.AuditableLongIdTable
import io.bluetape4k.exposed.core.auditable.UserContext
import io.bluetape4k.exposed.core.repository.OptimisticLockConflictException
import io.bluetape4k.exposed.core.repository.OptimisticLockMissingRowException
import io.bluetape4k.exposed.tests.AbstractExposedTest
import io.bluetape4k.exposed.tests.TestDB
import io.bluetape4k.exposed.tests.withTables
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.dao.EntityClass
import org.jetbrains.exposed.v1.dao.entityCache
import org.jetbrains.exposed.v1.dao.flushCache
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.javatime.CurrentTimestamp
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.condition.EnabledForJreRange
import org.junit.jupiter.api.condition.JRE
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

/** DAO versioned Entity의 단건 CAS flush와 감사 필드 원자성을 고정하는 회귀 fixture입니다. */
@EnabledForJreRange(min = JRE.JAVA_21)
class VersionedEntityTest: AbstractExposedTest() {

    object Documents: AuditableLongIdTable("versioned_documents") {
        val title = varchar("title", 200)
        val version = integer("version").default(0)
    }

    class Document(id: EntityID<Long>): VersionedAuditableEntity<Long, Int>(
        id = id,
        versionColumn = Documents.version,
        updatedAtColumn = Documents.updatedAt,
    ) {
        companion object: EntityClass<Long, Document>(Documents)

        var title by Documents.title
        override var version by Documents.version
        override fun nextVersion(currentVersion: Int): Int = currentVersion + 1

        override var createdBy by Documents.createdBy
        override var createdAt by Documents.createdAt
        override var updatedBy by Documents.updatedBy
        override var updatedAt by Documents.updatedAt
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `성공한 단건 flush는 업무 필드 version 감사 필드를 함께 확정한다`(testDB: TestDB) {
        withTables(testDB, Documents) {
            val id = UserContext.withUser("author") {
                Document.new { title = "초안" }.id.value
            }
            entityCache.clear()

            val document = Document.findById(id).shouldNotBeNull()
            UserContext.withUser("editor") {
                document.title = "발행본"
                document.flush().shouldBeTrue()
            }

            document.version shouldBeEqualTo 1
            document.updatedBy shouldBeEqualTo "editor"
            document.updatedAt.shouldNotBeNull()
            document.writeValues.isEmpty().shouldBeTrue()

            val row = Documents.selectAll().single()
            row[Documents.title] shouldBeEqualTo "발행본"
            row[Documents.version] shouldBeEqualTo 1
            row[Documents.updatedBy] shouldBeEqualTo "editor"
            row[Documents.updatedAt].shouldNotBeNull()
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `충돌 시 pending write와 기존 version을 보존하고 성공처럼 캐시를 확정하지 않는다`(testDB: TestDB) {
        withTables(testDB, Documents) {
            val id = Document.new { title = "원본" }.id.value
            entityCache.clear()
            val stale = Document.findById(id).shouldNotBeNull()

            Documents.update(where = { Documents.id eq id }) {
                it[Documents.title] = "다른 writer"
                it[Documents.version] = 1
                it[Documents.updatedBy] = "winner"
                it[Documents.updatedAt] = CurrentTimestamp
            }

            UserContext.withUser("loser") {
                stale.title = "stale writer"
                val failure = assertFailsWith<OptimisticLockConflictException> {
                    stale.flush()
                }
                failure.entityId shouldBeEqualTo id
                failure.expectedVersion shouldBeEqualTo 0
                failure.actualVersion shouldBeEqualTo 1
            }

            stale.version shouldBeEqualTo 0
            stale.title shouldBeEqualTo "stale writer"
            stale.writeValues.isEmpty().shouldBeFalse()
            Document.findById(id).shouldBeEqualTo(stale)
            Documents.selectAll().single()[Documents.title] shouldBeEqualTo "다른 writer"
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `충돌 후 refresh하고 다시 flush하면 최신 version으로 재시도할 수 있다`(testDB: TestDB) {
        withTables(testDB, Documents) {
            val id = Document.new { title = "원본" }.id.value
            entityCache.clear()
            val stale = Document.findById(id).shouldNotBeNull()

            Documents.update(where = { Documents.id eq id }) {
                it[Documents.title] = "winner"
                it[Documents.version] = 1
            }

            stale.title = "실패한 시도"
            assertFailsWith<OptimisticLockConflictException> { stale.flush() }

            stale.refresh(flush = false)
            UserContext.withUser("retry") {
                stale.title = "재시도 성공"
                stale.flush().shouldBeTrue()
            }

            stale.version shouldBeEqualTo 2
            stale.title shouldBeEqualTo "재시도 성공"
            Documents.selectAll().single()[Documents.version] shouldBeEqualTo 2
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `없는 row flush는 missing 예외를 던지고 신규 row를 만들지 않는다`(testDB: TestDB) {
        withTables(testDB, Documents) {
            val id = Document.new { title = "삭제 대상" }.id.value
            entityCache.clear()
            val deleted = Document.findById(id).shouldNotBeNull()
            deleted.title = "삭제 후 갱신"
            entityCache.clear(flush = false)
            Documents.deleteWhere { Documents.id eq id }
            entityCache.store(deleted)

            val failure = assertFailsWith<OptimisticLockMissingRowException> {
                deleted.flush()
            }
            failure.entityId shouldBeEqualTo id
            deleted.version shouldBeEqualTo 0
            Documents.selectAll().count().toInt() shouldBeEqualTo 0
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `변경 없는 flush는 false를 반환하고 SQL을 실행하지 않는다`(testDB: TestDB) {
        withTables(testDB, Documents) {
            val id = Document.new { title = "변경 없음" }.id.value
            entityCache.clear()
            val document = Document.findById(id).shouldNotBeNull()

            document.flush().shouldBeFalse()
            document.version shouldBeEqualTo 0
            document.updatedBy shouldBeEqualTo null
            Documents.selectAll().single()[Documents.version] shouldBeEqualTo 0
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `persisted Entity의 batch flush는 version predicate 없이 실행되지 않는다`(testDB: TestDB) {
        withTables(testDB, Documents) {
            val id = Document.new { title = "batch 제한" }.id.value
            entityCache.clear()
            val document = Document.findById(id).shouldNotBeNull()
            document.title = "batch 시도"

            assertFailsWith<UnsupportedOperationException> {
                flushCache()
            }
            document.refresh(flush = false)
            Document.findById(id).shouldNotBeNull().title shouldBeEqualTo "batch 제한"
        }
    }
}

