package io.bluetape4k.exposed.mysql8.vector

import io.bluetape4k.utils.ShutdownQueue
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.DockerImageName
import java.nio.file.Files
import java.nio.file.Path

/** MySQL 9+ native VECTOR 테스트 전용 typed container와 JDBC database wrapper입니다. */
object MysqlVectorTestFixture {

    private const val DEFAULT_IMAGE = "mysql:9.0"
    private const val REPORT_DIRECTORY_ENV = "MYSQL_VECTOR_REPORT_DIR"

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

    /** 이미지 식별자와 `SELECT VERSION()` 결과를 자격 증명 없이 테스트 artifact로 남깁니다. */
    fun writeCapabilityReport(version: String) {
        val reportDirectory = Path.of(
            System.getenv(REPORT_DIRECTORY_ENV) ?: "build/reports/mysql-vector"
        )
        Files.createDirectories(reportDirectory)

        val safeVersion = version.lineSequence().firstOrNull().orEmpty()
        val report = "image=${System.getenv("MYSQL_VECTOR_IMAGE") ?: DEFAULT_IMAGE}\n" +
            "version=$safeVersion\n"
        Files.writeString(reportDirectory.resolve("capability.txt"), report)
    }
}
