package io.bluetape4k.exposed.r2dbc.tests.compatibility

import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldContain
import io.bluetape4k.assertions.shouldNotContain
import io.bluetape4k.exposed.r2dbc.tests.AbstractExposedR2dbcTest
import io.bluetape4k.exposed.r2dbc.tests.TestDB
import io.bluetape4k.exposed.r2dbc.tests.withTables
import io.bluetape4k.junit5.coroutines.runSuspendIO
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.Count
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.intLiteral
import org.jetbrains.exposed.v1.javatime.datetime
import org.jetbrains.exposed.v1.javatime.timestamp
import org.jetbrains.exposed.v1.json.extract
import org.jetbrains.exposed.v1.json.jsonb
import org.jetbrains.exposed.v1.r2dbc.insert
import org.jetbrains.exposed.v1.r2dbc.select
import org.jetbrains.exposed.v1.r2dbc.selectAll
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.time.Instant
import java.time.LocalDateTime

@Tag("issue-943")
class R2dbcExposed161CompatibilityTest: AbstractExposedR2dbcTest() {

    @ParameterizedTest(name = "R2DBC pre-epoch LocalDateTime on {0}")
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `pre-epoch LocalDateTime round-trips`(testDB: TestDB) = runSuspendIO {
        val expected = LocalDateTime.of(1965, 12, 7, 12, 0, 0, 8_000_000)

        withTables(testDB, TemporalLocalDateTimeTable) {
            TemporalLocalDateTimeTable.insert {
                it[localDateTime] = expected
            }

            TemporalLocalDateTimeTable
                .selectAll()
                .single()[TemporalLocalDateTimeTable.localDateTime] shouldBeEqualTo expected
        }
    }

    @ParameterizedTest(name = "R2DBC pre-epoch Instant on {0}")
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `pre-epoch Instant round-trips on supported backends`(testDB: TestDB) = runSuspendIO {
        Assumptions.assumeTrue(
            testDB in (TestDB.ALL_H2 + TestDB.ALL_POSTGRES),
            "MySQL TIMESTAMP does not represent instants before 1970",
        )
        val expected = Instant.parse("1965-12-07T12:00:00.008Z")

        withTables(testDB, TemporalInstantTable) {
            TemporalInstantTable.insert {
                it[instant] = expected
            }

            TemporalInstantTable
                .selectAll()
                .single()[TemporalInstantTable.instant] shouldBeEqualTo expected
        }
    }

    @ParameterizedTest(name = "R2DBC PostgreSQL JSONB path literal on {0}")
    @MethodSource(ENABLE_DIALECTS_METHOD)
    fun `PostgreSQL JSONB preserves path literals and original column`(testDB: TestDB) = runSuspendIO {
        Assumptions.assumeTrue(testDB in TestDB.ALL_POSTGRES, "PostgreSQL JSONB contract")

        withTables(testDB, JsonTable) {
            JsonTable.insert { it[payload] = payload("Admin", "Alpha") }
            JsonTable.insert { it[payload] = payload("Admin", "Alpha") }
            JsonTable.insert { it[payload] = payload("Pro", "Beta") }

            val userName = JsonTable.payload.extract<String>("user", "name")
            val countExpr = Count(intLiteral(1))
            val query = JsonTable
                .select(JsonTable.payload, userName, countExpr)
                .groupBy(JsonTable.payload, userName)

            val preparedSql = query.prepareSQL(this, false)
            preparedSql shouldContain "JSONB_EXTRACT_PATH_TEXT"
            preparedSql shouldContain "'user'"
            preparedSql shouldContain "'name'"
            preparedSql shouldNotContain "?"

            val rows = query.toList()
            val grouped = rows.associate { row -> row[userName] to row[countExpr] }
            grouped shouldBeEqualTo mapOf("Admin" to 2L, "Pro" to 1L)
            rows.forEach { row ->
                row[JsonTable.payload].keys.contains("user").shouldBeTrue()
            }
        }
    }

    companion object {
        private object TemporalLocalDateTimeTable: Table("issue_943_r2dbc_local_datetime") {
            val id = integer("id").autoIncrement()
            val localDateTime = datetime("local_datetime")

            override val primaryKey = PrimaryKey(id)
        }

        private object TemporalInstantTable: Table("issue_943_r2dbc_instant") {
            val id = integer("id").autoIncrement()
            val instant = timestamp("instant")

            override val primaryKey = PrimaryKey(id)
        }

        private object JsonTable: Table("issue_943_r2dbc_jsonb") {
            val id = integer("id").autoIncrement()
            val payload = jsonb<JsonObject>("payload", Json.Default)

            override val primaryKey = PrimaryKey(id)
        }

        private fun payload(name: String, team: String): JsonObject = buildJsonObject {
            put("user", buildJsonObject {
                put("name", name)
                put("team", team)
            })
            put("active", true)
        }
    }
}
