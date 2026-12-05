package io.bluetape4k.exposed.clickhouse

import io.bluetape4k.assertions.shouldNotBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeNull
import io.bluetape4k.assertions.shouldHaveSize
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import io.bluetape4k.assertions.shouldBeInstanceOf
import io.bluetape4k.assertions.shouldBeLessThan
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldContain
import io.bluetape4k.assertions.shouldNotBeEmpty
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.concurrent.await
import io.bluetape4k.coroutines.flow.extensions.log
import io.bluetape4k.coroutines.support.joinUntil
import io.bluetape4k.coroutines.support.log
import io.bluetape4k.exposed.clickhouse.support.BlockingClickHouseHttpServer
import io.bluetape4k.exposed.clickhouse.support.ClickHouseQueryObservation
import io.bluetape4k.exposed.clickhouse.support.JdbcObservation
import io.bluetape4k.exposed.clickhouse.support.QueryObservationOutcome
import io.bluetape4k.exposed.clickhouse.support.TrackingClickHouseConnection
import io.bluetape4k.junit5.awaitility.untilSuspending
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.logging.KLogging
import io.bluetape4k.logging.debug
import io.bluetape4k.logging.info
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.withPollInterval
import org.jetbrains.exposed.v1.core.CustomFunction
import org.jetbrains.exposed.v1.core.LongColumnType
import org.jetbrains.exposed.v1.core.QueryBuilder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.decimalLiteral
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.inTopLevelSuspendTransaction
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import java.net.ServerSocket
import java.sql.BatchUpdateException
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.SQLTimeoutException
import java.time.Duration
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Suppress("LargeClass") // 연결/취소/정리 계약을 한 fixture에서 함께 검증하는 통합 테스트입니다.
class ClickHouseQueryLifecycleTest: AbstractClickHouseTest() {

    companion object: KLogging()

    internal object Numbers: Table("system.numbers") {
        val number = long("number")
    }

    private class MarkerFailure(marker: String): IllegalStateException(marker)
    private class SqlFailure(marker: String): SQLException(marker)
    private class MarkerCancellation(marker: String): CancellationException(marker)

    internal class Fixture(
        private val jdbcOptions: String = "",
        driverClassName: String? = null,
        connectionUrl: String? = null,
    ): AutoCloseable {
        val observed = JdbcObservation()
        val pool = HikariDataSource(HikariConfig().apply {
            jdbcUrl = connectionUrl ?: "jdbc:clickhouse://${clickhouse.host}:${clickhouse.port}/default$jdbcOptions"
            driverClassName?.let { this.driverClassName = it }
            username = clickhouse.username
            password = clickhouse.password
            maximumPoolSize = 2
            minimumIdle = 0
            connectionTimeout = 500
            isAutoCommit = true
        })
        val database = Database.connect(
            getNewConnection = {
                TrackingClickHouseConnection(ClickHouseConnectionWrapper(pool.connection), observed)
            }
        )

        fun <T> withTrackedConnection(
            observation: JdbcObservation = observed,
            block: (Connection) -> T,
        ): T = TrackingClickHouseConnection(
            ClickHouseConnectionWrapper(pool.connection),
            observation
        ).use(block)

        fun rows(limit: Int = 10) = queryFlow(
            database,
            query = { Numbers.selectAll().limit(limit) },
            mapper = { it[Numbers.number] },
        )

        fun assertReleased() {
            observed.connections.get() shouldBeEqualTo 0
            observed.statements.get() shouldBeEqualTo 0
            observed.results.get() shouldBeEqualTo 0
            pool.hikariPoolMXBean.activeConnections shouldBeEqualTo 0
            pool.isClosed.shouldBeFalse()
        }

        override fun close() = pool.close()
    }

