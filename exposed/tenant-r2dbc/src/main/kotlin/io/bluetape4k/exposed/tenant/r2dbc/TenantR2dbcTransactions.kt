package io.bluetape4k.exposed.tenant.r2dbc

import org.jetbrains.exposed.v1.r2dbc.R2dbcTransaction
import org.jetbrains.exposed.v1.r2dbc.transactions.suspendTransaction

/**
 * tenant의 명시적인 Exposed database에서 transaction을 실행합니다.
 *
 * 이 helper는 Exposed의 전역 primary database를 사용하지 않으며, registry lookup과
 * transaction lifecycle을 호출자 block에 그대로 위임합니다.
 */
public suspend fun <K: Any, T> TenantR2dbcResourceRegistry<K>.withTenantTransaction(
    tenant: K,
    block: suspend R2dbcTransaction.() -> T,
): T = suspendTransaction(db = databaseFor(tenant)) { block() }
