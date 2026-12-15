# MySQL 9+ native VECTOR thin-adapter Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Exposed 1.6.1의 native vector API를 복제하지 않고 MySQL 9.0+ 전용 `FloatArray` column과 distance expression을 안전한 thin adapter로 제공한다.

**Architecture:** 기존 `exposed/mysql8` artifact와 `io.bluetape4k.exposed.mysql8.vector` namespace를 유지한다. 공개 facade는 `MysqlVectorSupport`, `Table.mysqlVector`, named distance helper만 제공하고, `FloatVectorColumnType` 위임·`@InternalApi` transaction lookup·render-time guard는 내부 파일에 격리한다. MySQL 8 GIS fixture와 MySQL 9+ vector fixture를 분리하고, Community의 `DISTANCE()` 실행을 required proof로 가장하지 않는다.

**Tech Stack:** Kotlin/JVM, Gradle, JetBrains Exposed 1.6.1, JUnit 5, `bluetape4k-assertions`, Testcontainers `MySQLContainer`, MySQL 9.0+, JDBC/R2DBC consumer smoke, Kotlin ABI validation.

---

## 작업 경계와 변경 파일 지도

| 파일 | 책임 | 이 계획에서의 변경 |
|---|---|---|
| `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupport.kt` | 현재 transaction의 MySQL dialect/version capability와 안전한 오류 메시지 | 생성 |
| `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorColumnType.kt` | Exposed `FloatVectorColumnType` 위임, SQL/binding/read 경계 guard, dimension preflight | 생성 |
| `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorExtensions.kt` | `Table.mysqlVector`와 generic/named distance helper | 생성 |
| `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupportTest.kt` | no-transaction, lazy registration, helper fail-fast와 정적/SQL 회귀 | 생성·단계별 확장 |
| `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorColumnTypeTest.kt` | dimension/null/delegate/unsupported boundary 검증 | 생성 |
| `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorTestFixture.kt` | `MYSQL_VECTOR_IMAGE` 기반 typed MySQL 9+ singleton fixture | 생성 |
| `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorJdbcIntegrationTest.kt` | DDL, insert/select/update, dimension mismatch, SQL generation integration proof | 생성 |
| `exposed/mysql8/README.md` | English consumer contract, capability matrix와 setup | 수정 |
| `exposed/mysql8/README.ko.md` | 한국어 consumer contract와 동일한 capability matrix | 수정 |
| ABI dump 대상 | public facade signature만 baseline에 추가 | Gradle task로 갱신 |
| `.github/workflows/*` 및 Gradle test wiring | 기존 MySQL 8 GIS job과 별도 `MYSQL_VECTOR` job 분리 | 구현 후 조사·수정 |
| `exposed-workshop#286`, `exposed-r2dbc-workshop#250` | consumer 예제와 R2DBC entrypoint | 이 branch에서 수정하지 않고 각 issue에서 후속 작업 |

기존 `io.bluetape4k.exposed.mysql8.gis` source/test와 공용 `MySQL8Server` fixture는 변경하지
않는다. `mysql8` 이름은 기존 artifact 호환성을 위해 유지하지만 문서와 테스트 모두 native
vector의 최소 서버 버전을 MySQL 9.0+으로 명시한다.

## 구현 전 고정된 계약

- `MysqlVectorSupport.isSupported()`는 active transaction이 없거나 dialect가 MySQL이 아니거나
  server version이 `9.0` 미만이면 `false`다.
- `MysqlVectorSupport.requireSupported()`는 같은 조건에서 credential, URL, tenant 값을
  포함하지 않는 `IllegalStateException`을 던진다.
- `Table.mysqlVector(name, dimensions)`는 table object 초기화 시 transaction을 요구하지 않는다.
- `dimensions`는 Exposed 1.6.1 native 계약을 유지해 `null` 또는 `> 1`만 허용하고 `1`은
  `IllegalArgumentException`으로 거부한다.