    @Test
    fun `확장 logger는 mapper 예외 내용을 기록하지 않는다`() = runSuspendIO {
        val logger = LoggerFactory.getLogger("io.bluetape4k.exposed.clickhouse.ClickHouseStreamingLog") as Logger
        val events = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(events)

        try {
            Fixture().use { fixture ->
                assertFailsWith<MarkerFailure> {
                    queryFlow(
                        fixture.database,
                        query = { Numbers.selectAll().limit(1) },
                        mapper = {
                            throw MarkerFailure("mapper-sensitive-marker")
                        }
                    ).collect()
                }
                events.list.shouldNotBeEmpty()
                events.list.none { it.formattedMessage.contains("mapper-sensitive-marker") }.shouldBeTrue()
                events.list.all { it.throwableProxy == null }.shouldBeTrue()
                fixture.assertReleased()
            }
        } finally {
            logger.detachAppender(events)
            events.stop()
        }
    }

    @Test
    fun `정리 실패 정책은 Exposed 로그에 남고 호출자 풀은 재사용된다`() = runSuspendIO {
        val logger = LoggerFactory.getLogger("Exposed") as Logger
        val events = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(events)

        try {
            for (boundary in listOf("statement", "connection")) {
                Fixture().use { fixture ->
                    // 초기 메타데이터 연결의 close가 아니라 트랜잭션 종료 정책을 주입한다.
                    fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
                    events.list.clear()

                    val failure = MarkerFailure("cleanup-$boundary")
                    if (boundary == "statement") fixture.observed.statementCloseFailure = failure
                    else fixture.observed.connectionCloseFailure = failure

                    fixture.rows().toList() shouldBeEqualTo (0L..9L).toList()
                    fixture.assertReleased()
                    val expected = if (boundary == "statement") {
                        "Statements close failed"
                    } else {
                        "Transaction close failed"
                    }

                    events.list.any { it.formattedMessage.contains(expected) }.shouldBeTrue()
                    fixture.observed.statementCloseFailure = null
                    fixture.observed.connectionCloseFailure = null
                    fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
                    fixture.assertReleased()
                }
            }
        } finally {
            logger.detachAppender(events)
            events.stop()
        }
    }

    @Test
    fun `동시 수집은 서로 다른 연결에서 독립적으로 종료한다`() = runSuspendIO {
        Fixture().use { fixture ->
            val reached = AtomicInteger()
            val release = CompletableDeferred<Unit>()
            val rows = fixture.rows()

            val first = async {
                rows.take(1)
                    .collect {
                        reached.incrementAndGet()
                        release.await()
                    }
            }
            val second = async {
                rows.take(1)
                    .collect {
                        reached.incrementAndGet()
                        release.await()
                    }
            }

            try {
                await atMost 5.seconds withPollInterval 100.milliseconds untilSuspending {
                    reached.get() == 2
                }
                fixture.pool.hikariPoolMXBean.activeConnections shouldBeEqualTo 2
            } finally {
                release.complete(Unit)
                first.await()
                second.await()
            }
            fixture.assertReleased()
            fixture.observed.executed.get() shouldBeEqualTo 2
        }
    }

    @Test
    fun `외부 트랜잭션의 연결 지역 상태를 상속하거나 연결을 닫지 않는다`() = runSuspendIO {
        Fixture().use { fixture ->
            inTopLevelSuspendTransaction(fixture.database, outerTransaction = null) {
                val outer = connection.connection as java.sql.Connection
                outer.setClientInfo("tenant-marker", "outer-only")

                queryFlow(
                    fixture.database,
                    query = {
                        val inner = connection.connection as java.sql.Connection
                        inner shouldNotBeSameInstanceAs outer
                        inner.getClientInfo("tenant-marker").shouldBeNull()
                        Numbers.selectAll().limit(1)
                    },
                    mapper = { it[Numbers.number] }
                ).toList() shouldBeEqualTo listOf(0L)

                fixture.pool.hikariPoolMXBean.activeConnections shouldBeEqualTo 1
                outer.isClosed.shouldBeFalse()
                outer.getClientInfo("tenant-marker") shouldBeEqualTo "outer-only"
            }
            fixture.assertReleased()
        }
    }

