package io.bluetape4k.exposed.r2dbc.dao

import io.r2dbc.spi.IsolationLevel
import org.jetbrains.exposed.v1.dao.r2dbc.ExperimentalR2dbcDaoApi
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase
import org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction

/**
 * 호출자가 소유한 [R2dbcDatabase]에서 Exposed R2DBC DAO 트랜잭션을 실행한다.
 *
 * 이 helper는 [suspendTransaction]에 위임만 하며 [database]의 `ConnectionFactory`, pool 또는
 * 데이터베이스 등록을 생성하거나 종료하지 않는다. 애플리케이션이 해당 자원의 생명 주기와
 * 종료 시점을 소유해야 한다.
 *
 * Exposed의 중첩 트랜잭션, retry, rollback, 취소 시 자원 정리 계약은 그대로 유지된다.
 * DAO entity 또는 관계 `Flow`는 [statement] 안에서 소비해야 한다.
 *
 * JetBrains Exposed R2DBC DAO API가 실험 기능이므로 patch 버전에서도 호환성이 깨질 수 있다.
 * 이 API를 사용하는 호출자는 [ExperimentalR2dbcDaoApi]에 opt-in해야 한다.
 */
@ExperimentalR2dbcDaoApi
public class ExposedR2dbcDaoSupport(
    /** 트랜잭션과 연결에 사용할 호출자 소유 데이터베이스. */
    public val database: R2dbcDatabase,
) {
    /**
     * [statement]를 [database]의 caller-owned 트랜잭션 안에서 실행한다.
     *
     * 예외나 취소가 발생하면 Exposed가 rollback 및 연결 반환을 수행하고 원래 예외를 다시
     * 전달한다. 이 메서드는 데이터베이스나 pool을 닫지 않으므로 같은 [database]로 후속
     * 트랜잭션을 실행할 수 있다.
     *
     * @param transactionIsolation 트랜잭션 격리 수준. `null`이면 Exposed 기본값을 사용한다.
     * @param readOnly 읽기 전용 트랜잭션 여부.
     * @param statement 현재 [R2dbcTransaction] 수신 객체에서 실행할 DAO 작업.
     */
    public suspend fun <T> withTransaction(
        transactionIsolation: IsolationLevel? = null,
        readOnly: Boolean = false,
        statement: suspend R2dbcTransaction.() -> T,
    ): T = suspendTransaction(
        db = database,
        transactionIsolation = transactionIsolation,
        readOnly = readOnly,
        statement = statement,
    )
}
