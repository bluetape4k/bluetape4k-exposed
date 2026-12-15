# Module exposed-mysql8

English | [한국어](./README.ko.md)

`exposed-mysql8` adds MySQL 8.0+ spatial data support to JetBrains Exposed ORM.

It maps JTS geometry values to MySQL spatial columns, keeps SRID handling explicit, and exposes Exposed expressions for relationship predicates, measurements, metadata, and selected topology operations.

## Column DSL Coverage

![MySQL8 GIS column DSL coverage](../../docs/images/readme-diagrams/exposed-mysql8-diagram-01.png)

## Serialization Flow

![MySQL8 GIS serialization flow](../../docs/images/readme-diagrams/exposed-mysql8-diagram-02.png)

## Overview

- **Geometry
  types**: Point, LineString, Polygon, MultiPoint, MultiLineString, MultiPolygon, GeometryCollection, Geometry (generic)
- **Coordinate system**: WGS84 (SRID 4326) by default
- **Spatial
  functions**: relationship predicates, measurement expressions, metadata expressions, and selected topology helpers
- **MySQL only**: Works exclusively with `MysqlDialect`
- **Serialization path**:
    - PreparedStatement binding uses MySQL Internal Format (`4-byte SRID LE + WKB`)
    - SQL literal path uses `ST_GeomFromWKB(..., srid, 'axis-order=long-lat')`

## Supported Geometry Types

| Type               | JTS Class            | Description               |
|--------------------|----------------------|---------------------------|
| POINT              | `Point`              | Single coordinate         |
| LINESTRING         | `LineString`         | Line segment              |
| POLYGON            | `Polygon`            | Closed area               |
| MULTIPOINT         | `MultiPoint`         | Multiple points           |
| MULTILINESTRING    | `MultiLineString`    | Multiple line segments    |
| MULTIPOLYGON       | `MultiPolygon`       | Multiple closed areas     |
| GEOMETRYCOLLECTION | `GeometryCollection` | Mixed geometry collection |
| GEOMETRY           | `Geometry`           | Generic (any type)        |

## Table Extension Functions

```kotlin
class Locations: LongIdTable("locations") {
    val name = varchar("name", 255)
    val point = geoPoint("point")                    // POINT
    val line = geoLineString("line")                 // LINESTRING
    val area = geoPolygon("area")                    // POLYGON
    val multiPoint = geoMultiPoint("multi_point")   // MULTIPOINT
    val path = geoMultiLineString("path")           // MULTILINESTRING
    val zones = geoMultiPolygon("zones")            // MULTIPOLYGON
    val collection = geoGeometryCollection("coll")  // GEOMETRYCOLLECTION
    val geom = geoGeometry("geom")                  // GEOMETRY (generic)
}
```

All extension functions use SRID 4326 (WGS84) by default. You can specify a different SRID as the second argument. The examples below use `Locations` as the already-instantiated table inside a MySQL transaction.

```kotlin
val point = geoPoint("location", srid = 3857)  // Web Mercator
```

## WGS84 Coordinate Helpers

**Coordinate order convention**: longitude (X-axis) first, latitude (Y-axis) second

```kotlin
// Point
val seoul = wgs84Point(lng = 126.9780, lat = 37.5665)
val busan = wgs84Point(lng = 129.0756, lat = 35.1796)

// Polygon (auto-closed — first coordinate equals last coordinate)
val korea = wgs84Polygon(
    126.0 to 37.0,
    129.0 to 37.0,
    129.0 to 33.0,
    126.0 to 33.0,
    126.0 to 37.0  // or auto-closed
)

// Rectangular Polygon
val area = wgs84Rectangle(
    minLng = 126.0, minLat = 37.0,
    maxLng = 128.0, maxLat = 38.0
)

// LineString
val route = wgs84LineString(
    126.9780 to 37.5665,  // Seoul
    127.1086 to 37.2171,  // Gyeonggi
    127.1086 to 36.4405   // Chungcheong
)

// MultiPoint, MultiLineString, MultiPolygon
val points = wgs84MultiPoint(seoul, busan)
val lines = wgs84MultiLineString(route1, route2)
val areas = wgs84MultiPolygon(area1, area2)
```