    @Test
    fun `withSuspendTransaction은 외부 트랜잭션에 참여하고 연결을 닫지 않는다`() = runSuspendIO {
        Fixture().use { fixture ->
            inTopLevelSuspendTransaction(fixture.database, outerTransaction = null) {
                val outer = connection.connection as java.sql.Connection
                outer.setClientInfo("tenant-marker", "outer-only")

                val result = withSuspendTransaction(fixture.database) {
                    val inner = connection.connection as java.sql.Connection
                    inner shouldBeSameInstanceAs outer
                    inner.getClientInfo("tenant-marker") shouldBeEqualTo "outer-only"
                    exec("SELECT 1") { resultSet ->
                        resultSet.next()
                        resultSet.getInt(1)
                    }
                }

                result shouldBeEqualTo 1
                fixture.pool.hikariPoolMXBean.activeConnections shouldBeEqualTo 1
                outer.isClosed.shouldBeFalse()
                outer.getClientInfo("tenant-marker") shouldBeEqualTo "outer-only"
            }
            fixture.assertReleased()
        }
    }

    @Test
    fun `withSuspendTransaction 취소 후 연결과 statement를 정리하고 풀을 재사용한다`() = runSuspendIO {
        Fixture().use { fixture ->
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val job = launch {
                withSuspendTransaction(fixture.database) {
                    entered.complete(Unit)
                    release.await(5.seconds).shouldBeTrue()
                    exec("SELECT 1") { resultSet ->
                        resultSet.next()
                        resultSet.getInt(1)
                    }
                }
            }

            try {
                entered.await()
                job.cancel()
            } finally {
                release.countDown()
                job.cancelAndJoin()
            }

            job.isCancelled.shouldBeTrue()
            fixture.assertReleased()
            fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
            fixture.assertReleased()
        }
    }

    @Test
    fun `풀 획득 timeout 후에도 호출자 풀을 닫지 않고 다음 조회가 성공한다`() = runSuspendIO {
        Fixture().use { fixture ->
            fixture.pool.connection.use {
                fixture.pool.connection.use {
                    assertFailsWith<SQLException> {
                        fixture.rows().toList()
                    }
                    fixture.pool.isClosed.shouldBeFalse()
                }
            }
            fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
            fixture.assertReleased()
        }
    }

    @Test
    fun `수집 전에 취소하면 쿼리와 연결을 시작하지 않는다`() = runSuspendIO {
        Fixture().use { fixture ->
            val job = launch(start = CoroutineStart.LAZY) {
                fixture.rows().collect { error("cancelled flow must not emit") }
            }
            job.cancel()
            job.join()

            job.isCancelled.shouldBeTrue()
            fixture.observed.executed.get() shouldBeEqualTo 0
            fixture.assertReleased()
        }
    }

