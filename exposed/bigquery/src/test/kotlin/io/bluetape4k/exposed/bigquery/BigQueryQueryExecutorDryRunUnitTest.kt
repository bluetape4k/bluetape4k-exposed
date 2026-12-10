package io.bluetape4k.exposed.bigquery

import com.google.api.services.bigquery.Bigquery
import com.google.api.services.bigquery.Bigquery.Jobs
import com.google.api.services.bigquery.model.ErrorProto
import com.google.api.services.bigquery.model.QueryRequest
import com.google.api.services.bigquery.model.QueryResponse
import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeSameInstanceAs
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldContain
import io.bluetape4k.assertions.shouldNotBeNull
import io.bluetape4k.assertions.shouldNotContain
import io.bluetape4k.exposed.bigquery.domain.Events
import io.bluetape4k.junit5.coroutines.runSuspendIO
import io.bluetape4k.logging.KLogging
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.asCoroutineDispatcher
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/** [BigQueryQueryExecutor]의 dry-run sync/suspend 진입점 계약을 검증합니다. */
class BigQueryQueryExecutorDryRunUnitTest {

    companion object: KLogging() {
        private val sqlGenDb: Database = Database.connect(
            url = "jdbc:h2:mem:bq_executor_dry_run_unit;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
        )
    }

    private val bq = mockk<Bigquery>(relaxed = true)
    private val jobs = mockk<Jobs>(relaxed = true)
    private val queryCall = mockk<Jobs.Query>(relaxed = true)

    @BeforeEach
    fun setUpMocks() {
        clearMocks(bq, jobs, queryCall)
        every { bq.jobs() } returns jobs
        every { jobs.query(any(), any()) } returns queryCall
    }

    @Test
    fun `dryRun은 생성 SQL과 dryRun 요청을 QueryResponse로 반환한다`() {
        val request = slot<QueryRequest>()
        val expected = QueryResponse().setJobComplete(true)
        every { jobs.query(any(), capture(request)) } returns queryCall
        every { queryCall.execute() } returns expected

        val executor = newExecutor()
        val response = executor.dryRun()

        response shouldBeSameInstanceAs expected
        request.captured.dryRun.shouldBeTrue()
        request.captured.query.shouldNotBeNull() shouldContain "SELECT"
        request.captured.query shouldContain "FROM"
        verify(exactly = 1) { jobs.query("proj", any()) }
    }

    @Test
    fun `dryRunSuspending은 sync와 같은 요청을 dispatcher에서 실행한다`() = runSuspendIO {
        val request = slot<QueryRequest>()
        val expected = QueryResponse().setJobComplete(true)
        val executionThreads = ConcurrentLinkedQueue<String>()
        every { jobs.query(any(), capture(request)) } returns queryCall
        every { queryCall.execute() } answers {
            executionThreads += Thread.currentThread().name
            expected
        }

        val syncExecutor = newExecutor(
            BigQueryQueryOptions(location = "US", labels = mapOf("workload" to "dry-run")),
        )
        syncExecutor.dryRun()
        val syncRequest = request.captured

        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "bigquery-dry-run-dispatcher")
        }.asCoroutineDispatcher()
        try {
            val context = BigQueryContext(
                bigquery = bq,
                projectId = "proj",
                datasetId = "ds",
                sqlGenDb = sqlGenDb,
                dispatcher = dispatcher,
            )
            val suspendExecutor = with(context) {
                Events.selectAll()
                    .where { Events.region eq "kr" }
                    .withBigQuery(BigQueryQueryOptions(location = "US", labels = mapOf("workload" to "dry-run")))
            }

            val response = suspendExecutor.dryRunSuspending()
            val suspendRequest = request.captured

            response shouldBeSameInstanceAs expected
            suspendRequest.dryRun.shouldBeTrue()
            suspendRequest.query shouldBeEqualTo syncRequest.query
            suspendRequest.location shouldBeEqualTo syncRequest.location
            suspendRequest.labels shouldBeEqualTo syncRequest.labels
            executionThreads.last() shouldContain "bigquery-dry-run-dispatcher"
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun `dryRun과 dryRunSuspending은 BigQuery 오류를 동일한 예외로 전파한다`() = runSuspendIO {
        val errorResponse = QueryResponse()
            .setJobComplete(true)
            .setErrors(listOf(ErrorProto().setReason("invalidQuery").setMessage("secret query detail")))
        every { queryCall.execute() } returns errorResponse

        val syncFailure = assertFailsWith<BigQueryQueryException> {
            newExecutor().dryRun()
        }
        val suspendFailure = assertFailsWith<BigQueryQueryException> {
            newExecutor().dryRunSuspending()
        }

        syncFailure.message.shouldNotBeNull() shouldContain "reasons=invalidQuery"
        syncFailure.message shouldNotContain "secret query detail"
        suspendFailure.message.shouldNotBeNull() shouldContain "reasons=invalidQuery"
        suspendFailure.message shouldNotContain "secret query detail"
        verify(exactly = 2) { queryCall.execute() }
    }

    private fun newExecutor(options: BigQueryQueryOptions = BigQueryQueryOptions()): BigQueryQueryExecutor =
        with(BigQueryContext(bq, "proj", "ds", sqlGenDb)) {
            Events.selectAll()
                .where { Events.region eq "kr" }
                .withBigQuery(options)
        }
}
