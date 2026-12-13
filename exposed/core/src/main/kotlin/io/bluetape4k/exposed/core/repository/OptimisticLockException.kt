package io.bluetape4k.exposed.core.repository

/**
 * 낙관적 잠금 갱신이 완료되지 않았음을 나타내는 기본 예외입니다.
 *
 * 이 예외는 호출자가 소유한 transaction의 rollback이나 retry를 수행하지 않습니다.
 * 호출자는 [entityId]를 사용해 최신 데이터를 다시 조회하고, 필요한 경우 명시적으로
 * rollback한 뒤 재시도해야 합니다.
 *
 * @property entityId 갱신을 시도한 엔티티의 기본 키
 */
open class OptimisticLockException(
    val entityId: Any,
    message: String,
    cause: Throwable? = null,
): IllegalStateException(message, cause)

/**
 * 기준 version이 이미 변경되어 낙관적 갱신이 거부되었음을 나타냅니다.
 *
 * @property expectedVersion 호출자가 읽은 기준 version
 * @property actualVersion 실패 진단 중 같은 ID에서 관찰한 version. MySQL에서는 `SELECT FOR UPDATE`로 현재 version을
 * 조회하며, 다른 dialect는 호출 transaction의 isolation level에 따른 값을 반환할 수 있습니다.
 */
class OptimisticLockConflictException(
    entityId: Any,
    val expectedVersion: Any,
    val actualVersion: Any,
): OptimisticLockException(
    entityId = entityId,
    message = "Optimistic lock conflict for entity $entityId: " +
        "expected version $expectedVersion, actual version $actualVersion",
)

/**
 * 낙관적 갱신 대상 ID가 더 이상 존재하지 않음을 나타냅니다.
 */
class OptimisticLockMissingRowException(
    entityId: Any,
): OptimisticLockException(
    entityId = entityId,
    message = "Optimistic update target does not exist: $entityId",
)
