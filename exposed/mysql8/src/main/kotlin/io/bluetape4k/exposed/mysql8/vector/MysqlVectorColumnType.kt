package io.bluetape4k.exposed.mysql8.vector

import org.jetbrains.exposed.v1.core.FloatVectorColumnType
import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.VectorFormat
import org.jetbrains.exposed.v1.core.statements.api.PreparedStatementApi
import org.jetbrains.exposed.v1.core.statements.api.RowApi

/**
 * Exposed native `FloatVectorColumnType`에 MySQL 9+ capability guard를 추가하는 내부 adapter입니다.
 *
 * 직렬화, literal 형식, binary binding과 result decoding은 Exposed delegate에 위임합니다.
 * 소비자에게는 [Table.mysqlVector]가 반환하는 `Column<FloatArray>`만 공개됩니다.
 */
// IColumnType의 SQL, 바인딩, 결과 변환 경계를 각각 guard해야 하므로 클래스 단위 예외를 둡니다.
@Suppress("TooManyFunctions")
internal class MysqlVectorColumnType(internal val dimensions: Int?) : IColumnType<FloatArray> {

    private val delegate = FloatVectorColumnType(dimensions, VectorFormat.FLOAT32)

    init {
        require(dimensions == null || dimensions > 1) {
            "The specified dimensions must be at minimum 1."
        }
    }

    override var nullable: Boolean
        get() = delegate.nullable
        set(value) {
            delegate.nullable = value
        }

    override fun sqlType(): String {
        MysqlVectorSupport.requireSupported()
        return delegate.sqlType()
    }

    override fun valueFromDB(value: Any): FloatArray? {
        MysqlVectorSupport.requireSupported()
        return delegate.valueFromDB(value)
    }

    override fun valueToDB(value: FloatArray?): Any? {
        MysqlVectorSupport.requireSupported()
        value?.let(::requireMatchingDimension)
        return delegate.valueToDB(value)
    }

    override fun notNullValueToDB(value: FloatArray): Any {
        MysqlVectorSupport.requireSupported()
        requireMatchingDimension(value)
        return delegate.notNullValueToDB(value)
    }

    override fun valueToString(value: FloatArray?): String {
        MysqlVectorSupport.requireSupported()
        return delegate.valueToString(value)
    }

    override fun nonNullValueToString(value: FloatArray): String {
        MysqlVectorSupport.requireSupported()
        requireMatchingDimension(value)
        return delegate.nonNullValueToString(value)
    }

    override fun valueAsDefaultString(value: FloatArray?): String {
        MysqlVectorSupport.requireSupported()
        return delegate.valueAsDefaultString(value)
    }

    override fun nonNullValueAsDefaultString(value: FloatArray): String {
        MysqlVectorSupport.requireSupported()
        requireMatchingDimension(value)
        return delegate.nonNullValueAsDefaultString(value)
    }

    override fun readObject(rs: RowApi, index: Int): Any? {
        MysqlVectorSupport.requireSupported()
        return delegate.readObject(rs, index)
    }

    override fun setParameter(stmt: PreparedStatementApi, index: Int, value: Any?) {
        MysqlVectorSupport.requireSupported()
        (value as? FloatArray)?.let(::requireMatchingDimension)
        delegate.setParameter(stmt, index, value)
    }

    override fun validateValueBeforeUpdate(value: FloatArray?) {
        MysqlVectorSupport.requireSupported()
        value?.let(::requireMatchingDimension)
        delegate.validateValueBeforeUpdate(value)
    }

    override fun parameterMarker(value: FloatArray?): String {
        MysqlVectorSupport.requireSupported()
        return delegate.parameterMarker(value)
    }

    override fun toString(): String = delegate.toString()

    private fun requireMatchingDimension(value: FloatArray) {
        val expected = dimensions ?: return
        require(value.size == expected) {
            "VECTOR dimension mismatch: expected $expected but was ${value.size}"
        }
    }
}