## Spatial Relationship Functions

Nine spatial predicate functions are provided. All return `Op<Boolean>` and can be used in WHERE clauses.

```kotlin
// ST_Contains — Does A fully contain B?
Locations.selectAll()
    .where { Locations.area.stContains(Locations.point) }
    .toList()

// ST_Within — Is A inside B?
Locations.selectAll()
    .where { Locations.point.stWithin(Locations.area) }
    .toList()

// ST_Intersects — Do A and B intersect? (includes containment)
Locations.selectAll()
    .where { Locations.area.stIntersects(otherGeom) }
    .toList()

// ST_Disjoint — Are A and B completely separate?
Locations.selectAll()
    .where { Locations.point.stDisjoint(otherPoint) }
    .toList()

// ST_Overlaps — Do A and B partially overlap? (excludes full containment)
Locations.selectAll()
    .where { Locations.area.stOverlaps(otherArea) }
    .toList()

// ST_Touches — Do A and B touch only at their boundaries?
Locations.selectAll()
    .where { Locations.line.stTouches(otherLine) }
    .toList()

// ST_Crosses — Does A cross B? (e.g., a line crossing a polygon)
Locations.selectAll()
    .where { Locations.line.stCrosses(otherLine) }
    .toList()

// ST_Equals — Are A and B geometrically equal?
Locations.selectAll()
    .where { Locations.point.stEquals(otherPoint) }
    .toList()

// ST_DWithin — Is A within distance (meters) of B?
Locations.selectAll()
    .where { Locations.point.stDWithin(otherPoint, distance = 5_000.0) }
    .toList()
```

## Spatial Measurement Functions

Functions for computing distances, lengths, and areas. All return `Expression<Double>`.

```kotlin
// ST_Distance — Planar distance between two geometries (meters, SRID 4326)
val distExpr = Locations.point1.stDistance(Locations.point2)
val distance = Locations.select(distExpr).single()[distExpr]  // Double

// ST_Distance_Sphere — Spherical distance (meters, accounts for Earth's curvature)
val distSpherExpr = Locations.point1.stDistanceSphere(Locations.point2)
val distSphere = Locations.select(distSpherExpr).single()[distSpherExpr]  // Double

// ST_Length — Length of a LineString or MultiLineString (meters)
val lengthExpr = Locations.line.stLength()
val length = Locations.select(lengthExpr).single()[lengthExpr]  // Double

// ST_Area — Area of a Polygon or MultiPolygon (square meters)
val areaExpr = Locations.area.stArea()
val area = Locations.select(areaExpr).single()[areaExpr]  // Double
```

## Spatial Property Functions

Functions that return geometry metadata.

```kotlin
// ST_AsText — WKT (Well-Known Text) string
val textExpr = Locations.point.stAsText()
val text = Locations.select(textExpr).single()[textExpr]  // e.g. "POINT(126.978 37.5665)"

// ST_SRID — Returns the SRID value
val sridExpr = Locations.point.stSrid()
val srid = Locations.select(sridExpr).single()[sridExpr]  // e.g. 4326

// ST_GeometryType — Returns the geometry type name
val typeExpr = Locations.point.stGeometryType()
val typeName = Locations.select(typeExpr).single()[typeExpr]  // e.g. "POINT"
```

## Topology Helper Functions

`stUnion`, `stDifference`, and `stIntersection` return WKT strings by wrapping MySQL topology results with `ST_AsText(...)`.

`stBuffer`, `stCentroid`, and `stEnvelope` remain available as deprecated APIs because MySQL has geographic-SRS limitations for SRID 4326. Prefer them only when the target SRS and geometry type are known to be safe.

## Usage Examples

### Basic CRUD

```kotlin
transaction(db) {
    // Create
    Locations.insert {
        it[name] = "Seoul"
        it[point] = wgs84Point(lng = 126.9780, lat = 37.5665)
        it[area] = wgs84Rectangle(126.0, 37.0, 127.5, 38.0)
    }

    // Read
    Locations.selectAll()
        .where { Locations.name eq "Seoul" }
        .singleOrNull()

    // Update
    Locations.update({ Locations.name eq "Seoul" }) {
        it[point] = wgs84Point(126.9780, 37.5665)
    }

    // Delete
    Locations.deleteWhere { name eq "Seoul" }
}
```

