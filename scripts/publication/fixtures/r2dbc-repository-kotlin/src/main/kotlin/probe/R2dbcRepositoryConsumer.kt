package probe

import io.bluetape4k.exposed.r2dbc.repository.LongR2dbcRepository

fun main() {
    check(LongR2dbcRepository::class.qualifiedName == "io.bluetape4k.exposed.r2dbc.repository.LongR2dbcRepository")
}