- 고정 dimension column의 `FloatArray` binding은 `size`가 다르면 database round-trip 전에
  `IllegalArgumentException`으로 거부한다.
- public distance return type은 `ExpressionWithColumnType<Double>`이고 internal wrapper는
  ABI에 노출하지 않는다. 생성 시와 `toQueryBuilder` 시 모두 capability를 검사한다.
- native binary serialization, result decoding, SQL provider는 Exposed delegate에 위임한다.
- MySQL Community/Testcontainers에서는 distance SQL generation까지만 검증하고 실제
  `DISTANCE()` 실행은 `MYSQL_VECTOR_DISTANCE_CAPABILITY=heatwave`와 secret-injected endpoint가
  있는 별도 환경에서만 선택한다.
- Oracle, JSON/BLOB fallback, pgvector 정책, Ktor/Spring/DAO/repository 변경은 범위 밖이다.

---

### Task 1: RED 테스트로 공개 계약의 부재를 고정

**Files:**
- Create: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupportTest.kt`
- Test: the same file, `MysqlVectorSupportTest`

- [ ] **Step 1: Add the minimal failing test without production source**

다음 파일을 새로 만들고 기존 테스트와 동일하게 `bluetape4k-assertions`만 사용한다.

```kotlin
package io.bluetape4k.exposed.mysql8.vector

import io.bluetape4k.assertions.assertFailsWith
import io.bluetape4k.assertions.shouldBeEqualTo
import io.bluetape4k.assertions.shouldBeFalse
import org.jetbrains.exposed.v1.core.Table
import org.junit.jupiter.api.Test

class MysqlVectorSupportTest {

    private object Vectors : Table("mysql_vector_red") {
        val embedding = mysqlVector("embedding", 3)
    }

    @Test
    fun `support is false without an active transaction`() {
        MysqlVectorSupport.isSupported().shouldBeFalse()
    }

    @Test
    fun `requireSupported fails without an active transaction`() {
        val exception = assertFailsWith<IllegalStateException> {
            MysqlVectorSupport.requireSupported()
        }

        exception.message.orEmpty().contains("transaction") shouldBeEqualTo true
    }

    @Test
    fun `table registration remains lazy outside transaction`() {
        Vectors.embedding.name shouldBeEqualTo "embedding"
    }

    @Test
    fun `distance helper fails before rendering without transaction`() {
        assertFailsWith<IllegalStateException> {
            Vectors.embedding.mysqlCosineDistance(floatArrayOf(0f, 0f, 0f))
        }
    }
}
```

- [ ] **Step 2: Run only this class and confirm the failure is caused by the missing API**

Run:

```bash
./gradlew :bluetape4k-exposed-mysql8:test \
  --tests "io.bluetape4k.exposed.mysql8.vector.MysqlVectorSupportTest" \
  --no-daemon --console=plain
```

Expected: `:bluetape4k-exposed-mysql8:compileTestKotlin` fails with unresolved references for
`MysqlVectorSupport`, `mysqlVector`, and `mysqlCosineDistance`. No production file under
`exposed/mysql8/src/main` may be created before this failure is captured.

- [ ] **Step 3: Record RED evidence and commit the test only**

```bash
git diff --check
git add exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupportTest.kt
git commit -m "MySQL VECTOR 지원 계약을 RED 테스트로 고정한다

Constraint: Exposed 1.6.1 native vector API를 먼저 관찰하고 production adapter는 다음 단계로 미룬다.
Rejected: 구현 후 테스트 추가 | TDD RED 증거를 잃으므로 거부
Confidence: high
Scope-risk: narrow
Directive: production 구현은 이 테스트가 unresolved API로 실패한 뒤에만 시작한다.
Tested: targeted Gradle test가 missing MysqlVectorSupport/mysqlVector/mysqlCosineDistance로 실패함
Not-tested: production API와 MySQL 9+ integration은 아직 없음"
```

Expected: one commit containing only the new test; `git status --short` may still show the
untracked workflow receipt state but no production source change.

---

### Task 2: capability guard와 내부 transaction lookup 구현

**Files:**
- Create: `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupport.kt`
- Test: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupportTest.kt`

