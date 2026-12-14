package io.bluetape4k.exposed.core.repository

/**
 * 낙관적 갱신에 사용할 읽기 전용 version 값을 제공하는 레코드 계약입니다.
 *
 * 저장소는 이 계약으로 기본 키나 다음 version을 추론하지 않습니다. 호출자는
 * version column과 성공 시 기록할 [nextVersion]을 명시해야 하며, [version]은
 * 갱신 조건의 기준 version으로만 사용됩니다.
 *
 * @param V version 값의 타입
 */
interface VersionedRecord<V : Comparable<V>> {
    /** 낙관적 갱신 조건에 사용할 호출자가 읽은 version입니다. */
    val version: V
}
