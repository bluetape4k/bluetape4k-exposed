# #1013 DAO Entity 원자적 낙관적 잠금 구현 계획

> **실행 규칙:** 격리 worktree `.worktrees/feat/issue-1013-dao-optimistic-lock`에서
> 각 production 변경 전에 해당 테스트를 RED로 확인한다. Exposed DAO batch 경계는
> 안전한 fallback을 만들지 않고 명시적 제한으로 검증한다.

## 목표와 완료 기준

`VersionedEntity` contract와 reusable base를 통해 Exposed DAO Entity의 단건
flush를 원자적 version CAS로 만들고, versioned audit Entity에서 업무·version·
`updatedBy`·DB `updatedAt`을 같은 UPDATE로 기록한다. 충돌 시 pending state를
성공처럼 확정하지 않으며, API/ABI/KDoc/README/회귀 테스트를 함께 제공한다.

## 단계별 작업

### 1. 설계 및 RED fixture

- [ ] 설계 문서와 이 계획을 읽고 source/API path를 확정한다.
- [ ] `exposed/dao/src/test/.../versioned/VersionedEntityTest.kt`에
  `VersionedEntityBase`/`VersionedAuditableEntity` 사용 예와 다음 RED를 추가한다.
  - concurrent-like stale Entity 두 개 중 하나만 flush 성공
  - conflict 후 `writeValues`, version, cache identity 보존
  - no-op flush와 missing-row 예외
  - audit fields와 version의 원자성
  - persisted batch flush 제한
- [ ] `./gradlew :bluetape4k-exposed-dao:test --tests '*VersionedEntityTest'`
  를 실행해 새 production API 부재 또는 기대 동작 불일치 RED를 기록한다.

### 2. VersionedEntity production API

- [ ] `exposed/dao/src/main/kotlin/io/bluetape4k/exposed/dao/versioned/VersionedEntity.kt`
  에 interface, `VersionedEntityBase`, 단건 flush helper를 추가한다.
- [ ] public `writeValues` snapshot/clear, 조건부 `IdTable.update`, 사후 version
  진단, 성공 시 `storeWrittenValues`, `Transaction.registerChange`를 구현한다.
- [ ] `nextVersion` 증가와 version column 직접 write 금지를 검증하고, batch에는
  명시적인 `UnsupportedOperationException`을 반환한다.
- [ ] RED 테스트를 다시 실행해 success/conflict/no-op/missing/batch GREEN을 만든다.

### 3. Auditable integration

- [ ] `VersionedAuditableEntity`가 기존 `Auditable` contract와 `UserContext`를
  재사용하도록 구현한다.
- [ ] 성공 SQL에서 `updatedBy`와 `CurrentTimestamp`를 version assignment와 함께
  기록하고, 성공 후 `refresh(false)`로 DB timestamp를 in-memory에 반영한다.
- [ ] INSERT는 기존 `createdBy`/`createdAt` 동작을 유지하고, audit no-op 및
  conflict에서 DB audit 필드가 변하지 않는지 테스트한다.

### 4. 문서·ABI·리뷰 artifact

- [ ] `exposed/dao/README.md`, `README.ko.md`에 API 예제, single-flush/batch
  제한, conflict/rollback/retry 책임을 EN/KO parity로 추가한다.
- [ ] 새 public API KDoc을 한국어로 작성하고 `api/bluetape4k-exposed-dao.api`
  baseline을 생성/갱신한다.
- [ ] `docs/superpowers/checklists/2026-12-14-issue-1013-dao-optimistic-lock.md`
  에 SPW-01..05와 검증 명령을 기록한다.
- [ ] `docs/superpowers/reviews/2026-12-14-issue-1013-7-tier-review.md`에
  inline 7-tier, P0/P1/P2/P3 처분과 독립 review N/A 경계를 남긴다.

### 5. 검증 및 delivery

- [ ] targeted DAO test를 H2와 사용 가능한 지원 DB에서 순차 실행한다.
- [ ] `:bluetape4k-exposed-dao:compileKotlin`, `detekt`, `checkKotlinAbi`,
  `checkProductionAbi`, module test와 `git diff --check`를 실행한다.
- [ ] receipt required checks (`red-test`, `targeted-test`, `compile`, `abi`,
  `docs`, `diff-review`)와 component/lane evidence를 exact head에 기록한다.
- [ ] Lore commit으로 커밋하고 Korean PR을 생성한다. hosted CI와 exact-head
  review/thread read-back이 끝나면 merge-ready 보고만 하고 사용자 merge 승인을
  기다린다.

## 위험과 대응

| 위험 | 대응 |
| --- | --- |
| EntityBatchUpdate가 version predicate를 잃음 | persisted batch를 명시적으로 거부하고 테스트·README에 고정 |
| interceptor 재귀 flush | public `writeValues` snapshot/clear 후 단건 update, 성공/실패 state read-back |
| conflict 후 stale 성공 상태 | update 1행 이전에는 `storeWrittenValues`/refresh를 호출하지 않고 pending writes 복원 |
| DB timestamp가 client 값으로 변질 | SQL body에 `CurrentTimestamp`를 넣고 성공 후 `refresh(false)` |
| UUID/custom ID 신규 entity 오판 | public `EntityCache.data` identity로 persisted 여부 확인 후 신규는 upstream insert 위임 |
| ABI 또는 문서 parity 누락 | ABI task, EN/KO read-back, diff-check를 delivery gate로 실행 |

## 완료 상태 형식

- `DONE`: 구현·문서·ABI·targeted/full verification·receipt·PR CI exact head가 모두 확인됨
- `PENDING`: PR/hosted CI 또는 사용자 merge 승인만 남음
- `BLOCKED`: source/API 또는 환경 문제로 안전한 검증이 불가능하며 재현 증거가 있음

