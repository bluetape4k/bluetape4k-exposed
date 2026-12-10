# 후보 1: R2DBC DAO 고급 Entity API 설계

## 문제

`bluetape4k-exposed`의 `ExposedR2dbcRepository`는 기본 생성·조회·삭제와
`attach()`만 감싸고 있어 JetBrains Exposed 1.6.1 R2DBC DAO의 고급 Entity
계약을 소비자가 직접 호출해야 한다. 그 결과 repository consumer는
`EntityClass` 의존성을 직접 노출하고 JDBC DAO와 R2DBC DAO의 경계도 쉽게
혼동할 수 있다.

## 근거와 제약

- Exposed 1.6.1의 `EntityClass`는 `forIds`, `findByIdAndUpdate`,
  `findSingleByAndUpdate`, `reload`를 제공한다.
- R2DBC `SizedIterable`은 transaction에 묶인 `Flow`이므로 repository도
  caller-owned transaction과 cursor lifetime을 유지해야 한다.
- repository는 transaction, `R2dbcDatabase`, connection pool을 만들거나
  닫지 않는다.
- 공개 KDoc/README와 테스트 설명은 한국어로 유지한다.
- `ExperimentalR2dbcDaoApi` opt-in과 JDBC DAO 비유입 경계를 유지한다.
- 후보 5의 ID 전략 편의 계층과 eager `warmUp*`은 이 설계의 범위가 아니다.

## 선택한 접근

`ExposedR2dbcRepository`에 다음 얇은 위임 API를 추가한다.

| API | 계약 |
| --- | --- |
| `findByIds(ids: List<ID>)` | 빈 입력은 수집 가능한 empty `Flow`로 처리하고, 비어 있지 않은 입력의 누락/중복 ID는 upstream semantics를 따른다. |
| `forIds(ids: List<ID>)` | Exposed 명칭과의 parity를 위한 alias이며 `findByIds`와 동일한 Flow를 반환한다. |
| `findByIdAndUpdate(id, block)` | 현재 transaction에서 row를 `forUpdate`로 읽고 non-suspending callback을 실행한다. |
| `findSingleByAndUpdate(op, block)` | 조건 결과가 정확히 하나일 때만 callback을 실행하고, 0/다건이면 `null`을 반환한다. |
| `reload(entity, flush)` | 선택적으로 pending change를 flush한 뒤 현재 transaction에서 Entity를 다시 읽는다. |

update callback은 기존 `newSuspend` DSL과 일관되게 `E.() -> Unit`으로
받되 callback 내부에서 suspend 호출은 허용하지 않는다. 모든 메서드는
caller-owned transaction 안에서만 실행한다.

## 거부한 대안

- `warmUpReferences`/`warmUpOptReferences`를 함께 노출: 관계 cursor의 수명과
  성능 계약을 먼저 계측해야 하므로 후속 이슈로 보류한다.
- `SizedIterable<E>`를 public return type으로 노출: upstream 내부 타입을
  consumer API에 고정하지 않고 기존 repository의 `Flow` 추상화와 일관성을
  유지한다.
- repository가 transaction을 자동으로 여는 방식: 기존 caller-owned 계약과
  취소/rollback 전파를 깨므로 채택하지 않는다.
- `findByIds`만 추가하고 `forIds`를 생략: upstream API parity 요구를
  충족하지 못하므로 alias를 함께 제공한다.

## 경계와 호환성

- 기존 메서드의 시그니처와 동작은 변경하지 않는다.
- 새 API는 `@ExperimentalR2dbcDaoApi` 인터페이스에 추가되므로 기존
  구현체는 interface default implementation을 통해 소스/바이너리 호환을
  유지한다.
- 반환 Flow는 transaction 종료 뒤 수집할 수 없다. 외부로 전달할 때는
  호출자가 `toList()`로 materialize해야 한다.

## 실패 모드와 완화

| 실패 모드 | 탐지 | 완화 |
| --- | --- | --- |
| 빈/누락/중복 ID 결과가 잘못 materialize됨 | H2 회귀 테스트에서 결과 ID를 검증 | upstream `forIds`를 그대로 위임하고 목록 semantics를 문서화 |
| 다건 조건 update가 실제로 callback을 실행함 | 0/1/다건 조건 테스트 | upstream `singleOrNull` 위임 및 `null` assertion |
| reload가 dirty 값을 잃거나 flush하지 않음 | `flush=false/true` 각각의 테스트 | upstream `reload`에 flush 플래그를 전달하고 transaction 안에서 검증 |
| Flow가 transaction 밖에서 수집되어 connection을 사용함 | transaction 종료 후 수집 금지와 cancellation contract 테스트 | return type을 Flow로 유지하고 README에 lifetime 명시 |
| JDBC DAO가 R2DBC 모듈 경로에 유입됨 | Gradle dependency/consumer compile 검사 | `exposed-dao-r2dbc` 의존성과 `ExperimentalR2dbcDaoApi`만 사용 |

## 수용 기준

1. H2에서 정상·빈·누락·중복 ID, update callback, reload/flush가 통과한다.
2. PostgreSQL R2DBC contract에서도 동일한 고급 API가 동작한다.
3. Flow cancellation이 rollback과 connection 반환으로 전파된다.
4. 기존 repository 테스트, API baseline, detekt, consumer compile/test가
   통과한다.
5. 영문/한국어 README와 KDoc에 transaction/Flow 경계를 설명한다.

## DoD

- [ ] production API와 KDoc 구현
- [ ] H2 및 PostgreSQL 회귀 테스트
- [ ] README EN/KO 및 consumer fixture 연결
- [ ] API baseline/targeted test/detekt/`git diff --check` 증거
- [ ] PR 전 7-tier 검토에서 P0/P1=0