- [ ] **Step 1: Add the public facade and one isolated internal lookup**

공개 object에는 API 이름과 상수만 두고 Exposed `@InternalApi` 사용은 private 함수에
격리한다. 구현 형태는 다음 계약을 따른다.

```kotlin
package io.bluetape4k.exposed.mysql8.vector

public object MysqlVectorSupport {
    public const val MINIMUM_MAJOR_VERSION: Int = 9
    public const val MINIMUM_MINOR_VERSION: Int = 0

    public fun isSupported(): Boolean = currentDatabaseIsSupported()

    public fun requireSupported() {
        check(isSupported()) {
            "MySQL native VECTOR requires an active MySQL transaction on server version 9.0 or newer"
        }
    }
}

@OptIn(org.jetbrains.exposed.v1.core.InternalApi::class)
private fun currentDatabaseIsSupported(): Boolean {
    val transaction = org.jetbrains.exposed.v1.core.transactions.currentTransactionOrNull()
        ?: return false
    val database = transaction.db
    val dialect = database.dialect
    return dialect is org.jetbrains.exposed.v1.mysql.MysqlDialect &&
        database.version.covers(
            MysqlVectorSupport.MINIMUM_MAJOR_VERSION,
            MysqlVectorSupport.MINIMUM_MINOR_VERSION,
        )
}
```

실제 Exposed 1.6.1 package import는 compile 결과에 맞춰 확인하되 public signature에
`DatabaseApi`, `Transaction`, `MysqlDialect`를 노출하지 않는다. version 문자열 직접 parsing과
internal `isMysql8` property 사용은 금지한다.

- [ ] **Step 2: Run the RED class and make only the no-transaction assertions green**

Run the same command from Task 1. Expected: the four tests compile; the three no-transaction
contract tests pass. If a message assertion fails, change the implementation message, not the
test's safety requirement. Do not add a MySQL 8 fixture to make a no-transaction test pass.

- [ ] **Step 3: Commit the guard implementation with focused evidence**

```bash
git add exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupport.kt \
  exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupportTest.kt
git commit -m "MySQL VECTOR capability guard를 Exposed transaction에 격리한다

Constraint: MySQL 9.0+와 active transaction 경계만 공개 계약으로 허용한다.
Rejected: fullVersion 문자열 parsing과 JDBC 전용 lookup | R2DBC 경계를 깨므로 거부
Confidence: high
Scope-risk: narrow
Directive: 모든 SQL/binding/render 경계는 이 guard를 재사용한다.
Tested: targeted no-transaction support tests
Not-tested: MySQL 9+ server integration"
```

---

### Task 3: native column delegate와 public extension 구현

**Files:**
- Create: `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorColumnType.kt`
- Create: `exposed/mysql8/src/main/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorExtensions.kt`
- Modify: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupportTest.kt`

- [ ] **Step 1: Implement `MysqlVectorColumnType` as an internal `IColumnType<FloatArray>` adapter**

Use `FloatVectorColumnType(dimensions, VectorFormat.FLOAT32)` as the only serializer/provider
source. The adapter must validate `dimensions == null || dimensions > 1`, call
`MysqlVectorSupport.requireSupported()` in `sqlType`, `valueFromDB`, `valueToDB`, literal/default
rendering, `setParameter`, and `parameterMarker`, and delegate every actual conversion to the
Exposed type. Before calling the delegate in `setParameter`, enforce:

```kotlin
private fun requireMatchingDimension(value: FloatArray) {
    val expected = dimensions ?: return
    require(value.size == expected) {
        "VECTOR dimension mismatch: expected $expected but was ${value.size}"
    }
}
```

The class remains `internal`; callers receive only `Column<FloatArray>` from the extension.
It must not import `org.jetbrains.exposed.v1.jdbc`, R2DBC, a driver, JSON, or BLOB code.

- [ ] **Step 2: Add the table and distance helpers with a guarded internal expression**

`MysqlVectorExtensions.kt` must expose these signatures exactly:

```kotlin
public fun org.jetbrains.exposed.v1.core.Table.mysqlVector(
    name: String,
    dimensions: Int?,
): org.jetbrains.exposed.v1.core.Column<FloatArray>

