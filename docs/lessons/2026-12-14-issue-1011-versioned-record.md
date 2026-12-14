# #1011 `VersionedRecord` generic bound 설계 교훈

## 맥락

Issue [#1011](https://github.com/bluetape4k/bluetape4k-exposed/issues/1011)은
JDBC와 R2DBC repository가 이미 조회한 version을 레코드에서 읽어 낙관적
갱신에 사용할 수 있도록 공통 `VersionedRecord<V : Comparable<V>>` 계약을
추가한다. 기존 repository는 `E` 타입을 자유롭게 유지해야 하며, ID 기반
`updateByIdOptimistic` overload의 예외·트랜잭션 계약도 바꾸지 않아야 했다.

## 발견과 교정

- 첫 구현은 기존 `JdbcRepository<ID, E>`와 `R2dbcRepository<ID, E>`의 멤버에
  `R : E, R : VersionedRecord<V>`를 함께 제한하는 generic overload를
  추가하려 했다.
- Kotlin compiler는 `Type parameter cannot have any other bounds if it's
  bounded by another type parameter.` (`BOUNDS_NOT_ALLOWED_IF_BOUNDED_BY_TYPE_PARAMETER`)
  를 반환했다. 이미 다른 type parameter에 종속된 `R`에 별도 upper bound를
  더하는 형태는 이 API에서 사용할 수 없었다.
- 기존 ID 기반 멤버를 유일한 갱신 구현으로 유지하고, 다음과 같은
  constrained top-level extension을 추가하는 방식으로 교정했다.
  `E : VersionedRecord<V>`인 경우에만 `record` overload가 노출되며,
  `repository.extractId(record)`와 `record.version`을 기존 ID overload에
  전달한다.

## 결정

1. `VersionedRecord`는 읽기 전용 `version`만 제공한다. 기본 키와 다음
   version은 추론하지 않는다.
2. JDBC/R2DBC record overload는 top-level extension으로 제공한다. 기존
   repository 구현체가 `VersionedRecord`를 전체적으로 구현하도록 강제하지
   않으므로 일반 레코드의 API 호환성을 보존한다.
3. `nextVersion`의 증가 규칙, transaction·rollback·retry, R2DBC cancellation
   처리는 호출자가 소유한다. extension은 version 조건과 비즈니스 컬럼을
   기존 한 번의 `UPDATE` 경로로 위임한다.
4. 이 변경에서는 DAO `Entity.flush()` 자동 증가나 `Auditable` 통합을
   추가하지 않는다. 해당 계약은 별도 이슈의 범위로 남긴다.

## 검증

- RED 단계에서 core/JDBC/R2DBC가 `VersionedRecord`와 `record` overload의
  부재를 컴파일 오류로 보고했다.
- targeted GREEN 검증은 core `1/1`, JDBC `31/31`, R2DBC `32/32` 테스트가
  통과했다.
- 전체 모듈 검증은 core `324 passing, 5 pending`, JDBC `620 passing, 20
  pending`, R2DBC `437 passing, 17 pending`이었고 실패는 없었다. pending은
  기존 데이터베이스/환경 조건부 테스트다.
- `:bluetape4k-exposed-core:detekt`, `:bluetape4k-exposed-jdbc:detekt`,
  `:bluetape4k-exposed-r2dbc:detekt`, 세 모듈의 `checkKotlinAbi`,
  `checkProductionAbi`가 모두 `BUILD SUCCESSFUL`로 완료됐다. ABI diff에는
  `VersionedRecord`와 두 constrained extension만 추가됐다.
- JDBC/R2DBC EN/KO README에 record 사용 예와 명시적 `nextVersion`,
  `extractId`, 호출자 transaction 경계를 반영했다.

## 재발 방지 규칙

- **실패한 가정:** 기존 `E`를 상속하는 별도 type parameter에
  `VersionedRecord<V>` upper bound를 추가하면 멤버 overload로 계약을 표현할
  수 있다고 가정했다.
  **교정:** Kotlin compiler가 보고한 bound 제약을 설계 입력으로 삼고,
  receiver와 record 타입 자체에 bound를 둔 top-level extension으로 바꾼다.
- **실패한 가정:** record overload가 기본 키나 다음 version까지 자동으로
  추론해도 기존 repository 계약과 충돌하지 않는다고 가정했다.
  **교정:** 기본 키는 `extractId`, version 조건은 `record.version`, 다음
  version은 호출자 인자로 분리해 문서와 ABI에 고정한다.
- **향후 예방 확인:** public generic API를 추가할 때는 RED 컴파일 결과와
  `checkKotlinAbi`를 먼저 확인하고, 기존 ID 기반 구현으로 위임되는지
  targeted stale/missing/Long 테스트로 검증한다.

## DoD Status

- generic-bound 설계 교정과 기존 API 호환성: `PASS`
- targeted/full 테스트와 detekt: `PASS`
- EN/KO README 및 KDoc/ABI: `PASS`
- PR·CI·merge: `PENDING` (현재 작업 범위에서 아직 생성하지 않음)
