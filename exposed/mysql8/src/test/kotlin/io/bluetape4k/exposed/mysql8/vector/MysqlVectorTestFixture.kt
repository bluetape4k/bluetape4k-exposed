package io.bluetape4k.exposed.mysql8.vector

import io.bluetape4k.utils.ShutdownQueue
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.DockerImageName

/** MySQL 9+ native VECTOR 테스트 전용 typed container와 JDBC database wrapper입니다. */
object MysqlVectorTestFixture {

    private const val DEFAULT_IMAGE = "mysql:9.0"

    val container: MySQLContainer by lazy {
        MySQLContainer(
            DockerImageName.parse(System.getenv("MYSQL_VECTOR_IMAGE") ?: DEFAULT_IMAGE)
        ).withDatabaseName("bluetape_vector")
            .withUsername("test")
            .withPassword("test")
            .also {
                it.start()
                ShutdownQueue.register(it)
            }
    }
}