public fun org.jetbrains.exposed.v1.core.ExpressionWithColumnType<FloatArray>.mysqlVectorDistance(
    target: org.jetbrains.exposed.v1.core.Expression<FloatArray>,
    metric: org.jetbrains.exposed.v1.core.functions.vector.VectorDistanceMetric,
): org.jetbrains.exposed.v1.core.ExpressionWithColumnType<Double>

public fun org.jetbrains.exposed.v1.core.ExpressionWithColumnType<FloatArray>.mysqlVectorDistance(
    target: FloatArray,
    metric: org.jetbrains.exposed.v1.core.functions.vector.VectorDistanceMetric,
): org.jetbrains.exposed.v1.core.ExpressionWithColumnType<Double>
```

Add `mysqlCosineDistance`, `mysqlEuclideanDistance`, and `mysqlDotDistance` overloads for both
`Expression<FloatArray>` and `FloatArray`. The `FloatArray` overload uses Exposed `vectorParam`.
The internal `Function<Double>` wrapper must call `MysqlVectorSupport.requireSupported()` both
when the helper is created and again from `toQueryBuilder`, then delegate to native
`VectorDistance(expression, target, metric).toQueryBuilder(queryBuilder)`. No raw SQL string is
accepted or interpolated.

- [ ] **Step 3: Add compilation and boundary assertions before integration**

Extend `MysqlVectorSupportTest` with a compile-level public return-type assertion through
assignment:

```kotlin
@Test
fun `distance helper exposes an Exposed expression rather than adapter type`() {
    val expression: org.jetbrains.exposed.v1.core.ExpressionWithColumnType<Double> =
        Vectors.embedding.mysqlVectorDistance(
            floatArrayOf(0f, 0f, 0f),
            org.jetbrains.exposed.v1.core.functions.vector.VectorDistanceMetric.COSINE,
        )
    expression.columnType.sqlType()
}
```

The test is expected to throw the no-transaction guard until it is wrapped in a supported
transaction; use a separate compile-only helper if the test runner cannot reach the assignment.

- [ ] **Step 4: Run targeted compile/tests and commit the adapter**

```bash
./gradlew :bluetape4k-exposed-mysql8:test \
  --tests "io.bluetape4k.exposed.mysql8.vector.MysqlVectorSupportTest" \
  --no-daemon --console=plain
git diff --check
```

Expected: no unresolved API errors; no-transaction and type-boundary tests pass. Commit all
three production files and the focused test with a Lore-formatted message. A failure in native
Exposed method names is fixed by consulting the 1.6.1 source JAR, not by introducing a second
serializer.

---

### Task 4: deterministic unsupported-boundary and SQL-generation tests

**Files:**
- Create: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorColumnTypeTest.kt`
- Modify: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorSupportTest.kt`

- [ ] **Step 1: Add dimension and null contract tests**

Use `assertFailsWith<IllegalArgumentException>` for dimension `1` and for mismatched
`FloatArray`; assert that `dimensions = null` is accepted by table registration. All assertions
must use `bluetape4k-assertions` and descriptive backtick test names.

- [ ] **Step 2: Add render-time guard regression**

Create an expression in a MySQL 9+ transaction, close that transaction, then attempt SQL
rendering in an H2 or MySQL 8 transaction. Expected: `IllegalStateException` from the adapter
before driver execution. The test must assert no fallback SQL is emitted and must not catch the
exception and mark the test skipped.

- [ ] **Step 3: Add SQL shape proof without executing Community distance**

In a MySQL dialect transaction, assert the generated DDL contains `VECTOR(3)` and the generated
distance expression contains the native metric token (`COSINE`, `EUCLIDEAN`, or `DOT`). Do not
execute `DISTANCE()` against the default Community fixture; SQL generation and server execution
are separate evidence categories.

- [ ] **Step 4: Run deterministic module tests**

```bash
./gradlew :bluetape4k-exposed-mysql8:test \
  --tests "io.bluetape4k.exposed.mysql8.vector.*" \
  --no-daemon --console=plain
