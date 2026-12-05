package io.bluetape4k.exposed.r2dbc.tests.migration

import io.bluetape4k.assertions.shouldHaveSize
import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEmpty
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeInstanceOf
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldNotBeEmpty
import io.bluetape4k.exposed.r2dbc.tests.AbstractExposedR2dbcTest
import io.bluetape4k.exposed.r2dbc.tests.TestDB
import io.bluetape4k.exposed.r2dbc.tests.preserveFailure
import io.bluetape4k.exposed.r2dbc.tests.withDb
import io.bluetape4k.exposed.r2dbc.tests.withTables
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.logging.coroutines.KLoggingChannel
import io.bluetape4k.logging.debug
import io.bluetape4k.support.requireNotBlank
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.yield
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.migration.r2dbc.MigrationUtils
import org.jetbrains.exposed.v1.r2dbc.SchemaUtils
import org.jetbrains.exposed.v1.r2dbc.exists
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.util.*
import kotlin.coroutines.cancellation.CancellationException

@Tag("migration-drift")
class R2dbcMigrationDriftTest: AbstractExposedR2dbcTest() {

    @ParameterizedTest(name = "R2DBC additive drift converges on {0}")
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `additive description drift is detected applied and converged`(testDB: TestDB) = runSuspendIO {
        preserveFailure(
            block = {
                withDb(testDB) {
                    R2dbcMigrationBaseline.exists().shouldBeFalse()
                    SchemaUtils.create(R2dbcMigrationBaseline)

                    val statements = MigrationUtils.statementsRequiredForDatabaseMigration(
                        R2dbcMigrationEvolved,
                        withLogs = false,
                    ).onEach { log.debug { "statement=$it" } }

                    statements shouldHaveSize 1

                    val validated = validateAdditiveStatement(
                        statement = statements.single(),
                        expectedTable = R2dbcMigrationEvolved.tableName,
                        expectedColumn = R2dbcMigrationEvolved.description.name,
                    )
                    log.debug { "validated=$validated" }

                    this.exec(validated)

                    MigrationUtils.statementsRequiredForDatabaseMigration(
                        R2dbcMigrationEvolved,
                        withLogs = false,
                    ).shouldBeEmpty()
                }
            },
            cleanup = {
                withDb(testDB) {
                    if (R2dbcMigrationBaseline.exists()) {
                        SchemaUtils.drop(R2dbcMigrationBaseline)
                    }
                    R2dbcMigrationBaseline.exists().shouldBeFalse()
                }
            },
        )
    }

    @Test
    fun `H2 varchar to text drift is characterized without execution`() = runSuspendIO {
        preserveFailure(
            block = {
                withDb(TestDB.H2) {
                    R2dbcTypeChangeBaseline.exists().shouldBeFalse()

                    SchemaUtils.create(R2dbcTypeChangeBaseline)

                    val statements = MigrationUtils.statementsRequiredForDatabaseMigration(
                        R2dbcTypeChangeEvolved,
                        withLogs = false,
                    ).onEach { log.debug { "statement=$it" } }

                    statements.shouldNotBeEmpty()
                    statements.any {
                        isExpectedH2TypeChange(it, R2dbcTypeChangeEvolved.tableName, "value")
                    }.shouldBeTrue()
                }
            },
            cleanup = {
                withDb(TestDB.H2) {
                    if (R2dbcTypeChangeBaseline.exists()) {
                        SchemaUtils.drop(R2dbcTypeChangeBaseline)
                    }
                    R2dbcTypeChangeBaseline.exists().shouldBeFalse()
                }
            },
        )
    }

    @Test
    fun `H2 foreign key backing indices do not produce migration drift`() = runSuspendIO {
        withTables(TestDB.H2, R2dbcForeignKeyParent, R2dbcForeignKeyChild) {
            MigrationUtils.statementsRequiredForDatabaseMigration(
                R2dbcForeignKeyParent,
                R2dbcForeignKeyChild,
                withLogs = false,
            ).shouldBeEmpty()
            MigrationUtils.dropUnmappedIndices(
                R2dbcForeignKeyParent,
                R2dbcForeignKeyChild,
                withLogs = false,
            ).shouldBeEmpty()
        }
    }

