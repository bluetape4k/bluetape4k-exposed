package io.bluetape4k.exposed.mysql8.vector

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.DoubleColumnType
import org.jetbrains.exposed.v1.core.Expression
import org.jetbrains.exposed.v1.core.ExpressionWithColumnType
import org.jetbrains.exposed.v1.core.Function
import org.jetbrains.exposed.v1.core.QueryBuilder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.functions.vector.VectorDistance
import org.jetbrains.exposed.v1.core.functions.vector.VectorDistanceMetric
import org.jetbrains.exposed.v1.core.vectorParam

/** MySQL native `VECTOR` column을 등록합니다. 선언 시에는 transaction을 요구하지 않습니다. */
public fun Table.mysqlVector(name: String, dimensions: Int?): Column<FloatArray> =
    registerColumn(name, MysqlVectorColumnType(dimensions))

/** 두 vector expression 사이의 MySQL distance expression을 생성합니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlVectorDistance(
    target: Expression<FloatArray>,
    metric: VectorDistanceMetric,
): ExpressionWithColumnType<Double> {
    MysqlVectorSupport.requireSupported()
    return GuardedMysqlVectorDistance(this, target, metric)
}

/** vector expression과 값 사이의 MySQL distance expression을 생성합니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlVectorDistance(
    target: FloatArray,
    metric: VectorDistanceMetric,
): ExpressionWithColumnType<Double> = mysqlVectorDistance(vectorParam(target), metric)

/** cosine distance helper입니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlCosineDistance(
    target: Expression<FloatArray>,
): ExpressionWithColumnType<Double> = mysqlVectorDistance(target, VectorDistanceMetric.COSINE)

/** cosine distance helper입니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlCosineDistance(
    target: FloatArray,
): ExpressionWithColumnType<Double> = mysqlVectorDistance(target, VectorDistanceMetric.COSINE)

/** euclidean distance helper입니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlEuclideanDistance(
    target: Expression<FloatArray>,
): ExpressionWithColumnType<Double> = mysqlVectorDistance(target, VectorDistanceMetric.EUCLIDEAN)

/** euclidean distance helper입니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlEuclideanDistance(
    target: FloatArray,
): ExpressionWithColumnType<Double> = mysqlVectorDistance(target, VectorDistanceMetric.EUCLIDEAN)

/** dot-product distance helper입니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlDotDistance(
    target: Expression<FloatArray>,
): ExpressionWithColumnType<Double> = mysqlVectorDistance(target, VectorDistanceMetric.DOT)

/** dot-product distance helper입니다. */
public fun ExpressionWithColumnType<FloatArray>.mysqlDotDistance(
    target: FloatArray,
): ExpressionWithColumnType<Double> = mysqlVectorDistance(target, VectorDistanceMetric.DOT)

private class GuardedMysqlVectorDistance(
    private val expression: Expression<FloatArray>,
    private val targetExpression: Expression<FloatArray>,
    private val metric: VectorDistanceMetric,
) : Function<Double>(DoubleColumnType()) {

    override fun toQueryBuilder(queryBuilder: QueryBuilder) {
        MysqlVectorSupport.requireSupported()
        VectorDistance(expression, targetExpression, metric).toQueryBuilder(queryBuilder)
    }
}