    @Test
    fun `명시적 취소 원인에 ResultSet 정리 오류를 보존한다`() = runSuspendIO {
        Fixture().use { fixture ->
            val reached = CompletableDeferred<Unit>()
            val hold = CompletableDeferred<Unit>()
            val cancellation = MarkerCancellation("caller cancel")
            val cleanup = MarkerFailure("close on cancel")

            fixture.observed.resultCloseFailure = cleanup
            var observed: Throwable? = null

            val job = launch {
                try {
                    fixture.rows().collect {
                        reached.complete(Unit)
                        hold.await()
                    }
                } catch (caught: CancellationException) {
                    observed = caught
                    throw caught
                }
            }.log("Job")

            try {
                reached.await()
                job.cancel(cancellation)
            } finally {
                job.cancelAndJoin()
            }
            observed.shouldBeSameInstanceAs(cancellation)
            cancellation.suppressed.any { it === cleanup }.shouldBeTrue()
            fixture.assertReleased()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["query", "execute", "next"])
    fun `조회 단계 오류 후 모든 자원을 반환하고 다음 조회가 성공한다`(boundary: String) = runSuspendIO {
        Fixture().use { fixture ->
            val failure = MarkerFailure(boundary)
            if (boundary == "next") fixture.observed.beforeNext = { throw failure }
            if (boundary == "execute") {
                val missing = object: Table("missing_issue_857_table") {
                    val id = long("id")
                }
                assertFailsWith<SQLException> {
                    queryFlow(
                        fixture.database,
                        query = { missing.selectAll() },
                        mapper = { it[missing.id] }
                    ).toList()
                }
            } else {
                assertFailsWith<MarkerFailure> {
                    queryFlow(
                        fixture.database,
                        query = {
                            if (boundary == "query") throw failure
                            Numbers.selectAll().limit(1)
                        },
                        mapper = { it[Numbers.number] }
                    ).toList()
                }.shouldBeSameInstanceAs(failure)
            }
            fixture.assertReleased()
            fixture.observed.beforeNext = {}
            fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
            fixture.assertReleased()
        }
    }

    @Test
    fun `정상 종료와 take는 반환 전에 모든 자원을 정리한다`() = runSuspendIO {
        Fixture().use { fixture ->
            fixture.rows().toList() shouldBeEqualTo (0L..9L).toList()
            fixture.assertReleased()

            fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
            fixture.assertReleased()

            fixture.observed.executed.get() shouldBeEqualTo 2
        }
    }

    @Test
    fun `실제 driver row limit 초과는 예외와 정리를 보존하고 재수집하지 않는다`() = runSuspendIO {
        Fixture("?clickhouse_setting_max_result_rows=2&clickhouse_setting_result_overflow_mode=throw").use { fixture ->
            val emitted = AtomicInteger()
            val failure = assertFailsWith<SQLException> {
                queryFlow(
                    fixture.database,
                    query = { Numbers.selectAll().limit(10) },
                    mapper = { emitted.incrementAndGet(); it[Numbers.number] },
                ).toList()
            }

            failure.shouldBeInstanceOf<ExposedSQLException>()
            failure.shouldBeInstanceOf<SQLException>()
            failure.message shouldContain "Code: 396"
            failure.message shouldContain "TOO_MANY_ROWS_OR_BYTES"

            emitted.get() shouldBeEqualTo 0
            fixture.observed.executed.get() shouldBeEqualTo 1
            fixture.assertReleased()

            fixture.rows(limit = 1).toList() shouldBeEqualTo listOf(0L)
            fixture.assertReleased()
        }
    }

    @Test
    fun `실제 driver row limit break는 부분 결과를 반복 수집마다 재현한다`() = runSuspendIO {
        Fixture(
            "?clickhouse_setting_max_result_rows=2&clickhouse_setting_max_block_size=2" +
                    "&clickhouse_setting_result_overflow_mode=break",
        ).use { fixture ->
            val expected = listOf(0L, 1L)
            val firstEmitted = AtomicInteger()

            queryFlow(
                fixture.database,
                query = { Numbers.selectAll().limit(10) },
                mapper = { firstEmitted.incrementAndGet(); it[Numbers.number] },
            ).toList() shouldBeEqualTo expected
            firstEmitted.get() shouldBeEqualTo expected.size
            fixture.assertReleased()

            val secondEmitted = AtomicInteger()
            queryFlow(
                fixture.database,
                query = { Numbers.selectAll().limit(10) },
                mapper = { secondEmitted.incrementAndGet(); it[Numbers.number] },
            ).toList() shouldBeEqualTo expected
            secondEmitted.get() shouldBeEqualTo expected.size
            fixture.assertReleased()

            fixture.observed.executed.get() shouldBeEqualTo 2
        }
    }

    @Test
    fun `V1 driver read timeout은 부분 결과 없이 실패하고 연결을 반환한다`() = runSuspendIO {
        Fixture(
            "?socket_timeout=200&clickhouse_setting_max_block_size=1",
            // catalog 기본 ClickHouseDriver(V2)는 지연 행의 socket timeout을
            // 재현 가능하게 적용하지 않아, 확인된 계약을 V1 경로로 한정합니다.
            driverClassName = "com.clickhouse.jdbc.DriverV1",
        ).use { fixture ->
            val sleepEachRow = CustomFunction(
                "sleepEachRow",
                LongColumnType(),
                decimalLiteral("1".toBigDecimal()),
            )
            val emitted = AtomicInteger()
            val started = System.nanoTime()
            val failure = assertFailsWith<SQLException> {
                withTimeout(3.seconds) {
                    queryFlow(
                        fixture.database,
                        query = { Numbers.select(sleepEachRow, Numbers.number).limit(3) },
                        mapper = { emitted.incrementAndGet(); it[Numbers.number] },
                    ).log("Query").toList()
                }
            }
            ((System.nanoTime() - started) / 1_000_000) shouldBeLessThan 3_000L

            failure.shouldBeInstanceOf<ExposedSQLException>()
            failure.cause.shouldBeInstanceOf<BatchUpdateException>()
            failure.cause?.message shouldBeEqualTo "Read timed out"

            emitted.get() shouldBeEqualTo 0
            fixture.assertReleased()

            // timeout이 연결을 pool로 되돌린 직후에도 같은 pool로 다음 조회를 수행할 수 있어야 합니다.
            fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
            fixture.assertReleased()
        }
    }


    @Test
    fun `기본 ClickHouseDriver는 catalog V2 경로와 버전을 사용한다`() = runSuspendIO {
        Fixture().use { fixture ->
            fixture.withTrackedConnection { connection ->
                val v2ConnectionClass = Class.forName("com.clickhouse.jdbc.ConnectionImpl")

                connection.metaData.driverName shouldContain "ClickHouse"
                connection.metaData.driverVersion shouldContain "0.9.9"
                connection.isWrapperFor(v2ConnectionClass).shouldBeTrue()
                connection.unwrap(v2ConnectionClass).javaClass.name shouldBeEqualTo v2ConnectionClass.name
            }
            fixture.assertReleased()
        }
    }

    @Test
    fun `기본 V2 setQueryTimeout은 server execution timeout으로 종료하고 재사용한다`() = runSuspendIO {
        Fixture("?clickhouse_setting_max_block_size=1").use { fixture ->
            val directObserved = JdbcObservation()
            val timeoutFailures = (1..3).map {
                var emitted = 0
                val failure = fixture.withTrackedConnection(directObserved) { connection ->
                    connection.prepareStatement(
                        "SELECT sleepEachRow(1), number FROM system.numbers LIMIT 3",
                    ).use { statement ->
                        statement.queryTimeout = 1
                        try {
                            statement.executeQuery().use { result ->
                                while (result.next()) emitted++
                            }
                            null
                        } catch (caught: SQLException) {
                            caught
                        }
                    }
                }
                check(failure != null) { "V2 query timeout must fail the delayed query" }

                log.debug { "failure=$failure" }
                failure.shouldBeInstanceOf<SQLTimeoutException>()
                failure.message shouldContain "Query execution time exceeded limit"

                emitted shouldBeEqualTo 0
                fixture.assertReleased()

                fixture.rows(limit = 1).toList() shouldBeEqualTo listOf(0L)
                fixture.assertReleased()
                failure
            }

            timeoutFailures shouldHaveSize 3
            directObserved.executed.get() shouldBeEqualTo 3
            directObserved.queryTimeouts.get() shouldBeEqualTo 3
            directObserved.connections.get() shouldBeEqualTo 0
            directObserved.statements.get() shouldBeEqualTo 0
            directObserved.results.get() shouldBeEqualTo 0
        }
    }

    @Test
    fun `기본 V2 socket timeout probe는 세 번의 bounded 결과를 기록한다`() = runSuspendIO {
        Fixture("?socket_timeout=200&clickhouse_setting_max_block_size=1").use { fixture ->
            val outcomes = (1..3).map { attempt ->
                val started = System.nanoTime()
                var values: List<Long>? = null
                var failure: SQLException? = null
                var emitted = 0
                try {
                    values = delayedRows(fixture, limit = 2) { emitted++ }.toList()
                } catch (caught: SQLException) {
                    failure = caught
                }
                val elapsedMillis = (System.nanoTime() - started) / 1_000_000
                elapsedMillis.shouldBeLessThan(10_000L)
                values?.all { it in 0L..1L }?.shouldBeTrue()
                fixture.assertReleased()

                fixture.rows(limit = 1).toList() shouldBeEqualTo listOf(0L)
                fixture.assertReleased()

                ProbeOutcome(attempt, elapsedMillis, emitted, values, failure)
            }

            outcomes shouldHaveSize 3
            outcomes.all { it.elapsedMillis < 10_000L }.shouldBeTrue()

            LoggerFactory.getLogger("io.bluetape4k.exposed.clickhouse.ClickHouseV2Probe")
                .info {
                    "V2 socket_timeout probe outcomes: ${outcomes.joinToString { it.summary() }}"
                }
        }
    }

    @Test
    fun `기본 V2 connect_timeout 연결 시도는 세 번의 bounded 결과를 기록한다`() = runSuspendIO {
        Class.forName("com.clickhouse.jdbc.ClickHouseDriver")
        val unavailablePort = ServerSocket(0).use { it.localPort }
        val outcomes = List(3) { attempt ->
            val started = System.nanoTime()
            var connection: Connection? = null
            var failure: SQLException? = null
            try {
                connection = DriverManager.getConnection(
                    "jdbc:clickhouse://127.0.0.1:$unavailablePort/default?connect_timeout=200&connection_timeout=200",
                )
            } catch (caught: SQLException) {
                failure = caught
            } finally {
                connection?.close()
            }
            val elapsedMillis = (System.nanoTime() - started) / 1_000_000
            elapsedMillis.shouldBeLessThan(5_000L)
            failure.shouldNotBeNull()

            ConnectOutcome(attempt + 1, elapsedMillis, failure)
        }

        outcomes shouldHaveSize 3
        outcomes.all { it.elapsedMillis < 5_000L }.shouldBeTrue()
        LoggerFactory.getLogger("io.bluetape4k.exposed.clickhouse.ClickHouseV2Probe").info {
            "V2 connect_timeout probe outcomes: ${outcomes.joinToString { it.summary() }}"
        }
    }

    @Test
    fun `기본 V2 downstream cancellation은 자원을 정리하고 후속 조회를 재사용한다`() = runSuspendIO {
        Fixture("?clickhouse_setting_max_block_size=1").use { fixture ->
            repeat(3) {
                val started = System.nanoTime()
                val values = delayedRows(fixture, limit = 3).take(1).toList()

                values shouldBeEqualTo listOf(0L)
                ((System.nanoTime() - started) / 1_000_000).shouldBeLessThan(10_000L)
                fixture.assertReleased()

                fixture.rows(limit = 1).toList() shouldBeEqualTo listOf(0L)
                fixture.assertReleased()
            }
            fixture.observed.executed.get() shouldBeEqualTo 6
        }
    }

    @Test
    fun `기본 V2 in-flight cancel 요청과 원격 query 관찰을 분리한다`() = runSuspendIO {
        val remoteOutcomes = List(3) { attempt ->
            val queryId = "issue-875-cancel-$attempt-${UUID.randomUUID()}"
            Fixture("?query_id=$queryId&clickhouse_setting_max_block_size=1").use { fixture ->
                var requestAccepted = false
                val remoteObservation = fixture.withTrackedConnection { connection ->
                    connection.prepareStatement(
                        "SELECT sleepEachRow(1), number FROM system.numbers LIMIT 5",
                    ).use { statement ->
                        statement.executeQuery().use { result ->
                            result.next().shouldBeTrue()
                            requestAccepted = runCatching {
                                statement.cancel()
                                true
                            }.getOrDefault(false)

                            ClickHouseQueryObservation(
                                connectionFactory = {
                                    DriverManager.getConnection(
                                        "jdbc:clickhouse://${clickhouse.host}:${clickhouse.port}/default",
                                        clickhouse.username,
                                        clickhouse.password,
                                    )
                                },
                            ).awaitDisappearance(queryId, Duration.ofSeconds(5))
                        }
                    }
                }

                requestAccepted.shouldBeTrue()
                fixture.observed.cancels.get() shouldBeEqualTo 1
                fixture.assertReleased()
                fixture.rows(limit = 1).toList() shouldBeEqualTo listOf(0L)
                fixture.assertReleased()
                println(
                    "V2_CANCEL_RECEIPT attempt=$attempt requestAccepted=$requestAccepted " +
                            "remoteOutcome=${remoteObservation.outcome} reason=${remoteObservation.reasonCode}",
                )
                remoteObservation.outcome
            }
        }

        remoteOutcomes shouldHaveSize 3
        remoteOutcomes.all { it in QueryObservationOutcome.entries }.shouldBeTrue()
    }

    @Test
    fun `중간 SQL 오류는 이미 전달한 행을 재실행하지 않는다`() = runSuspendIO {
        Fixture().use { fixture ->
            val values = mutableListOf<Long>()
            val failure = SqlFailure("partial result")
            assertFailsWith<SqlFailure> {
                queryFlow(
                    fixture.database,
                    query = { Numbers.selectAll().limit(10) }, mapper = {
                        val value = it[Numbers.number]
                        if (value == 2L) throw failure
                        value
                    }
                ).collect { values.add(it) }
            }.shouldBeSameInstanceAs(failure)

            values shouldBeEqualTo listOf(0L, 1L)
            fixture.observed.executed.get() shouldBeEqualTo 1
            fixture.assertReleased()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["none", "mapper", "collector", "take"])
    fun `ResultSet close 오류는 원래 종료 원인을 대체하지 않는다`(boundary: String) = runSuspendIO {
        Fixture().use { fixture ->
            val primary = MarkerFailure(boundary)
            val cleanup = MarkerFailure("close")
            fixture.observed.resultCloseFailure = cleanup
            val rows = queryFlow(
                fixture.database,
                query = { Numbers.selectAll().limit(10) },
                mapper = {
                    if (boundary == "mapper") throw primary
                    it[Numbers.number]
                }
            )
            when (boundary) {
                "take" -> rows.take(1).toList() shouldBeEqualTo listOf(0L)
                "none" -> assertFailsWith<MarkerFailure> { rows.toList() }.shouldBeSameInstanceAs(cleanup)
                else -> {
                    assertFailsWith<MarkerFailure> {
                        rows.collect { if (boundary == "collector") throw primary }
                    }.shouldBeSameInstanceAs(primary)
                    primary.suppressed.any { it === cleanup }.shouldBeTrue()
                }
            }
            fixture.assertReleased()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["query", "beforeNext", "afterNext", "mapper"])
    fun `실제 취소는 블로킹 경계 반환 후 매핑과 방출을 중단한다`(boundary: String) = runSuspendIO {
        Fixture().use { fixture ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val delivered = AtomicInteger()
            val gate = {
                entered.countDown()
                check(release.await(5.seconds)) { "test gate timed out" }
            }
            if (boundary == "beforeNext") fixture.observed.beforeNext = gate
            if (boundary == "afterNext") fixture.observed.afterNext = gate
            val job = launch {
                queryFlow(
                    fixture.database,
                    query = {
                        if (boundary == "query") gate()
                        Numbers.selectAll().limit(10)
                    },
                    mapper = {
                        if (boundary == "mapper") gate()
                        it[Numbers.number]
                    },
                ).collect { delivered.incrementAndGet() }
            }
            try {
                await atMost 5.seconds withPollInterval 100.milliseconds untilSuspending {
                    entered.count == 0L
                }
                job.cancel()
            } finally {
                release.countDown()
                job.cancelAndJoin()
            }
            job.isCancelled.shouldBeTrue()
            delivered.get() shouldBeEqualTo 0

            if (boundary == "query") fixture.observed.executed.get() shouldBeEqualTo 0
            fixture.assertReleased()
            fixture.observed.beforeNext = {}
            fixture.observed.afterNext = {}
            fixture.rows().take(1).toList() shouldBeEqualTo listOf(0L)
            fixture.assertReleased()
        }
    }

    @Test
    fun `느린 소비자 앞에서 생산자는 한 행만 더 매핑하고 취소하면 반환한다`() = runSuspendIO {
        Fixture().use { fixture ->
            val received = CompletableDeferred<Unit>()
            val secondMapped = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val mapped = AtomicInteger()

            val job = launch {
                queryFlow(
                    fixture.database,
                    query = { Numbers.selectAll().limit(10) },
                    mapper = {
                        if (mapped.incrementAndGet() == 2) secondMapped.complete(Unit)
                        it[Numbers.number]
                    }
                ).collect {
                    received.complete(Unit)
                    release.await()
                }
            }

            try {
                received.await()
                secondMapped.await()
                // 첫 행을 소비자가 붙잡고 있는 동안 두 번째 행의 rendezvous send가 대기한다.
                fixture.observed.next.get() shouldBeEqualTo 2
            } finally {
                job.cancel()
                release.complete(Unit)
                job.cancelAndJoin()
            }
            mapped.get() shouldBeEqualTo 2
            fixture.assertReleased()
        }
    }

    private data class ProbeOutcome(
        val attempt: Int,
        val elapsedMillis: Long,
        val emitted: Int,
        val values: List<Long>?,
        val failure: Throwable?,
    ) {
        fun summary(): String =
            "attempt=$attempt elapsedMillis=$elapsedMillis emitted=$emitted " +
                    "rows=${values?.size ?: 0} failure=${failure?.javaClass?.simpleName ?: "none"}"
    }

    private data class ConnectOutcome(
        val attempt: Int,
        val elapsedMillis: Long,
        val failure: SQLException?,
    ) {
        fun summary(): String =
            "attempt=$attempt elapsedMillis=$elapsedMillis failure=${failure?.javaClass?.simpleName ?: "none"}"
    }

    private fun delayedRows(
        fixture: Fixture,
        limit: Int,
        onMap: () -> Unit = {},
    ) = queryFlow(
        fixture.database,
        query = {
            val sleepEachRow = CustomFunction(
                "sleepEachRow",
                LongColumnType(),
                decimalLiteral("1".toBigDecimal()),
            )
            Numbers
                .select(sleepEachRow, Numbers.number)
                .limit(limit)
        },
        mapper = {
            onMap()
            it[Numbers.number]
        },
    )
}

class ClickHouseV2BlockingCancellationTest: AbstractClickHouseTest() {
    @Test
    fun `V2 blocking ResultSet next 취소는 유한하게 정리하고 연결을 재사용한다`() = runSuspendIO {
        BlockingClickHouseHttpServer().use { server ->
            ClickHouseQueryLifecycleTest.Fixture(
                connectionUrl = "jdbc:clickhouse://127.0.0.1:${server.port}/default?socket_timeout=200&compress=0",
            ).use { fixture ->
                fun blockingQuery() = object: Query(ClickHouseQueryLifecycleTest.Numbers.selectAll().set, null) {
                    override fun prepareSQL(builder: QueryBuilder): String =
                        "SELECT number FROM system.numbers LIMIT 1"
                }

                val job = launch {
                    queryFlow(
                        fixture.database,
                        query = { blockingQuery() },
                        mapper = { it[ClickHouseQueryLifecycleTest.Numbers.number] },
                    ).toList()
                }.log("Job")

                try {
                    await atMost 5.seconds withPollInterval 20.milliseconds untilSuspending {
                        fixture.observed.nextInFlight.get() == 1
                    }
                    val started = System.nanoTime()
                    job.cancel()
                    job.joinUntil(3.seconds)
                    ((System.nanoTime() - started) / 1_000_000) shouldBeLessThan 3_000L
                } finally {
                    job.cancelAndJoin()
                }

                fixture.observed.nextInFlight.get() shouldBeEqualTo 0
                fixture.assertReleased()
                fixture.rows(limit = 1).toList() shouldBeEqualTo listOf(0L)
                fixture.assertReleased()
                check(server.queryRequestCount == 2) {
                    "queryRequests=${server.queryRequestCount}, requests=${server.requestLines}"
                }
            }
        }
    }
}
