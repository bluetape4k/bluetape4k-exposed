package io.bluetape4k.exposed.r2dbc.dao

import io.r2dbc.spi.IsolationLevel
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.r2dbc.transactions.transactionManager

/**
 * 호출자가 소유한 [R2dbcDatabase]에서 Exposed R2DBC DAO 트랜잭션을 실행하는 경계입니다.
 *
 * 이 helper는 [suspendTransaction]에 위임하며 다음 자원을 생성·등록·종료하지 않습니다.
 *
 * - `ConnectionFactory` 또는 connection pool
 * - [R2dbcDatabase]와 Exposed의 데이터베이스 등록
 * - 애플리케이션의 dispatcher와 shutdown hook
 *
 * 따라서 애플리케이션이 [database]의 생명 주기와 종료 시점을 계속 소유합니다. Exposed의
 * 중첩 트랜잭션, retry, rollback, 취소 시 연결 반환 계약은 그대로 유지됩니다. DAO Entity와
 * 관계 `Flow`는 [withTransaction]의 [statement] 안에서 소비해야 하며, 트랜잭션 밖에서
 * 사용할 값은 호출자가 materialize해야 합니다.
 *
 * JetBrains Exposed R2DBC DAO API가 실험 기능이므로 patch 버전에서도 호환성이 깨질 수
 * 있습니다. 이 API를 사용하는 호출자는 [ExperimentalR2dbcDaoApi]에 opt-in해야 합니다.
 *
 * @param database transaction을 실행할 caller-owned database
 */
@ExperimentalR2dbcDaoApi
public class ExposedR2dbcDaoSupport(
    /** transaction과 연결에 사용할 caller-owned database입니다. 이 클래스가 닫지 않습니다. */
    public val database: R2dbcDatabase,
) {
    /**
     * [statement]를 [database]의 caller-owned transaction 안에서 실행합니다.
     *
     * [statement]가 정상적으로 끝나면 결과를 반환하고, 예외나 취소가 발생하면 Exposed가
     * rollback과 연결 반환을 수행한 뒤 원래 예외를 전파합니다. 이 메서드는 [database]나
     * pool을 닫지 않으므로 같은 database로 후속 transaction을 실행할 수 있습니다.
     * DAO 관계 `Flow`를 반환해야 하는 경우에는 [statement] 안에서 `toList()` 또는 `count()`로
     * 수집하고, cursor-backed [Flow]를 transaction 밖으로 넘기지 마세요.
     *
     * @param transactionIsolation transaction 격리 수준. `null`이면 Exposed 기본값을 사용합니다.
     * @param readOnly 읽기 전용 transaction 여부입니다. 인자를 생략하면 [database]의
     * `transactionManager.defaultReadOnly`를 상속합니다.
     * @param statement 현재 [R2dbcTransaction] 수신 객체에서 실행할 DAO 작업입니다.
     * @return [statement]가 반환한 값
     */
    public suspend fun <T> withTransaction(
        transactionIsolation: IsolationLevel? = null,
        readOnly: Boolean = database.transactionManager.defaultReadOnly,
        statement: suspend R2dbcTransaction.() -> T,
    ): T = suspendTransaction(
        db = database,
        transactionIsolation = transactionIsolation,
        readOnly = readOnly,
        statement = statement,
    )
}
