# 후보 1 구현 계획: R2DBC DAO 고급 Entity API

## 선행 조건

- Epic #1003과 production #1004, workshop #283/#252가 2.2.0 milestone에
  연결된 live issue임을 확인한다.
- `develop`에서 semantic branch/worktree를 만들고 canonical worktree는
  수정하지 않는다.
- 설계 문서의 P0/P1을 해결한 뒤 RED 테스트부터 작성한다.

## 작업 순서

### 1. RED 테스트

1. `ExposedR2dbcRepositoryTest`에 `findByIds`/`forIds`의 빈·누락·중복 ID
   결과를 검증하는 테스트를 추가한다.
2. ID update와 조건 update의 0/1/다건 callback semantics를 검증한다.
3. `reload(flush = false/true)`가 dirty 값을 재조회하고 pending update를
   선택적으로 반영하는지 검증한다.
4. 기존 R2DBC contract의 Flow cancellation 경계와 PostgreSQL 경로에 새
   repository API를 연결한다.
5. 새 API가 없을 때 테스트가 컴파일되지 않거나 실패하는 RED를 기록한다.

검증 명령:

```bash
./gradlew :bluetape4k-exposed-r2dbc-dao:test --tests '*ExposedR2dbcRepositoryTest'
```

### 2. production API

1. `ExposedR2dbcRepository.kt`에 upstream `EntityClass`를 얇게 위임하는
   default method를 추가한다.
2. callback은 `E.() -> Unit`, 조회 결과는 기존 `Flow<E>` 추상화를 사용한다.
3. KDoc에 transaction, Flow lifetime, flush 및 0/다건 semantics를 적는다.

검증 명령:

```bash
./gradlew :bluetape4k-exposed-r2dbc-dao:compileKotlin
```

### 3. 문서/consumer

1. `exposed/r2dbc-dao/README.md`와 `README.ko.md`에 고급 API 표와 예제를
   추가한다.
2. published consumer fixture가 `findByIds`, update, reload를 compile/test
   하도록 확장한다.
3. JDBC DAO dependency가 유입되지 않았는지 Gradle dependency 검사를 한다.

### 4. 검증과 리뷰

1. H2 targeted test를 실행한다.
2. `EXPOSED_TEST_DB=POSTGRESQL` contract test를 실행한다(환경이 없으면
   정확한 미실행 사유를 기록한다).
3. API baseline/check, detekt, `git diff --check`를 실행한다.
4. 설계 수용 기준과 테스트 결과를 대조하고 P0/P1을 0으로 만든다.

## 롤백

production API는 default method만 추가하므로 실패 시 새 메서드와 문서,
테스트를 함께 되돌리면 기존 repository 동작으로 복귀한다. canonical
`develop`에는 PR 승인 전까지 쓰지 않는다.

## 완료 조건

- 모든 수용 기준이 테스트/정적 검증 증거와 연결됨
- 변경 파일이 후보 1 범위와 workshop consumer 계약으로 제한됨
- PR 생성·CI·merge는 별도 사용자 승인 후 진행