```

Expected: all deterministic vector tests pass and existing GIS tests remain unchanged.

---

### Task 5: MySQL 9+ typed fixture and JDBC round-trip proof

**Files:**
- Create: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorTestFixture.kt`
- Create: `exposed/mysql8/src/test/kotlin/io/bluetape4k/exposed/mysql8/vector/MysqlVectorJdbcIntegrationTest.kt`

- [ ] **Step 1: Add a version-configurable typed Testcontainers fixture**

Use `org.testcontainers.mysql.MySQLContainer` and `DockerImageName`, not the existing
`MySQL8Server` wrapper. The fixture reads `MYSQL_VECTOR_IMAGE` and defaults to `mysql:9.0`,
configures a test database/user/password, starts once for the class, and registers shutdown via
the repository's existing `ShutdownQueue`. Record only image tag/digest and redacted
`SELECT VERSION()` in `build/reports/mysql-vector/`.

```kotlin
private const val DEFAULT_VECTOR_IMAGE = "mysql:9.0"

object MysqlVectorTestFixture {
    val container: MySQLContainer<*> by lazy {
        MySQLContainer(DockerImageName.parse(System.getenv("MYSQL_VECTOR_IMAGE") ?: DEFAULT_VECTOR_IMAGE))
            .withDatabaseName("bluetape_vector")
            .withUsername("test")
            .withPassword("test")
            .also { it.start() }
    }
}
```

The concrete generic type and shutdown registration must match the cached Testcontainers 2.0.5
API; do not replace it with `GenericContainer` or reuse an 8.x fixture.

- [ ] **Step 2: Add JDBC DDL and round-trip tests**

Connect with `Database.connect(container.jdbcUrl, driver = container.driverClassName, user =
container.username, password = container.password)`, create a `Table` containing
`mysqlVector("embedding", 3)`, and verify create/insert/select/update plus null values inside
`transaction {}`. A four-element value must fail before the insert reaches the database.

- [ ] **Step 3: Add explicit image/version evidence and run sequentially**

```bash
EXPOSED_TEST_DB=MYSQL_VECTOR \
  ./gradlew :bluetape4k-exposed-mysql8:test \
  --tests "io.bluetape4k.exposed.mysql8.vector.MysqlVectorJdbcIntegrationTest" \
  --no-daemon --console=plain
```

Expected: container startup, `SELECT VERSION()` showing MySQL 9.0+, `VECTOR(3)` DDL, and
round-trip assertions pass. If image pull/startup fails, retain the failure as a failed check
with redacted diagnostics; do not convert it to an assumption or retry-only green result.

---

### Task 6: documentation, ABI, and CI separation

**Files:**
- Modify: `exposed/mysql8/README.md`
- Modify: `exposed/mysql8/README.ko.md`
- Modify: applicable `.github/workflows/*` and Gradle test wiring after inventory
- Modify: generated ABI dump only through the repository ABI task

- [ ] **Step 1: Document the same contract in both README locales**

Include artifact name, package, `mysqlVector` example, MySQL 9.0+ requirement, `dimensions` rule,
Community distance SQL-generation limitation, HeatWave opt-in environment names, Oracle exclusion,
and the fact that `MySQL8Server` is not a vector fixture. Keep English/Korean sections semantically
parallel and omit dependency versions from consumer snippets.

- [ ] **Step 2: Generate and inspect the ABI baseline**