    @Nested
    inner class HelperContract {

        @Test
        fun `accepts only the complete additive description statement`() {
            val statements = listOf(
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL",
                "alter table \"r2dbc_migration_drift\" add column \"description\" varchar(255) null",
                "ALTER  TABLE `r2dbc_migration_drift` ADD  `description` VARCHAR(255) NULL",
            )

            statements.forEach { statement ->
                validateAdditiveStatement(
                    statement = statement,
                    expectedTable = "r2dbc_migration_drift",
                    expectedColumn = "description",
                ) shouldBeEqualTo statement
            }
        }

        @Test
        fun `rejects compound destructive or constraint-bearing statements`() {
            val rejected = listOf(
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL;",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL; DROP TABLE accounts",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL -- comment",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL, ADD owner VARCHAR(64) NULL",
                "ALTER TABLE another_table ADD description VARCHAR(255) NULL",
                "ALTER TABLE r2dbc_migration_drift ADD another_column VARCHAR(255) NULL",
                "ALTER TABLE r2dbc_migration_drift DROP description",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) DEFAULT 'x'",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NOT NULL",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL GENERATED ALWAYS AS ('x')",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL REFERENCES owners(id)",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL CONSTRAINT description_check CHECK (1 = 1)",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL UNIQUE",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL PRIMARY KEY",
                "ALTER TABLE r2dbc_migration_drift ADD description VARCHAR(255) NULL COLLATE utf8mb4_bin",
                "ALTER TABLE \"r2dbc_migration_drift \" ADD \"description \" VARCHAR(255) NULL",
                "ALTER TABLE \" r2dbc_migration_drift\" ADD \" description\" VARCHAR(255) NULL",
                "ALTER TABLE \"R2DBC_MIGRATION_DRIFT\" ADD \"description\" VARCHAR(255) NULL",
                "ALTER TABLE \"r2dbc_migration_drift\" ADD \"DESCRIPTION\" VARCHAR(255) NULL",
            )

            rejected.forEach { statement ->
                assertFailsWith<IllegalArgumentException>(message = statement) {
                    validateAdditiveStatement(
                        statement = statement,
                        expectedTable = "r2dbc_migration_drift",
                        expectedColumn = "description",
                    )
                }
            }
        }

        @Test
        fun `preserves a primary failure when cleanup succeeds`() = runSuspendIO {
            val primary = IllegalStateException("primary")

            val thrown = assertFailsWith<IllegalStateException> {
                preserveFailure(
                    block = { throw primary },
                    cleanup = {},
                )
            }

            thrown shouldBeSameInstanceAs primary
            thrown.suppressed.shouldBeEmpty()
        }

        @Test
        fun `throws a cleanup-only failure`() = runSuspendIO {
            val cleanup = IllegalArgumentException("cleanup")

            val thrown = assertFailsWith<IllegalArgumentException> {
                preserveFailure(
                    block = {},
                    cleanup = { throw cleanup },
                )
            }

            thrown shouldBeInstanceOf cleanup::class
            thrown.message shouldBeEqualTo cleanup.message
        }

        @Test
        fun `suppresses cleanup failure under the primary failure`() = runSuspendIO {
            val primary = IllegalStateException("primary")
            val cleanup = IllegalArgumentException("cleanup")

            val thrown = assertFailsWith<IllegalStateException> {
                preserveFailure(
                    block = { throw primary },
                    cleanup = { throw cleanup },
                )
            }

            thrown shouldBeSameInstanceAs primary
            val suppressed = thrown.suppressed.single()
            suppressed::class shouldBeEqualTo cleanup::class
            suppressed.message shouldBeEqualTo cleanup.message
        }

