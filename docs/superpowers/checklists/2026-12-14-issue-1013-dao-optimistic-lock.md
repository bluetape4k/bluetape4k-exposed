# Issue #1013 DAO optimistic-lock implementation checklist

- **Repository:** `bluetape4k/bluetape4k-exposed`
- **Issue:** #1013
- **Epic:** #1003
- **Work type:** Type A full feature
- **Base:** `develop` at `20ac4de4da48e33e51568c7eeb80a635a9376e93`
- **Branch:** `feat/issue-1013-dao-optimistic-lock`
- **Scope:** Exposed 1.6.1 DAO `VersionedEntity` bases, atomic single-row flush, auditable fields, regression tests, bilingual README, KDoc, ABI
- **Excluded:** JPA lifecycle/retry, private Exposed state, implicit `EntityBatchUpdate` fallback, new module, workshop consumer examples

## Router and receipt

- [x] **WF-00 — Read the AGENTS.md hierarchy**
  - **Evidence:** User, workspace, repository, `bluetape-workflow`, `bluetape-kotlin-patterns`, `ecc-kotlin-exposed`, `test-driven-development`, and `bluetape-writer` guidance were read before mutation.
- [x] **WF-01 — Classify**
  - **Evidence:** Type A is required for a new public DAO API, lifecycle integration, concurrency fixtures, ABI, and documentation.
- [x] **WF-02 — Write the first concrete plan**
  - **Evidence:** `docs/superpowers/specs/2026-12-14-issue-1013-dao-optimistic-lock-design.md` and `docs/superpowers/plans/2026-12-14-issue-1013-dao-optimistic-lock-plan.md` name the files, gates, exclusions, and delivery boundary.
- [x] **WF-03 — Obtain first-plan approval**
  - **Evidence:** The user approved continuing the next open issue; implementation proceeded in the approved isolated worktree.
- [x] **WF-04 — Load execution contracts**
  - **Evidence:** Workflow common gates, Kotlin patterns, Exposed contracts, TDD, and writer artifact gates were loaded.
- [x] **WF-04A — Initialize machine-readable evidence**
  - **Evidence:** Run `20261214T121146Z-bea4c40d` is bound to the issue-1013 component and current session; owner fencing remains helper-managed.
- [x] **WF-05 — Execute gates in dependency order**
  - **Evidence:** RED, implementation, tests, docs, ABI, review, receipt, commit, PR, and hosted CI are recorded below as they complete.
- [ ] **WF-06 — Repair weak gates**
  - **Evidence:** Any later failure must be repaired and its dependent evidence rerun before delivery.

## Common gates

- [x] **CL-01 — Create before mutation**
  - **Evidence:** The isolated worktree, checklist, spec, plan, and receipt were established before production implementation; the first implementation commit contains only the RED fixture and design artifacts.
- [x] **CL-02 — Classify every item**
  - **Evidence:** Required source, test, docs, ABI, review, and delivery items are listed; only human review is N/A under the documented single-developer lane.
- [x] **CL-03 — Respect dependency order**
  - **Evidence:** RED compile preceded production API edits; the later batch-path repair was followed by fresh targeted tests, full H2 DAO tests, ABI, and detekt.
- [x] **CG-01 — Re-read authority**
  - **Evidence:** Issue #1013, linked #1005/#1011/#1012 contracts, Exposed 1.6.1 source, current diff, and branch base were re-read during implementation.
- [x] **CG-02 — Query historical/current evidence**
  - **Evidence:** Existing #1011/#1012 design and review artifacts were used; live issue/PR state remains authoritative for delivery.
- [x] **CG-03 — Protect user work and boundaries**
  - **Evidence:** Canonical `develop` remained clean at `20ac4de4…`; changes are confined to `.worktrees/feat/issue-1013-dao-optimistic-lock`; unrelated worktrees were preserved.
- [x] **CG-04 — Apply policy and audience boundaries**
  - **Evidence:** KDoc and README prose are Korean/English reader-facing pairs; operational checklist prose is English; transaction, retry, and cancellation ownership stays with callers.
- [x] **CG-05 — Reuse ecosystem patterns**
  - **Evidence:** Existing `Auditable`, `UserContext`, optimistic exception hierarchy, DAO cache APIs, Bluetape assertions, and Exposed 1.6.1 public APIs are reused; no runtime dependency was added.
- [x] **CG-06 — Prove public and documentation contracts**
  - **Evidence:** `VersionedEntity.kt`, EN/KO README sections, KDoc, and `api/bluetape4k-exposed-dao.api` describe the same single-flush and batch restriction.
- [x] **CG-07 — Lock behavior and run targeted proof**
  - **Evidence:** RED compilation failed before the API existed; fresh H2 `VersionedEntityTest` passes 6 cases including success, conflict, missing row, retry, no-op, and batch rejection.
- [x] **CG-08 — Serialize heavyweight checks**
  - **Evidence:** DAO H2 tests ran as one sequential Gradle process; no concurrent Testcontainers/database lane was started.
- [x] **CG-09 — Evaluate the lesson gate**
  - **Evidence:** The lesson below records the batch-cache ordering and detekt refactor corrections; SPW-01..05 and KO-01..07 read-back passed, with `audit-korean-terms.mjs --json` returning `findings: []`.
