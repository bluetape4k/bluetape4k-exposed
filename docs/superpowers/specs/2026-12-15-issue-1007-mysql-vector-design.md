# #1007 MySQL 9.0+ native `VECTOR` thin-adapter 설계

## 상태와 승인 범위

- 상태: 설계 명세 초안 작성 완료, 사용자 검토 대기
- production 이슈: [bluetape4k/bluetape4k-exposed#1007](https://github.com/bluetape4k/bluetape4k-exposed/issues/1007)
- 상위 Epic: [bluetape4k/bluetape4k-exposed#1003](https://github.com/bluetape4k/bluetape4k-exposed/issues/1003)
- JDBC 소비자: [exposed-workshop#286](https://github.com/bluetape4k/exposed-workshop/issues/286)
- R2DBC 소비자: [exposed-r2dbc-workshop#250](https://github.com/bluetape4k/exposed-r2dbc-workshop/issues/250)
- 기준 ref: `c638cf31fe8bd67c230780b08148b52cf13abb16` (`origin/develop`)
- 작업 branch: `feat/issue-1007-mysql-vector`
- 작업 worktree: `.worktrees/feat/issue-1007-mysql-vector`
- PR 대상: `bluetape4k/bluetape4k-exposed`의 `develop`. PR 생성과 merge는 구현·CI·merge-ready 게이트 이후 별도 승인이다.
- 사용자 승인: 2026-12-15, MySQL-only 범위 정정과 Exposed 1.6.1 native API를 재사용하는 thin-adapter 설계를 승인함

이번 명세는 production 모듈과 두 consumer 이슈의 경계를 고정한다. 구현 계획과 코드는 이
명세에 대한 사용자 검토·승인 이후에 작성한다.

## 문제와 현재 근거

현재 `exposed/mysql8`은 `io.bluetape4k.exposed.mysql8.gis` 패키지에서 JTS 기반 MySQL
공간 타입과 함수를 제공한다. 모듈 경로와 artifact 이름은 기존 소비자 호환성 때문에
`mysql8`을 유지하지만, 새 vector 기능은 MySQL 8에 존재하지 않는다. 따라서 vector API를
기존 GIS 코드에 섞거나 모듈 이름만 보고 MySQL 8을 지원한다고 문서화하면 잘못된 계약이 된다.

Exposed 1.6.1의 현재 source JAR에는 다음 native API가 이미 있다.

```text
org.jetbrains.exposed.v1.core.BasicVectorColumnType
org.jetbrains.exposed.v1.core.FloatVectorColumnType
org.jetbrains.exposed.v1.core.Table.vector
org.jetbrains.exposed.v1.core.vectorParam
org.jetbrains.exposed.v1.core.functions.vector.VectorDistanceMetric
org.jetbrains.exposed.v1.core.functions.vector.VectorDistance
org.jetbrains.exposed.v1.core.cosineDistance / euclideanDistance / dotDistance
```

`FloatVectorColumnType`은 MySQL dialect의 parameter binding에서 `FloatArray`를 native
binary value로 변환하고, `MysqlDialect`의 function provider는 distance expression을
`DISTANCE(expression, target, 'COSINE|EUCLIDEAN|DOT')`로 렌더링한다. 이 동작을 복제하면
Exposed가 serialization이나 SQL provider를 바꿀 때 Bluetape 구현이 먼저 drift한다.

Exposed `DatabaseApi`는 JDBC와 R2DBC 모두에서 사용할 수 있는 `dialect`, `version`,
`fullVersion`을 제공한다. 따라서 capability guard는 JDBC API에 의존하지 않고 현재
transaction의 `DatabaseApi`를 검사할 수 있다. 기준 baseline에서 기존 모듈은 변경 없이
`:bluetape4k-exposed-mysql8:compileKotlin`이 성공했다.

### 외부 근거

| 근거 | 확인한 사실 | 설계 영향 |
|---|---|---|
| [MySQL 9.7 `VECTOR` type](https://dev.mysql.com/doc/refman/9.7/en/vector.html) | native `VECTOR` 타입과 차원 계약은 MySQL 9.x 문서에 정의됨 | 모듈 이름이 아닌 서버 version capability를 검사한다 |
| [MySQL 9.0 release notes](https://dev.mysql.com/doc/relnotes/mysql/9.7/en/news-9-0-0.html) | `VECTOR` data type이 MySQL 9.0에 추가됨 | MySQL 9.0을 최소 지원 버전으로 고정한다 |
| [MySQL Vector Functions](https://dev.mysql.com/doc/refman/26.7/en/vector-functions.html) | `DISTANCE()`는 Commercial/Community 공통 기능이 아니라 HeatWave/MySQL AI capability에 한정됨 | Community/Testcontainers와 hosted distance execution을 분리한다 |
| `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/gis/*` | 기존 artifact는 GIS 전용이며 dialect guard를 SQL type/expression 경계에서 수행함 | vector를 `mysql8.vector` 별도 패키지로 격리하고 기존 GIS를 보존한다 |
| Exposed 1.6.1 source JAR의 `ColumnType.kt`, `Table.kt`, `FunctionBuilder.kt`, `MysqlDialect.kt` | native vector type, parameter, distance provider와 MySQL binary binding이 이미 존재함 | serialization/type/provider를 새로 구현하지 않는다 |
| `exposed/mysql8/build.gradle.kts` | production source는 Exposed core를 API로 사용하고 JDBC는 compileOnly이며 R2DBC 의존성이 없음 | adapter source는 core-only 경계를 지키고 JDBC/R2DBC 소비자를 별도 검증한다 |

## 목표와 비목표

### 목표

- Exposed 1.6.1 native vector type/function을 thin adapter로 노출한다.
- MySQL dialect이면서 server version이 9.0 이상일 때만 vector SQL과 binding을 허용한다.
- `Table.mysqlVector(...)`가 native `FloatVectorColumnType`을 위임받아 `FloatArray` column을
  등록하도록 한다.
- `mysqlCosineDistance`, `mysqlEuclideanDistance`, `mysqlDotDistance`가 raw SQL 없이
  Exposed `VectorDistance`를 생성하고 capability를 먼저 검사하도록 한다.
- `FloatArray`의 알려진 차원은 binding 전에 검증하고, 실제 binary serialization과 result
  decoding은 Exposed delegate에 위임한다.
- JDBC와 R2DBC consumer가 같은 core-only production API를 사용한다는 dependency graph와
  예제 계약을 검증한다.
- 공개 API KDoc, 영어/한국어 README, ABI baseline, deterministic unit proof와 MySQL 9+
  integration proof의 범위를 분리한다.

### 비목표

- Oracle 지원을 추가하지 않는다.
- PostgreSQL `pgvector`의 extension, index, operator, HNSW/IVFFlat 정책을 일반화하지 않는다.
- JSON/BLOB fallback, 자체 vector serializer, 자체 MySQL dialect/function provider를 만들지 않는다.
- MySQL 8 이하 서버가 vector를 지원한다고 가장하지 않는다.
- MySQL Community/Testcontainers에서 제공하지 않는 `DISTANCE()` 실행을 성공 기준으로 삼지 않는다.
- Ktor, Spring, repository, tenant routing 또는 DAO API를 이 이슈에 포함하지 않는다.
- 기존 `io.bluetape4k.exposed.mysql8.gis` public API와 테스트 계약을 변경하지 않는다.

## 지원 capability와 검증 경계

| 환경 | `VECTOR` column/DDL | insert/select binding·round-trip | distance SQL generation | distance 실행 |
|---|---:|---:|---:|---:|
| MySQL 8.x | 거부 | 거부 | 거부 | 거부 |
| MySQL 9.0+ Community/Testcontainers | 지원 | 지원 | 생성만 검증 | 실행하지 않음(backend capability 미보장) |
| MySQL 9.0+ HeatWave/MySQL AI | 지원 | 지원 | 지원 | capability가 제공될 때 검증 |
| 비-MySQL dialect | 거부 | 거부 | 거부 | 거부 |
| Oracle | 명시적 제외 | 명시적 제외 | 명시적 제외 | 명시적 제외 |

`DISTANCE()`를 생성할 수 있다는 사실과 서버가 실행할 수 있다는 사실은 별도의 계약이다.
production API는 MySQL 9.0+ dialect/version에서 native expression을 생성하지만,
`MysqlVectorSupport`만으로 HeatWave/MySQL AI 여부를 판별할 수 없다. 따라서 production
adapter는 distance 실행 capability를 자동으로 fail-fast한다고 주장하지 않는다. 예제와
테스트는 기본적으로 distance 실행을 호출하지 않고, 명시적인 hosted capability opt-in이
있을 때만 실제 결과를 확인한다. capability가 없는 서버에서 호출한 경우에는 native
backend 예외를 그대로 관찰하며 generic fallback으로 바꾸지 않는다.

## 대안과 결정

### 대안 A — Exposed native API를 thin adapter로 위임한다 (채택)

`MysqlVectorColumnType`은 `FloatVectorColumnType(dimensions, FLOAT32)`을 내부 delegate로
보유하고 `IColumnType<FloatArray>` 동작을 위임한다. adapter는 SQL type 생성, parameter
binding, result read, distance expression을 사용할 때만 `MysqlVectorSupport` guard와
MySQL 차원 preflight를 추가한다. distance helper는 Exposed의 `VectorDistance`를 직접
생성하고 `VectorDistanceMetric`을 그대로 전달한다. HeatWave 여부를 판정하는 별도
production probe는 만들지 않는다.

이 방식은 public API를 명시적인 MySQL namespace로 만들면서도 Exposed의 serialization,
literal formatting, parameter marker, dialect provider를 한 곳에서 유지한다. Exposed가
지원 타입을 확장하면 adapter는 새 타입을 복제하지 않고 delegate 선택만 검토하면 된다.

### 대안 B — Bluetape가 독립 `ColumnType`과 SQL function을 구현한다 (거부)

PostgreSQL `pgvector` 구현처럼 `ColumnType<FloatArray>`와 `DISTANCE` function을 직접 만들면
현재 API를 빠르게 맞출 수 있다. 그러나 MySQL binary binding, `TO_VECTOR` literal,
dimension format, dialect provider가 Exposed와 중복되고 1.6.1 이후 drift가 발생한다.
이번 범위의 thin-adapter 원칙과 맞지 않는다.

### 대안 C — JSON/BLOB 저장과 애플리케이션 거리 계산으로 우회한다 (거부)

모든 MySQL 버전에서 동작하는 것처럼 보이지만 native `VECTOR`와 SQL distance 계약을 잃고,
인덱스·서버 실행 capability 검증도 불가능해진다. 사용자가 명시한 MySQL native 기능 지원이
아니므로 채택하지 않는다.

## 공개 API 초안

패키지는 기존 GIS와 충돌하지 않도록 `io.bluetape4k.exposed.mysql8.vector`로 고정한다.
아래 signature는 설계 계약이며, 구현 단계에서 Kotlin ABI dump와 실제 Exposed 1.6.1 compile
결과로 확정한다.

```kotlin
package io.bluetape4k.exposed.mysql8.vector

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Expression
import org.jetbrains.exposed.v1.core.ExpressionWithColumnType
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.functions.vector.VectorDistanceMetric

/** MySQL native VECTOR capability를 현재 Exposed transaction에서 검사한다. */
public object MysqlVectorSupport {
    public const val MINIMUM_MAJOR_VERSION: Int = 9
    public const val MINIMUM_MINOR_VERSION: Int = 0

    public fun isSupported(): Boolean
    public fun requireSupported(): Unit
}

/**
 * `FloatVectorColumnType`에 capability guard와 차원 preflight를 더하는 내부 adapter.
 *
 * 이 타입은 Exposed 내부 타입과 Bluetape 구현을 결합하므로 public ABI에 노출하지 않는다.
 * 소비자는 [Table.mysqlVector]만 사용한다.
 */
internal class MysqlVectorColumnType(internal val dimensions: Int?) :
    org.jetbrains.exposed.v1.core.IColumnType<FloatArray>

public fun Table.mysqlVector(name: String, dimensions: Int?): Column<FloatArray>

public fun ExpressionWithColumnType<FloatArray>.mysqlVectorDistance(
    target: Expression<FloatArray>,
    metric: VectorDistanceMetric,
): ExpressionWithColumnType<Double>

public fun ExpressionWithColumnType<FloatArray>.mysqlVectorDistance(
    target: FloatArray,
    metric: VectorDistanceMetric,
): ExpressionWithColumnType<Double>

public fun ExpressionWithColumnType<FloatArray>.mysqlCosineDistance(
    target: Expression<FloatArray>,
): ExpressionWithColumnType<Double>

public fun ExpressionWithColumnType<FloatArray>.mysqlCosineDistance(
    target: FloatArray,
): ExpressionWithColumnType<Double>

public fun ExpressionWithColumnType<FloatArray>.mysqlEuclideanDistance(
    target: Expression<FloatArray>,
): ExpressionWithColumnType<Double>

public fun ExpressionWithColumnType<FloatArray>.mysqlEuclideanDistance(
    target: FloatArray,
): ExpressionWithColumnType<Double>

public fun ExpressionWithColumnType<FloatArray>.mysqlDotDistance(
    target: Expression<FloatArray>,
): ExpressionWithColumnType<Double>

public fun ExpressionWithColumnType<FloatArray>.mysqlDotDistance(
    target: FloatArray,
): ExpressionWithColumnType<Double>
```

### API 세부 계약

- `MysqlVectorSupport.isSupported()`는 현재 transaction이 없거나 dialect가 MySQL이 아니면
  `false`를 반환한다. `requireSupported()`는 같은 조건에서 `IllegalStateException`을
  발생시키며, 오류 메시지에는 credential·URL·tenant 값을 포함하지 않는다.
- 지원 판정은 내부 구현 한 곳에서 `currentTransactionOrNull()?.db`를 읽어
  `dialect is MysqlDialect`와 `version.covers(9, 0)`을 확인한다. 공개 facade는
  `DatabaseApi` 타입을 ABI에 노출하지 않으며, `currentTransactionOrNull()`이 Exposed `@InternalApi`인 사실과
  `@OptIn(InternalApi::class)` 의존성을 해당 구현 파일과 compatibility compile/API test에
  격리해 기록한다. `fullVersion` 문자열을 직접 파싱하거나 `MysqlDialect.isMysql8` 같은
  internal property에 의존하지 않는다.
- `Table.mysqlVector`는 table object 초기화 시 transaction을 요구하지 않는다. 등록된
  adapter의 `sqlType`, `setParameter`, `readObject`, `parameterMarker`, literal rendering
  경계에서 `requireSupported()`를 실행해 DDL·binding·read path가 MySQL 9.0+를 벗어나지
  않도록 한다.
- `dimensions`는 Exposed native API와 동일하게 `Int?`로 유지한다. `null`은 서버가 허용하는
  undefined dimension을 delegate에 맡기며, adapter가 별도 dimension range를 발명하지 않는다.
  Exposed 1.6.1의 현재 `BasicVectorColumnType` 계약인 `null` 또는 `> 1`을 thin-adapter의
  고정 계약으로 보존한다. 따라서 `dimensions == 1`은 구현·문서·회귀 테스트에서 명시적으로
  거부한다. MySQL native의 다른 dimension 정책을 지원하는 일은 별도 compatibility issue로
  분리한다.
- `dimensions != null`인 column에 실제 `FloatArray` 값을 binding할 때 크기가 다르면
  `IllegalArgumentException`으로 조기에 거부한다. 이 검사는 Exposed statement가
  `validateValueBeforeUpdate`를 호출하는지와 무관하게 adapter의 `setParameter`에도 두어
  JDBC/R2DBC 모두 서버 전송 전에 동일한 경계를 보장한다. `Expression` 값은 native
  delegate와 Exposed statement validation 경로에 맡긴다.
- delegate의 `valueFromDB`, MySQL `FloatArray -> ByteArray` binding, SQL literal 변환은
  복제하지 않는다. adapter는 delegate의 결과와 예외를 감싸거나 삼키지 않는다.
- 공개 `mysqlVectorDistance`의 반환형은 `ExpressionWithColumnType<Double>`로 넓혀 내부
  guard wrapper를 public ABI에 노출하지 않는다. 호출 시 `MysqlVectorSupport.requireSupported()`
  를 먼저 수행하고, 내부 `Function<Double>` wrapper가 실제 `toQueryBuilder()`에서도 다시
  guard한 뒤 native `VectorDistance(expression, target, metric).toQueryBuilder(queryBuilder)`에
  위임한다. 따라서 지원 transaction에서 만든 expression을 다른 transaction에서 렌더링해도
  SQL 경계를 우회하지 않는다. metric은 `COSINE`, `EUCLIDEAN`, `DOT`만 허용하는 Exposed
  enum이며 raw SQL 문자열은 받지 않는다.
- `FloatArray` overload는 Exposed `vectorParam(target)`을 사용한다. 별도 parameter
  serializer를 만들지 않으며, 거리 expression 생성 시와 SQL rendering 시 capability guard가
  실행된다.
- `mysqlCosineDistance` 등 named helper는 위 generic helper의 convenience wrapper다. native
  Exposed `cosineDistance`를 직접 호출하는 경로는 제거하지 않지만, 이 모듈 문서와 예제는
  MySQL 명시 helper를 사용해 accidental cross-dialect call을 줄인다.
- API는 JDBC transaction과 R2DBC `suspendTransaction`에서 동일하게 호출된다. production
  source에는 `org.jetbrains.exposed.v1.jdbc`, JDBC driver, Reactor blocking API를 추가하지
  않는다.
- `MysqlVectorSupport.requireSupported()`의 성공은 `VECTOR` column과 distance SQL
  generation만 뜻한다. HeatWave/MySQL AI 실행 capability는 production API가 자동 판정하지
  않으며, caller가 hosted 환경을 별도로 선언한 경우에만 실제 distance query를 실행한다.
- guard는 transaction 안에서 O(1)인 dialect/version 확인만 수행하며 vector array를 복사하거나
  추가 database round-trip을 만들지 않는다. batch binding/read에서 반복 호출되더라도
  delegate serialization 비용 외의 allocation을 추가하지 않는 것이 성능 계약이다. 별도
  micro-benchmark가 필요할 정도의 최적화는 이 이슈의 범위가 아니며, batch smoke와 SQL
  round-trip count로 N/A 근거를 남긴다.

## 처리 흐름

```text
Table.mysqlVector(name, dimensions)
        |
        v
        internal MysqlVectorColumnType(delegate = FloatVectorColumnType(...))
        |
        +--> SchemaUtils / R2DBC DDL -> requireSupported -> native VECTOR(N)
        +--> prepared binding      -> requireSupported -> Exposed MySQL binary binding
        +--> result read           -> requireSupported -> Exposed FloatArray conversion
        +--> mysql*Distance(...)   -> requireSupported -> internal guarded Function<Double>
                                                        -> native VectorDistance.toQueryBuilder()
                                                        -> MysqlDialect DISTANCE(...)
```

table declaration은 transaction 밖에서 가능해야 하므로 등록 시점에는 guard를 실행하지
않는다. 실제 SQL·binding·expression 실행 경계에서 guard가 실행되며, 이때만 database
version과 dialect를 관찰한다. distance expression의 SQL 생성과 서버 실행 가능성은
앞의 capability 표에 따라 별도로 보고한다.

## 실패 모드와 복구 정책

| 실패 모드 | 관찰되는 결과 | 방지·복구 |
|---|---|---|
| MySQL 8 이하에서 schema를 만들려 함 | SQL이 서버까지 도달하기 전에 capability 예외 | `sqlType()` guard와 MySQL 8 regression test로 조기 거부 |
| H2/PostgreSQL 등 비-MySQL transaction에서 vector API 호출 | dialect guard 예외, fallback SQL 없음 | `isSupported`/`requireSupported` unit test와 unsupported dialect test |
| column dimension과 실제 `FloatArray.size` 불일치 | binding 전에 `IllegalArgumentException` | adapter preflight와 round-trip mismatch test |
| 지원 transaction에서 만든 distance expression을 다른 backend에서 렌더링 | internal wrapper가 SQL rendering 직전에 adapter guard 예외를 발생시켜 driver 호출을 막음 | 생성 시 guard와 rendering 시 guard를 각각 regression test로 고정 |
| Community에서 `DISTANCE()` 실행 | adapter guard 통과 뒤 native backend capability 예외가 발생할 수 있음 | 기본 consumer test는 실행하지 않고, hosted opt-in matrix만 execution; adapter guard와 backend 예외를 별도 evidence로 분류 |
| Exposed native serialization이 변경됨 | delegate compile/test 또는 ABI/SQL proof에서 drift 노출 | serializer/function 복제를 금지하고 1.6.1 dependency/API 검증을 먼저 실행 |
| R2DBC consumer에 JDBC artifact가 유입됨 | published dependency graph 검증 실패 | production source dependency boundary와 consumer graph test를 PR 전에 검사 |
| transaction 밖에서 `requireSupported()` 호출 | 안정된 `IllegalStateException` | API KDoc에 transaction 전제 명시, no-transaction unit test |

retry로 다른 backend의 녹색 결과를 만들거나 `DISTANCE()` 실패를 skip으로 바꾸지 않는다.
실패 원인이 image/hosted capability 부재이면 실행 증거와 함께 해당 matrix를 `PENDING`으로
남기고, insert/select·SQL generation·`VECTOR` fail-fast proof만으로 distance execution을
완료했다고 주장하지 않는다.

## 테스트 설계

테스트는 무거운 backend를 병렬 실행하지 않고 다음 순서로 수행한다.

1. **정적 capability/unit proof**
   - `MysqlVectorSupport`의 no-transaction, non-MySQL, MySQL 8.x, MySQL 9.0+ 판정
   - `MysqlVectorColumnType`의 delegate 사용, dimension preflight, null 경계
   - `mysql*Distance`가 내부 guarded `ExpressionWithColumnType<Double>`를 반환하고 SQL
     rendering 시 native `VectorDistance` provider로 위임하는지 확인
2. **SQL generation proof**
   - MySQL dialect transaction에서 `VECTOR(N)` DDL과 `DISTANCE(..., 'COSINE')` 등 SQL을
     확인하되, raw SQL injection이나 다른 dialect fallback이 없음을 검증
   - unsupported dialect에서 literal rendering과 parameter marker가 adapter guard를
     우회하지 못하는 전용 regression test를 둔다.
3. **JDBC integration proof**
   - `MYSQL_VECTOR_IMAGE`(기본 `mysql:9.0`)를 받는 version-configurable
     `MySQLContainer` singleton fixture에서 create/insert/select/update round-trip과 dimension
     mismatch를 확인한다. 기존 `MySQL8Server` wrapper를 vector fixture로 재사용하지 않는다.
   - 기존 MySQL 8 fixture에서는 실제 server error가 아닌 adapter fail-fast를 확인
4. **R2DBC consumer proof**
   - `exposed-r2dbc-workshop#250`의 명시 진입점은 `suspend fun runMysqlVectorRoundTrip(db)`로
     두고, 내부 `suspendTransaction(db = db)`에서 insert와 `selectAll().map { ... }.toList()`를
     수행한다. 별도 streaming 예제는 같은 transaction 안에서 query Flow를 collect하며,
     `withTimeout` 취소 테스트는 `CancellationException`을 보존하고 connection/transaction이
     정리되는지 확인한다. JDBC artifact 비유입도 published graph로 검증한다. production PR은
     consumer 저장소를 직접 변경하지 않는다.
5. **distance execution branch**
   - `MYSQL_VECTOR_DISTANCE_CAPABILITY=heatwave`와 별도 secret-injected endpoint가
     명시적으로 제공될 때만 실제 결과값을 확인한다.
   - capability가 없는 기본 CI에서는 distance query를 호출하지 않고 SQL generation과
     MySQL 8/non-MySQL `VECTOR` fail-fast contract만 확인한다. 이 branch는 skip을 녹색으로
     바꾸는 것이 아니라, 실행 대상 자체를 capability matrix로 분리한다.

테스트는 JUnit 5, `bluetape4k-assertions`, descriptive backtick name, Given/When/Then을
사용한다. 예외는 `io.bluetape4k.assertions.assertFailsWith`로 검사하고, 기존
`MySQL8Server.Launcher`를 vector-capable fixture로 오인하지 않는다. `mysql:9.0` image가
실행 환경에서 제공되지 않으면 `MYSQL_VECTOR_IMAGE`로 승인된 MySQL 9.x image를 주입하고,
그 값과 실패 원인을 CI artifact에 기록한다. raw `GenericContainer` 복제 대신 typed
`MySQLContainer`와 singleton launcher를 사용한다.

## 모듈·의존성·문서 경계

- 새 production source: `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/`
- 새 test source: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/`
- 기존 `exposed/mysql8/build.gradle.kts`의 `api(project(":bluetape4k-exposed-core"))`와
  Exposed core BOM을 재사용한다. 새 dependency alias나 version pin을 추가하지 않는다.
- 기존 JDBC `compileOnly`는 GIS 테스트/호환성 때문에 유지하되 vector production source가
  JDBC symbol을 참조하지 않는지 `dependencies`/published POM으로 확인한다.
- `exposed/mysql8/README.md`와 `README.ko.md`에 vector section을 추가한다. 두 문서에서
  `mysql8` artifact 이름과 MySQL 9.0+ 실행 전제를 함께 설명하고, Community와 HeatWave의
  distance 경계를 동일하게 유지한다.
- consumer README와 예제는 각각 #286, #250에서 변경하며 이 production branch에는 복사하지
  않는다. 두 이슈는 #1007을 production source of truth로 링크한다.
- ABI baseline은 새 package의 public signatures만 추가한다. 기존 GIS ABI와 module name은
  변경하지 않는다.

## CI와 실행 matrix 계약

- 기존 `exposed-mysql8` CI/nightly job은 MySQL 8 GIS 회귀용으로 유지한다. 이 job의 녹색
  결과를 MySQL vector proof로 재사용하지 않는다.
- 별도 `exposed-mysql8-vector` test task/job을 추가하고 `EXPOSED_TEST_DB=MYSQL_VECTOR`를
  명시한다. PR exact-head에서는 `mysql:9.0`을 기본 image로 사용하는 JDBC/R2DBC SQL·round-trip
  proof를 실행하고, nightly/manual dispatch에서는 `MYSQL_VECTOR_IMAGE` override와 hosted
  distance branch를 선택할 수 있다.
- job은 `MYSQL_VECTOR_IMAGE`, `SELECT VERSION()` 결과, 테스트 count, 실패 원인을
  `build/reports/mysql-vector/` artifact에 남긴다. URL의 user/password, CI secret, raw
  connection string은 artifact와 log에 기록하지 않으며, 오류 메시지는 host/database를
  redaction한다.
- `mysql:9.0` image pull 또는 server startup 실패는 job failure로 남긴다. 테스트를
  `assume`, `skip`, retry-only green으로 바꾸지 않는다. HeatWave/MySQL AI distance branch가
  별도로 구성되지 않은 경우에만 그 branch를 `PENDING (capability not provisioned)`으로
  보고하며, `VECTOR` round-trip job은 여전히 required check다.
- hosted distance job은 `MYSQL_VECTOR_DISTANCE_CAPABILITY=heatwave`와 secret-injected
  JDBC/R2DBC endpoint가 모두 있을 때만 dispatch한다. 이 job의 실행 결과·성능·recall은
  production vector API의 required check가 아니며, capability가 제공되지 않으면 native
  backend error를 redacted evidence로 남긴다.

## 수용 기준과 DoD

- [ ] #1007·#286·#250의 범위가 live GitHub에서 MySQL 9.0+, Exposed 1.6.1 thin adapter,
  `DISTANCE()` capability 경계, Oracle 제외로 read-back됨
- [ ] `MysqlVectorSupport`, `MysqlVectorColumnType`, `Table.mysqlVector`, named distance
  helpers의 KDoc·signature·exception contract가 구현과 ABI dump에 일치함
- [ ] native delegate serialization/function provider를 복제하지 않음
- [ ] MySQL 8/non-MySQL/no-transaction fail-fast와 dimension/null/binding unit proof가 통과함
- [ ] unsupported dialect의 SQL literal/parameter marker가 adapter guard를 우회하지 않는 회귀 테스트가 통과함
- [ ] MySQL 9.0+ insert/select/DDL/SQL generation integration proof가 fresh 결과를 가짐
- [ ] HeatWave/MySQL AI distance execution은 `MYSQL_VECTOR_DISTANCE_CAPABILITY=heatwave`와
  secret-injected endpoint가 실제 제공된 경우에만 결과를 가짐
- [ ] adapter guard가 추가 round-trip·array copy·SQL 변형을 만들지 않으며 batch binding
  smoke 결과가 native delegate와 동일한 round-trip count임을 확인함
- [ ] distance execution의 성능·recall·index/query-plan 최적화는 이 production issue의
  증거로 주장하지 않음
- [ ] JDBC/R2DBC source 및 published graph에 금지된 cross-artifact 유입이 없음
- [ ] `README.md`/`README.ko.md`, consumer issue 예제 계약, ABI, detekt, targeted/module test가 parity를 이룸
- [ ] exact-head CI와 최종 review에서 P0=0, P1=0이며 사용자 merge approval 전에는 PR merge를 실행하지 않음

## 롤백과 미해결 항목

구현 중 Exposed 1.6.1 native API가 공개 binary contract를 충족하지 않거나 MySQL 9.0+
환경을 재현할 수 없으면 새 vector package, vector fixture, CI job, 문서만 되돌리고 기존
MySQL 8 GIS job과 코드는 건드리지 않는다. Exposed dependency를 올리거나 공용
testcontainers fixture를 변경하는 결정은 이 명세의 범위를 넘어가므로 별도 이슈로 분리한다.

구현 전 확인할 미해결 항목은 다음과 같다.

- CI가 기본 `mysql:9.0` image를 pull할 수 있는지, 대체 `MYSQL_VECTOR_IMAGE`를 사용할 때
  image digest와 server `SELECT VERSION()`을 artifact에 남기는지 확인해야 한다.
- Exposed 1.6.1 `@InternalApi` transaction lookup이 다음 Exposed minor에서 바뀌는지 compile/API
  compatibility test로 확인해야 한다. 변경되면 공개 API를 넓히지 않고 support implementation만
  갱신한다.
- `MYSQL_VECTOR_JDBC_URL`, `MYSQL_VECTOR_R2DBC_URL`, user/password와
  `MYSQL_VECTOR_DISTANCE_CAPABILITY`는 CI secret/environment로만 주입하고 URL·log·artifact에는
  credential을 기록하지 않는다. 실패 진단은 host/database를 redaction한 형태로 저장한다.

## 설계 자체 검토 기록

- SPW-01: PASS — 대상 독자는 bluetape4k-exposed maintainer와 두 workshop consumer이며,
  issue/branch/ref, Exposed source JAR, 모듈 build 및 MySQL 공식 문서를 source ledger로 고정했다.
- SPW-02: PASS — 경계, API, capability matrix, 실패 모드, 호환성, 테스트, 수용 기준, DoD,
  rollback을 포함했다.
- SPW-03: PASS — 한국어 기술 문체를 적용하고 API·command·URL·version·error token은 원문을 보존했다.
- SPW-04: PASS — issue 범위와 official MySQL/Exposed 근거를 대조했으며, Community의
  `DISTANCE()` 실행을 보장하지 않는 불확실성을 명시했다.
- SPW-05: PASS — Markdown heading/table/code fence와 링크를 read-back했으며, 구현 계획과
  코드는 사용자 명세 승인 후에만 작성한다.

## 6관점 통합 검토

| 관점 | 결과 | 반영한 결정과 남은 위험 |
|---|---|---|
| 개발자/API | PASS | public ABI에서 `MysqlVectorColumnType`과 guard wrapper를 숨기고 `Table.mysqlVector`·`ExpressionWithColumnType<Double>`만 노출한다. `@InternalApi` 사용은 한 support implementation과 compatibility test에 격리한다. |
| 안정성/테스트 | PASS | MySQL 9.0 typed container와 `MYSQL_VECTOR_*` matrix를 고정하고, dimension `null 또는 > 1`, 생성·render 양쪽 guard, R2DBC `suspendTransaction`/Flow/cancellation entrypoint를 명시했다. |
| 보안/개인정보 | PASS | HeatWave 자동 판정을 주장하지 않고 hosted opt-in과 secret 주입만 허용하며 URL·credential·host/database를 log/artifact에서 redaction한다. |
| 성능 | PASS | guard는 O(1) dialect/version 확인이며 array copy·추가 round-trip·SQL 변형을 만들지 않는다. 거리 성능·recall·query plan은 이 이슈의 증거로 주장하지 않는다. |
| 운영/CI | PASS | 기존 MySQL 8 GIS job과 별도 vector required job을 분리하고 image pull/startup 실패를 실패로 기록하며, hosted distance 미구성만 `PENDING (capability not provisioned)`으로 보고한다. |
| 사용자/호출자 | PASS | `mysql8` artifact 이름과 MySQL 9.0+ 전제를 README에 함께 설명하고, named helper·raw SQL 금지·fallback 없음·Community distance 미보장을 예제에서 먼저 안내한다. |

통합 결과는 P0=0, P1=0이다. 검토 중 발견된 P1(HeatWave 자동 판정, MySQL 9 fixture/CI 부재)과
P2(공개 내부 타입, render 경계 우회, dimension 충돌, R2DBC 진입점, hosted secret 관측성)는 위
계약에 반영했다. 구현 단계에서 이 표의 PASS를 exact-head test/ABI/CI 증거로 다시 입증한다.
