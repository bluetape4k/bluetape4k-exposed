package io.bluetape4k.exposed.jdbc

import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.bluetape4k.assertions.shouldBeNull
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldHaveSize
import io.bluetape4k.assertions.shouldNotContain
import io.bluetape4k.exposed.tests.AbstractExposedTest
import io.bluetape4k.exposed.tests.TestDB
import io.bluetape4k.exposed.tests.withDb
import io.bluetape4k.exposed.tests.withTables
import io.bluetape4k.logging.KLogging
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.exists
import org.jetbrains.exposed.v1.migration.jdbc.MigrationUtils
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.slf4j.Logger.ROOT_LOGGER_NAME
import org.slf4j.LoggerFactory

/**
 * [execCreateMissingTablesAndColumns] 통합 테스트입니다.
 *
 * 누락 테이블 생성, 이미 존재하는 테이블에 대한 멱등성, 복수 테이블 처리를 검증합니다.
 */
class SchemaUtilsExtensionsTest: AbstractExposedTest() {

    companion object: KLogging()

    private object SimpleTable: IntIdTable("jdbc_schema_ext_simple") {
        val name = varchar("name", 255)
    }

    private object AnotherTable: IntIdTable("jdbc_schema_ext_another") {
        val value = integer("value")
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `execCreateMissingTablesAndColumns 는 누락 테이블을 생성한다`(testDB: TestDB) {
        withDb(testDB) {
            try {
                runCatching { SchemaUtils.drop(SimpleTable) }

                execCreateMissingTablesAndColumns(SimpleTable)

                SimpleTable.exists().shouldBeTrue()
            } finally {
                runCatching { SchemaUtils.drop(SimpleTable) }
            }
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `execCreateMissingTablesAndColumns 는 이미 존재하는 테이블에 대해 예외 없이 동작한다`(testDB: TestDB) {
        withTables(testDB, SimpleTable) {
            // withTables 가 이미 생성한 테이블에 대해 두 번 호출해도 예외가 발생하지 않아야 한다
            execCreateMissingTablesAndColumns(SimpleTable)

            SimpleTable.exists().shouldBeTrue()
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `execCreateMissingTablesAndColumns 는 복수 테이블을 한 번에 처리한다`(testDB: TestDB) {
        withDb(testDB) {
            try {
                runCatching { SchemaUtils.drop(AnotherTable, SimpleTable) }

                execCreateMissingTablesAndColumns(SimpleTable, AnotherTable)

                SimpleTable.exists().shouldBeTrue()
                AnotherTable.exists().shouldBeTrue()
            } finally {
                runCatching { SchemaUtils.drop(AnotherTable, SimpleTable) }
            }
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `execCreateMissingTablesAndColumns 는 일부만 누락된 경우 누락 테이블만 생성한다`(testDB: TestDB) {
        withDb(testDB) {
            try {
                runCatching { SchemaUtils.drop(AnotherTable, SimpleTable) }
                SchemaUtils.create(SimpleTable)

                // SimpleTable은 이미 존재, AnotherTable만 누락
                execCreateMissingTablesAndColumns(SimpleTable, AnotherTable)

                SimpleTable.exists().shouldBeTrue()
                AnotherTable.exists().shouldBeTrue()
            } finally {
                runCatching { SchemaUtils.drop(AnotherTable, SimpleTable) }
            }
        }
    }

    @ParameterizedTest
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `execCreateMissingTablesAndColumns 실패 로그는 예외 세부 정보를 포함하지 않는다`(testDB: TestDB) {
        val tableFailureMarker = "schema-create-sensitive-marker"
        val migrationFailureMarker = "schema-migration-sensitive-marker"
        val logger = LoggerFactory.getLogger(ROOT_LOGGER_NAME) as LogbackLogger
        val appender = ListAppender<ILoggingEvent>().apply {
            context = logger.loggerContext
            start()
        }
        logger.addAppender(appender)

        try {
            mockkObject(SchemaUtils, MigrationUtils)
            every { SchemaUtils.listTables() } throws IllegalStateException(tableFailureMarker)
            every { MigrationUtils.statementsRequiredForDatabaseMigration(SimpleTable) } throws
                IllegalStateException(migrationFailureMarker)
            every { SchemaUtils.addMissingColumnsStatements(SimpleTable) } returns emptyList()

            withDb(testDB) {
                execCreateMissingTablesAndColumns(SimpleTable)
            }

            val failureLogs = appender.list.filter {
                it.formattedMessage.contains("누락 테이블") || it.formattedMessage.contains("마이그레이션 SQL")
            }
            failureLogs shouldHaveSize 2
            failureLogs.forEach { event ->
                event.formattedMessage shouldNotContain tableFailureMarker
                event.formattedMessage shouldNotContain migrationFailureMarker
                event.throwableProxy.shouldBeNull()
            }
        } finally {
            unmockkObject(MigrationUtils, SchemaUtils)
            logger.detachAppender(appender)
            appender.stop()
        }
    }
}