```bash
./gradlew :bluetape4k-exposed-mysql8:updateKotlinAbi --no-daemon --console=plain
./gradlew :bluetape4k-exposed-mysql8:checkKotlinAbi --no-daemon --console=plain
```

Expected: only `MysqlVectorSupport` and the public extension signatures are added; internal
`MysqlVectorColumnType` and the guarded function wrapper do not appear. Never hand-edit the ABI
dump.

- [ ] **Step 3: Separate the required vector CI job from MySQL 8 GIS**

Inventory workflow references to the existing MySQL 8 job, then add an explicit
`EXPOSED_TEST_DB=MYSQL_VECTOR` job/task using `MYSQL_VECTOR_IMAGE` (default `mysql:9.0`). Preserve
the existing GIS job. Publish redacted image/version/test-count diagnostics as an artifact and
leave hosted distance execution as a separate capability-gated job.

- [ ] **Step 4: Run module, static, and documentation checks**

```bash
./gradlew :bluetape4k-exposed-mysql8:test \
  :bluetape4k-exposed-mysql8:checkKotlinAbi \
  detekt --no-daemon --console=plain
git diff --check
```

Expected: vector and GIS tests, ABI, detekt, and Markdown whitespace checks pass. A missing
hosted HeatWave endpoint remains explicitly `PENDING (capability not provisioned)` and does not
invalidate the MySQL 9+ column/binding required proof.

---

### Task 7: consumer issue handoff and final verification

**Files:**
- No source edits in `exposed-workshop` or `exposed-r2dbc-workshop` from this branch.
- Follow-up issue contracts: `exposed-workshop#286`, `exposed-r2dbc-workshop#250`.

- [ ] **Step 1: Verify the production PR only links the consumer work**

The production PR description links #286 and #250 and states that their examples are separate
consumer changes. Do not copy workshop examples into this repository or add a JDBC dependency to
the R2DBC consumer path.

- [ ] **Step 2: Run the final exact-head verification set**

```bash
git diff --check
./gradlew :bluetape4k-exposed-mysql8:test \
  :bluetape4k-exposed-mysql8:checkKotlinAbi \
  detekt --no-daemon --console=plain
git status --short --branch
```

Expected: no known local errors, no untracked production files, all required checks tied to the
same commit, and no claim that Community `DISTANCE()` execution was proven without a provisioned
HeatWave/MySQL AI endpoint.

- [ ] **Step 3: Commit in reviewable Lore slices**

Use separate commits for RED tests, capability/adapter, deterministic tests, integration fixture,
and docs/CI. Every commit must include `Constraint`, `Rejected`, `Confidence`, `Scope-risk`,
`Directive`, `Tested`, and `Not-tested` trailers. PR creation is allowed only after the exact-head
test and ABI evidence is collected; merge remains a separate explicit approval gate.

---

## 계획 자체 검토 기록

- SPW-01 PASS: issue #1007, branch/worktree, Exposed 1.6.1 source evidence, module paths, and
  MySQL official capability links are named in the design and this plan.
- SPW-02 PASS: file map, public/internal boundaries, guard behavior, failure modes, tests,
  fixture, docs, ABI, CI, consumer handoff, rollback boundary, and exact commands are covered.
- SPW-03 PASS: reader-facing prose is Korean; API names, commands, URLs, versions, and required
  machine tokens remain unchanged.
- SPW-04 PASS: no generic fallback, no Oracle scope, no automatic HeatWave detection, and no
  reuse of the MySQL 8 fixture are repeated in the implementation steps.
- SPW-05 PASS: heading hierarchy, tables, fenced Kotlin/bash blocks, checkbox steps, and paths
  were read back after writing; no placeholder marker or unspecified step remains.

## Stop conditions and handoff

This plan's first execution checkpoint ends after Task 1's targeted Gradle command produces the
expected unresolved-API RED failure and the RED-only commit is recorded. At that point production
implementation is the next GREEN step; no PR or merge is created in the RED checkpoint.