        @Test
        fun `runs cleanup after real coroutine cancellation`() = runSuspendIO {
            val primary = CancellationException("cancelled")
            var cleaned = false

            val thrown = coroutineScope {
                val cancelled = async {
                    preserveFailure(
                        block = {
                            currentCoroutineContext().cancel(primary)
                            yield()
                        },
                        cleanup = {
                            yield()
                            cleaned = true
                        },
                    )
                }
                assertFailsWith<CancellationException> {
                    cancelled.await()
                }
            }

            thrown.message shouldBeEqualTo primary.message
            cleaned.shouldBeTrue()
        }
    }

    private fun validateAdditiveStatement(
        statement: String,
        expectedTable: String,
        expectedColumn: String,
    ): String {
        statement.requireNotBlank("statement")
        require(';' !in statement) { "Multiple or terminated statements are not allowed" }
        require(',' !in statement) { "Compound column operations are not allowed" }
        require("--" !in statement && "/*" !in statement && "*/" !in statement && '#' !in statement) {
            "SQL comments are not allowed"
        }

        val normalized = statement
            .replace(WHITESPACE, " ")
            .trim()
        val match = ADDITIVE_STATEMENT.matchEntire(normalized)

        require(
            match != null &&
                    matchesExpectedIdentifier(match.groupValues[1], expectedTable) &&
                    matchesExpectedIdentifier(match.groupValues[2], expectedColumn),
        ) {
            "Only the reviewed additive migration statement is allowed"
        }
        return statement
    }

    private fun matchesExpectedIdentifier(token: String, expected: String): Boolean {
        return when {
            token.startsWith('"') && token.endsWith('"') -> token.substring(1, token.lastIndex) == expected
            token.startsWith('`') && token.endsWith('`') -> token.substring(1, token.lastIndex) == expected
            else -> token.equals(expected, ignoreCase = true)
        }
    }

    private fun isExpectedH2TypeChange(statement: String, expectedTable: String, expectedColumn: String): Boolean {
        val normalized = statement
            .replace(Regex("[\"`]"), "")
            .replace(WHITESPACE, " ")
            .trim()
            .uppercase(Locale.ROOT)

        return normalized.startsWith("ALTER TABLE ${expectedTable.uppercase(Locale.ROOT)} ") &&
                Regex("\\b${Regex.escape(expectedColumn.uppercase(Locale.ROOT))}\\b").containsMatchIn(normalized) &&
                Regex("\\b(TEXT|CLOB)\\b").containsMatchIn(normalized)
    }

    companion object: KLoggingChannel() {
        private const val IDENTIFIER_TOKEN = "(?:\"[^\"]+\"|`[^`]+`|[A-Za-z_][A-Za-z0-9_]*)"
        private val ADDITIVE_STATEMENT = Regex(
            "^ALTER TABLE ($IDENTIFIER_TOKEN) ADD(?: COLUMN)? ($IDENTIFIER_TOKEN) " +
                    "VARCHAR\\s*\\(\\s*255\\s*\\) NULL$",
            RegexOption.IGNORE_CASE,
        )
        private val WHITESPACE = Regex("\\s+")

        private object R2dbcMigrationBaseline: Table("r2dbc_migration_drift") {
            val id = integer("id")
            val name = varchar("name", 64)

            override val primaryKey = PrimaryKey(id)
        }

        private object R2dbcMigrationEvolved: Table("r2dbc_migration_drift") {
            val id = integer("id")
            val name = varchar("name", 64)
            val description = varchar("description", 255).nullable()

            override val primaryKey = PrimaryKey(id)
        }

        private object R2dbcTypeChangeBaseline: Table("r2dbc_migration_type_drift") {
            val id = integer("id")
            val value = varchar("value", 64)

            override val primaryKey = PrimaryKey(id)
        }

        private object R2dbcTypeChangeEvolved: Table("r2dbc_migration_type_drift") {
            val id = integer("id")
            val value = text("value")

            override val primaryKey = PrimaryKey(id)
        }

        private object R2dbcForeignKeyParent: Table("issue_943_r2dbc_fk_parent") {
            val id = integer("id")

            override val primaryKey = PrimaryKey(id)
        }

        private object R2dbcForeignKeyChild: Table("issue_943_r2dbc_fk_child") {
            val id = integer("id")
            val parent = reference("parent_id", R2dbcForeignKeyParent.id)

            override val primaryKey = PrimaryKey(id)
        }
    }
}
