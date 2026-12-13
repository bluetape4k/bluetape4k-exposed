package io.bluetape4k.exposed.core.repository

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import org.junit.jupiter.api.Test

class OptimisticLockExceptionTest {

    @Test
    fun `conflict exception exposes optimistic locking details`() {
        val exception = OptimisticLockConflictException(
            entityId = 42L,
            expectedVersion = 3,
            actualVersion = 4,
        )

        exception.entityId shouldBeEqualTo 42L
        exception.expectedVersion shouldBeEqualTo 3
        exception.actualVersion shouldBeEqualTo 4
        exception.message shouldBeEqualTo
            "Optimistic lock conflict for entity 42: expected version 3, actual version 4"
        assertFailsWith<OptimisticLockException> {
            throw exception
        }
    }

    @Test
    fun `missing row exception identifies the requested entity`() {
        val exception = OptimisticLockMissingRowException(entityId = "missing-1")

        exception.entityId shouldBeEqualTo "missing-1"
        exception.message shouldBeEqualTo "Optimistic update target does not exist: missing-1"
    }
}