- [ ] **CG-10 — Converge the final pre-PR proof**
  - **Evidence:** Fresh full H2 DAO suite, ABI, detekt, diff check, inline review, lesson, and exact commit head must all be present before push.
- [ ] **CG-11 — Verify PR delivery authority**
  - **Evidence:** Issue #1013 and this approved Type A plan authorize a Korean issue-linked PR to `develop`; final metadata read-back is pending.
- [ ] **CG-12 — Publish exact head branch**
  - **Evidence:** Pending commit and remote SHA read-back.
- [ ] **CG-12A — Refresh guidance before PR creation**
  - **Evidence:** Pending final re-read of current guidance, PR template, and linked issue.
- [ ] **CG-13 — Create and verify the PR**
  - **Evidence:** Pending Korean PR with `## DoD Status` as its final section.
- [ ] **CG-14 — Pass CI and inline review**
  - **Evidence:** Local inline review is pending final artifact read-back; hosted CI and GitHub thread state are pending PR creation.
- [ ] **CG-15 — Report merge-ready**
  - **Evidence:** Pending exact-head CI/review/mergeability proof.
- [ ] **CG-16 — Obtain fresh merge approval**
  - **Evidence:** Must remain pending until a merge-ready report is delivered.
- [ ] **CG-17 — Execute and verify the merge**
  - **Evidence:** Out of the current delivery step; requires fresh user approval.
- [ ] **CG-17A — Synchronize canonical checkout**
  - **Evidence:** Out of the current delivery step; requires a verified merge.
- [ ] **CG-17B — Clean authorized task work**
  - **Evidence:** Out of the current delivery step; preserve the feature worktree until merge is verified.
- [ ] **CG-18 — Index committed lessons in canonical GNO**
  - **Evidence:** Pending merge, canonical sync, and cleanup.

## RED/GREEN and artifact gates

- [x] **RED-01 — Add DAO versioned fixture**
  - **Evidence:** `VersionedEntityTest.kt` was created before the production class and initially failed to compile on missing `VersionedAuditableEntity`/flush API symbols.
- [x] **GREEN-01 — Add VersionedEntity production API**
  - **Evidence:** `VersionedEntityBase` performs one `UPDATE ... WHERE id AND version`, preserves pending writes on failure, registers success, rejects persisted batch flush, and passes the targeted suite.
- [x] **GREEN-02 — Add auditable integration**
  - **Evidence:** `VersionedAuditableEntity` writes business fields, version, `updatedBy`, and `CurrentTimestamp` in one statement and refreshes after success; H2 verifies the row and in-memory values.
- [x] **TEST-01 — Cover conflict lifecycle**
  - **Evidence:** Conflict keeps the old version and pending write set, distinguishes missing rows, supports caller refresh/retry, and proves no-op and batch behavior.
- [x] **DOC-01 — Update KDoc and bilingual README**
  - **Evidence:** `VersionedEntity.kt`, `exposed/dao/README.md`, and `exposed/dao/README.ko.md` document SQL shape, exceptions, caller-owned transaction/retry, and batch boundaries.
- [x] **ABI-01 — Update and check public ABI**
  - **Evidence:** `updateKotlinAbi` records only the new versioned package; `checkKotlinAbi` passes. `checkProductionAbi` is not registered for this module and is recorded as N/A with task inventory evidence.
- [x] **REVIEW-01 — Complete inline seven-tier review**
  - **Evidence:** `docs/superpowers/reviews/2026-12-14-issue-1013-7-tier-review.md` records all seven tiers, resolved P2/P3 implementation findings, P0/P1/P2/P3=0, and `N/A (single-developer lane)` for human review.
- [ ] **DELIVERY-01 — Commit, push, PR, CI, exact-head read-back**
  - **Evidence:** Pending after final review and lesson read-back.

## Writer gate for checklist, review, and lesson

- [x] **SPW-01 — Lock audience, purpose, and evidence**
  - **Evidence:** Exposed maintainers are the readers; issue, branch, Exposed 1.6.1 source, tests, ABI, and commands are named above.
- [x] **SPW-02 — Satisfy artifact contracts**
  - **Evidence:** This checklist records scope, dependency order, expected evidence, rollback/rerun points, and approval boundaries; review and lesson files cover their dedicated contracts.
- [x] **SPW-03 — Apply Korean technical register**
  - **Evidence:** Korean KDoc/README/review/lesson preserve API names, commands, exception names, URLs, and exact versions; naturalness and terminology audits are recorded before commit.
- [x] **SPW-04 — Verify technical meaning and traceability**
  - **Evidence:** Claims map to `VersionedEntity.kt`, `VersionedEntityTest.kt`, README examples, ABI diff, Gradle output, and issue #1013.
- [x] **SPW-05 — Read back and record writer DoD**
  - **Evidence:** Final Markdown read-back, `git diff --check`, and Korean terminology audit are required before the final pre-PR checklist transition.

## Status

- **Current state:** Local GREEN for the production API, fresh H2 DAO suite, ABI, detekt, inline review, lesson, receipt checks, and terminology audit; commit, PR, and hosted CI remain pending.
- **P0/P1:** 0 known; final inline review must confirm.
- **N/A:** Human-review subgate only (`N/A (single-developer lane)`); `checkProductionAbi` task is not registered for this module.
- **Blocked:** 0.
