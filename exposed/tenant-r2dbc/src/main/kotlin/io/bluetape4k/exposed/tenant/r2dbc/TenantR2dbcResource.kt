package io.bluetape4k.exposed.tenant.r2dbc

import io.r2dbc.spi.ConnectionFactory
import org.jetbrains.exposed.v1.r2dbc.R2dbcDatabase

/**
 * 하나의 tenant가 사용하는 R2DBC connection factory와 Exposed database의 묶음입니다.
 *
 * 이 view는 lifecycle lease가 아니므로 resource의 종료는
 * [TenantR2dbcResourceRegistry]가 담당합니다. 호출자는 registry를 닫기 전에 새 작업을
 * 차단하고 진행 중인 transaction을 정리해야 합니다.
 */
public interface TenantR2dbcResource {
    /** tenant 전용 R2DBC connection factory입니다. 직접 종료하지 않습니다. */
    public val connectionFactory: ConnectionFactory

    /** [connectionFactory]에 연결된 Exposed R2DBC database handle입니다. */
    public val database: R2dbcDatabase
}
