package io.bluetape4k.exposed.mysql8.vector

import org.jetbrains.exposed.v1.core.InternalApi
import org.jetbrains.exposed.v1.core.vendors.MysqlDialect
import org.jetbrains.exposed.v1.core.transactions.currentTransactionOrNull

/** 현재 Exposed transaction에서 MySQL native `VECTOR`를 사용할 수 있는지 검사합니다. */
public object MysqlVectorSupport {

    /** native `VECTOR`를 지원하는 최소 MySQL major version입니다. */
    public const val MINIMUM_MAJOR_VERSION: Int = 9

    /** native `VECTOR`를 지원하는 최소 MySQL minor version입니다. */
    public const val MINIMUM_MINOR_VERSION: Int = 0

    /** active transaction이 MySQL 9.0 이상이면 `true`를 반환합니다. */
    public fun isSupported(): Boolean = currentDatabaseIsSupported()

    /** 지원되지 않는 dialect, version 또는 transaction 상태를 즉시 실패시킵니다. */
    public fun requireSupported() {
        check(isSupported()) {
            "MySQL native VECTOR requires an active MySQL transaction on server version 9.0 or newer"
        }
    }
}

@OptIn(InternalApi::class)
private fun currentDatabaseIsSupported(): Boolean {
    val transaction = currentTransactionOrNull() ?: return false
    val database = transaction.db
    return database.dialect is MysqlDialect &&
        database.version.covers(
            MysqlVectorSupport.MINIMUM_MAJOR_VERSION,
            MysqlVectorSupport.MINIMUM_MINOR_VERSION,
        )
}