### Filtering by Spatial Condition

```kotlin
transaction(db) {
    val zone = wgs84Rectangle(126.0, 37.0, 127.0, 38.0)

    // Find all points within the zone
    val pointsInZone = Locations.selectAll()
        .where { Locations.point.stWithin(zone) }
        .toList()

    // Find all areas overlapping the zone
    val overlappingAreas = Locations.selectAll()
        .where { Locations.area.stIntersects(zone) }
        .toList()
}
```

### Distance-Based Search

```kotlin
transaction(db) {
    val myLocation = wgs84Point(126.9780, 37.5665)

    // Places within 5km of my location
    val nearby = Locations.selectAll()
        .where { Locations.point.stDWithin(myLocation, distance = 5_000.0) }
        .toList()
}
```

### Sorting by Distance

```kotlin
transaction(db) {
    val myLocation = wgs84Point(126.9780, 37.5665)
    val distExpr = Locations.point.stDistance(myLocation)

    // Sort by distance
    val sorted = Locations.select(Locations.id, Locations.name, distExpr)
        .orderBy(distExpr to SortOrder.ASC)
        .toList()

    sorted.forEach { row ->
        val distance = row[distExpr]
        println("Place: ${row[Locations.name]}, Distance: ${distance.toInt()}m")
    }
}
```

### Area Calculation

```kotlin
transaction(db) {
    val areas = Locations.select(Locations.name, Locations.area.stArea())
        .map { row ->
            val areaValue = row[Locations.area.stArea()]  // m²
            Pair(row[Locations.name], areaValue / 1_000_000)  // Convert to km²
        }
}
```

## Table Declaration Notes

Geometry columns check the current dialect while the table is instantiated. Declare geometry tables as classes and instantiate them inside a transaction so `MysqlDialect` is available.

```kotlin
// Prohibited: object initialization can run before the MySQL dialect is active.
object Locations : LongIdTable("locations") {
    val point = geoPoint("point")  // IllegalStateException!
}

// Correct: instantiate the table inside a transaction.
class Locations : LongIdTable("locations") {
    val point = geoPoint("point")
}

transaction(db) {
    val table = Locations()
    SchemaUtils.create(table)
    // use...
}
```

## Technical Requirements

| Item         | Version                            |
|--------------|------------------------------------|
| **MySQL**    | 8.0+ (Testcontainers: `mysql:8.0`) |
| **JTS Core** | 1.20.0 or later                    |
| **Exposed**  | v1 (JetBrains)                     |
| **SRID**     | 4326 (WGS84, default)              |

## Dependency

```kotlin
implementation("io.github.bluetape4k.exposed:bluetape4k-exposed-mysql8:${bluetape4kVersion}")
```

Dependencies provided by this module:

- `org.jetbrains.exposed:exposed-core`
- `org.jetbrains.exposed:exposed-dao`
- `org.jetbrains.exposed:exposed-jdbc`
- `org.locationtech.jts:jts-core`

## Notes

### MySQL Dialect Only

All extension functions work exclusively with `MysqlDialect`. Calling them with any other DBMS will throw an
`IllegalStateException`.

```kotlin
// Cannot use with PostgreSQL or other databases
val point = geoPoint("location")  // IllegalStateException: geoPoint is only supported with MySQL dialect
```

### Geographic-SRS Caveats

Some MySQL spatial functions such as `ST_Centroid()` and `ST_Envelope()` throw
`ER_NOT_IMPLEMENTED_FOR_GEOGRAPHIC_SRS` when used with a geographic SRID (4326). This module keeps those APIs deprecated and documents the risk rather than presenting them as general-purpose WGS84 helpers.

### Coordinate Order

WGS84 (SRID 4326) uses **longitude-latitude** axis order. All helper functions follow this convention.

```kotlin
// ✅ Correct
wgs84Point(lng = 126.9780, lat = 37.5665)

// ❌ Wrong (swapping latitude and longitude cannot be corrected automatically)
wgs84Point(lng = 37.5665, lat = 126.9780)
```

## Test Pattern

