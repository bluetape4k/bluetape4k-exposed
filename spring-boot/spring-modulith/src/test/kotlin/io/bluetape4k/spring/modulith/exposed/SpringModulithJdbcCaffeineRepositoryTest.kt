package io.bluetape4k.spring.modulith.exposed

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeNull
import io.bluetape4k.assertions.shouldBeTrue
import io.bluetape4k.assertions.shouldHaveSize
import io.bluetape4k.assertions.shouldNotContain
import io.bluetape4k.concurrent.await
import io.bluetape4k.exposed.cache.CacheWriteMode
import io.bluetape4k.exposed.cache.LocalCacheConfig
import io.bluetape4k.exposed.tests.AbstractExposedTest
import io.bluetape4k.exposed.tests.TestDB
import io.bluetape4k.logging.KLogging
import io.bluetape4k.logging.debug
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.until
import org.awaitility.kotlin.withPollInterval
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.statements.BatchInsertStatement
import org.jetbrains.exposed.v1.core.statements.UpdateStatement
import org.jetbrains.exposed.v1.javatime.CurrentTimestamp
import org.jetbrains.exposed.v1.javatime.timestamp
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.spring7.transaction.SpringTransactionManager
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.beans.factory.getBean
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.modulith.events.core.EventSerializer
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.utility.Base58
import org.slf4j.LoggerFactory
import java.io.Serializable
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import javax.sql.DataSource
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SpringModulithJdbcCaffeineRepositoryTest: AbstractExposedTest() {

    companion object: KLogging() {
        @JvmStatic
        fun enabledDialects(): Set<TestDB> = setOf(TestDB.H2_MYSQL)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("enabledDialects")
    fun `write-through publishes through real Spring application event path`(testDB: TestDB) {
        withApplicationContext(testDB, CacheWriteMode.WRITE_THROUGH) { context ->
            val repository = context.getBean<CacheActorRepository>()
            val listenerState = context.getBean<CacheActorListenerState>()
            val txManager = context.getBean<PlatformTransactionManager>("springTransactionManager")

            val actor = repository.findAllFromDb(emptyList()).let {
                transaction {
                    repository.table.selectAll()
                        .first()
                        .let { row ->
                            with(repository) { row.toEntity() }
                        }
                }
            }
            val updated = actor.copy(name = "event-write-through")

            TransactionTemplate(txManager).executeWithoutResult {
                repository.put(actor.id, updated)
            }

            listenerState.receivedLatch.await(5.seconds).shouldBeTrue()
            listenerState.events shouldHaveSize 1
            listenerState.events.single().actorId shouldBeEqualTo actor.id
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("enabledDialects")
    fun `write-behind publishes through real Spring application event path after flush`(testDB: TestDB) {
        withApplicationContext(testDB, CacheWriteMode.WRITE_BEHIND) { context ->
            val repository = context.getBean<CacheActorRepository>()
            val listenerState = context.getBean<CacheActorListenerState>()

            val actor = transaction {
                repository.table.selectAll()
                    .first().let { row ->
                        with(repository) { row.toEntity() }
                    }
            }
            log.debug { "actor=$actor" }
            val updated = actor.copy(name = "event-write-behind")

            repository.put(actor.id, updated)

            listenerState.receivedLatch.await(5.seconds).shouldBeTrue()

            awaitCondition { repository.validateConsistency().queueDepth == 0 }
            listenerState.events shouldHaveSize 1
            listenerState.events.single().actorId shouldBeEqualTo actor.id
        }
    }

    @Test
    fun `mapping and publication failures omit exception details from logs`() {
        val mappingMarker = "spring-modulith-mapping-sensitive-marker"
        val publicationMarker = "spring-modulith-publication-sensitive-marker"
        val logger = LoggerFactory.getLogger(SpringModulithJdbcCaffeineRepository::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply {
            context = logger.loggerContext
            start()
        }
        logger.addAppender(appender)

        try {
            val table = CacheActorTable("CACHE_ACTOR_LOG_${System.nanoTime()}".take(48))
            val config = LocalCacheConfig(
                keyPrefix = "spring-modulith-log-test",
                writeMode = CacheWriteMode.WRITE_THROUGH,
            )
            val record = CacheActorRecord(id = 1L, name = "sentinel")
            val mappingFailureRepository = CacheActorRepository(
                table = table,
                config = config,
                events = ApplicationEventPublisher { _ -> },
                transactionOperations = null,
                eventFactory = { _, _ -> throw IllegalStateException(mappingMarker) },
            )
            val publicationFailureRepository = CacheActorRepository(
                table = table,
                config = config,
                events = ApplicationEventPublisher { _ -> throw IllegalStateException(publicationMarker) },
                transactionOperations = null,
            )

            mappingFailureRepository.publishAfterPersistedForTest(record.id, record)
            publicationFailureRepository.publishAfterPersistedForTest(record.id, record)

            val failureLogs = appender.list.filter { it.formattedMessage.contains("Cache event") }
            failureLogs shouldHaveSize 2
            failureLogs.forEach { event ->
                event.formattedMessage shouldNotContain mappingMarker
                event.formattedMessage shouldNotContain publicationMarker
                event.throwableProxy.shouldBeNull()
            }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    private fun withApplicationContext(
        testDB: TestDB,
        writeMode: CacheWriteMode,
        block: (ConfigurableApplicationContext) -> Unit,
    ) {
        val tableName = "CACHE_ACTOR_${writeMode.name}_${System.nanoTime()}".take(48)

        SpringApplicationBuilder(TestConfig::class.java)
            .web(WebApplicationType.NONE)
            .properties(
                mapOf(
                    "spring.application.name" to "cache-event-${testDB.name.lowercase()}-test",
                    "spring.datasource.url" to testDB.connection(),
                    "spring.datasource.driver-class-name" to testDB.driver,
                    "spring.datasource.username" to testDB.user,
                    "spring.datasource.password" to testDB.pass,
                    "bluetape4k.spring.modulith.exposed.table-name" to "EVENT_PUBLICATION_${Base58.randomString(8)}",
                    "bluetape4k.spring.modulith.exposed.initialize-schema" to "true",
                    "test.cache.actor.table-name" to tableName,
                    "test.cache.actor.write-mode" to writeMode.name,
                )
            )
            .run()
            .use(block)
    }

    @Configuration
    @EnableAutoConfiguration(
        excludeName = [
            "org.jetbrains.exposed.v1.spring.boot4.autoconfigure.ExposedAutoConfiguration",
            "org.springframework.boot.data.jdbc.autoconfigure.DataJdbcRepositoriesAutoConfiguration",
        ]
    )
    class TestConfig {

        @Bean
        fun dataSource(environment: Environment): DataSource {
            val config = HikariConfig().apply {
                jdbcUrl = environment.getRequiredProperty("spring.datasource.url")
                driverClassName = environment.getRequiredProperty("spring.datasource.driver-class-name")
                username = environment.getRequiredProperty("spring.datasource.username")
                password = environment.getRequiredProperty("spring.datasource.password")
                maximumPoolSize = 4
            }
            return HikariDataSource(config)
        }

        @Bean("springTransactionManager")
        fun springTransactionManager(dataSource: DataSource): PlatformTransactionManager =
            SpringTransactionManager(dataSource, DatabaseConfig {}, false)

        @Bean
        fun eventSerializer(): EventSerializer = CacheEventSerializer()

        @Bean
        fun cacheActorTable(environment: Environment): CacheActorTable =
            CacheActorTable(environment.getRequiredProperty("test.cache.actor.table-name"))

        @Bean
        fun cacheActorSchemaInitializer(table: CacheActorTable): SmartInitializingSingleton =
            SmartInitializingSingleton {
                transaction {
                    SchemaUtils.create(table)
                    table.insert {
                        it[name] = "initial"
                    }
                }
            }

        @Bean
        fun cacheActorRepository(
            environment: Environment,
            table: CacheActorTable,
            events: org.springframework.context.ApplicationEventPublisher,
            txManager: PlatformTransactionManager,
        ): CacheActorRepository = CacheActorRepository(
            table = table,
            config = LocalCacheConfig(
                keyPrefix = "spring-modulith-cache-event-test",
                writeMode = CacheWriteMode.valueOf(environment.getRequiredProperty("test.cache.actor.write-mode")),
                writeBehindBatchSize = 1,
                writeBehindQueueCapacity = 16,
            ),
            events = events,
            transactionOperations = TransactionTemplate(txManager),
        )

        @Bean
        fun cacheActorListenerState(): CacheActorListenerState =
            CacheActorListenerState()

        @Bean
        fun cacheActorListener(state: CacheActorListenerState): CacheActorListener =
            CacheActorListener(state)
    }

    class CacheActorTable(tableName: String): LongIdTable(tableName) {
        val name = varchar("name", 80)
        val updatedAt = timestamp("updated_at").defaultExpression(CurrentTimestamp)
    }

    data class CacheActorRecord(
        val id: Long,
        val name: String,
        val updatedAt: Instant = Instant.now(),
    ): Serializable {
        companion object {
            private const val serialVersionUID: Long = 125181816558894574L
        }
    }

    data class CacheActorUpdatedEvent(
        val actorId: Long,
    ): Serializable {
        companion object {
            private const val serialVersionUID: Long = 6750798894544568113L
        }
    }

    class CacheActorRepository(
        override val table: CacheActorTable,
        config: LocalCacheConfig,
        events: org.springframework.context.ApplicationEventPublisher,
        transactionOperations: TransactionTemplate?,
        private val eventFactory: (Long, CacheActorRecord) -> Any? = { id, _ -> CacheActorUpdatedEvent(actorId = id) },
    ): SpringModulithJdbcCaffeineRepository<Long, CacheActorRecord>(
        config,
        events,
        transactionOperations,
    ) {
        override fun ResultRow.toEntity(): CacheActorRecord =
            CacheActorRecord(
                id = this[table.id].value,
                name = this[table.name],
                updatedAt = this[table.updatedAt],
            )

        override fun UpdateStatement.updateEntity(entity: CacheActorRecord) {
            this[this@CacheActorRepository.table.name] = entity.name
        }

        override fun BatchInsertStatement.insertEntity(entity: CacheActorRecord) {
            this[this@CacheActorRepository.table.name] = entity.name
        }

        override fun extractId(entity: CacheActorRecord): Long = entity.id

        override fun toDomainEvent(id: Long, entity: CacheActorRecord): Any? = eventFactory(id, entity)

        fun publishAfterPersistedForTest(id: Long, entity: CacheActorRecord) {
            afterPersisted(id, entity)
        }
    }

    class CacheActorListenerState {
        val receivedLatch = CountDownLatch(1)
        val events = ConcurrentLinkedQueue<CacheActorUpdatedEvent>()
    }

    open class CacheActorListener(
        private val state: CacheActorListenerState,
    ) {

        @ApplicationModuleListener
        open fun on(event: CacheActorUpdatedEvent) {
            state.events += event
            state.receivedLatch.countDown()
        }
    }

    class CacheEventSerializer: EventSerializer {
        override fun serialize(event: Any): Any =
            when (event) {
                is CacheActorUpdatedEvent -> event.actorId.toString()
                else -> event.toString()
            }

        @Suppress("UNCHECKED_CAST")
        override fun <T: Any> deserialize(serialized: Any, type: Class<T>): T =
            CacheActorUpdatedEvent(serialized.toString().toLong()) as T
    }

    private fun awaitCondition(predicate: () -> Boolean) {
        await atMost 5.seconds withPollInterval 100.milliseconds until {
            predicate()
        }
        predicate().shouldBeTrue()
    }
}
