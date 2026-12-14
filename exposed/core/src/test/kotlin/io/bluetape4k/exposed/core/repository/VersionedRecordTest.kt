package io.bluetape4k.exposed.core.repository

import io.bluetape4k.assertions.shouldBeEqualTo
import org.junit.jupiter.api.Test

class VersionedRecordTest {

    private data class IntRecord(
        override val version: Int,
    ): VersionedRecord<Int>

    private data class LongRecord(
        override val version: Long,
    ): VersionedRecord<Long>

    @Test
    fun `versioned record exposes comparable version values`() {
        IntRecord(version = 3).version shouldBeEqualTo 3
        LongRecord(version = 7L).version shouldBeEqualTo 7L
    }
}