Tests use Testcontainers to automatically start MySQL 8.0.

```kotlin
abstract class AbstractMySqlGisTest: AbstractExposedTest() {
  companion object: KLogging() {
        @JvmStatic
        val mysqlContainer: MySQL8Server = MySQL8Server.Launcher.mysql

        @JvmStatic
        val db: Database by lazy {
            Database.connect(
                url = mysqlContainer.jdbcUrl + "?allowPublicKeyRetrieval=true&useSSL=false",
                driver = "com.mysql.cj.jdbc.Driver",
                user = mysqlContainer.username ?: "test",
                password = mysqlContainer.password ?: "test",
            )
        }
    }

    protected fun withGeoTables(vararg tables: Table, statement: JdbcTransaction.() -> Unit) {
        transaction(db) {
            runCatching { SchemaUtils.drop(*tables) }
            SchemaUtils.create(*tables)
        }
        try {
            transaction(db) { statement() }
        } finally {
            transaction(db) {
                runCatching { SchemaUtils.drop(*tables) }
            }
        }
    }
}
```

Core regression tests:

```bash
./gradlew :bluetape4k-exposed-mysql8:test --tests "io.bluetape4k.exposed.mysql8.gis.GeometryColumnTypeTest"
./gradlew :bluetape4k-exposed-mysql8:test --tests "io.bluetape4k.exposed.mysql8.gis.MySqlWkbUtilsTest"
```

## Native VECTOR (MySQL 9.0+)

The same artifact also provides a thin adapter for MySQL's native `VECTOR` column through
`io.bluetape4k.exposed.mysql8.vector`. It delegates serialization, binary binding, result decoding,
and native distance SQL generation to Exposed 1.6.1.

```kotlin
import io.bluetape4k.exposed.mysql8.vector.mysqlCosineDistance
import io.bluetape4k.exposed.mysql8.vector.mysqlVector
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

object ProductEmbeddings : Table("product_embeddings") {
    val id = integer("id")
    val embedding = mysqlVector("embedding", dimensions = 3)
}

transaction(db) {
    SchemaUtils.create(ProductEmbeddings)
    ProductEmbeddings.insert {
        it[id] = 1
        it[embedding] = floatArrayOf(0.1f, 0.2f, 0.3f)
    }

    // The expression renders native DISTANCE(..., 'COSINE') SQL.
    val distance = ProductEmbeddings.embedding.mysqlCosineDistance(
        floatArrayOf(0.1f, 0.2f, 0.3f)
    )
}
```

`dimensions` must be `null` or greater than `1`. A fixed-dimension column rejects a mismatched
`FloatArray` before JDBC execution. Table registration is lazy outside a transaction, but SQL,
binding, and rendering fail fast unless the active transaction uses `MysqlDialect` on MySQL 9.0+
(`MysqlVectorSupport.requireSupported()`). Oracle and non-MySQL dialects are not supported.

| Capability | MySQL Community/Testcontainers 9.0+ | HeatWave/MySQL AI capability matrix |
|------------|-------------------------------------|--------------------------------------|
| DDL, binding, insert/select/update, and dimension checks | Verified | Verified |
| Native distance SQL generation | Verified | Verified |
| Executing `DISTANCE()` | Not asserted by the default fixture | Opt in with `MYSQL_VECTOR_DISTANCE_CAPABILITY=heatwave` and a secret-injected endpoint |

The default vector fixture is a separate `org.testcontainers.mysql.MySQLContainer` using
`MYSQL_VECTOR_IMAGE` (default `mysql:9.0`); the existing `MySQL8Server` GIS fixture is not a vector
fixture. Run the vector contract tests with:

```bash
EXPOSED_TEST_DB=MYSQL_VECTOR \
  ./gradlew :bluetape4k-exposed-mysql8:test \
  --tests "io.bluetape4k.exposed.mysql8.vector.*"
```

## References

- [JTS Topology Suite](https://github.com/locationtech/jts)
- [MySQL GIS Functions](https://dev.mysql.com/doc/refman/8.0/en/spatial-function-reference.html)
- [WGS84 / SRID 4326](https://en.wikipedia.org/wiki/Web_Mercator_projection#EPSG:4326)
