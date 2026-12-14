# Issue #1011 VersionedRecord implementation checklist

- **Repository:** `bluetape4k/bluetape4k-exposed`
- **Issue:** #1011
- **Work type:** Type B fast track
- **Base:** `develop` at `87238c24e4fd99207afbc2bbe0322a9b02ce8683`
- **Branch:** `feat/issue-1011-versioned-record`
- **Scope:** additive core/JDBC/R2DBC record-version contract, tests, KDoc, bilingual README, ABI proof
- **Excluded:** DAO `Entity.flush()` (#1013), auditable repository integration (#1012), external workshop changes

## Router and receipt

- [x] **WF-00 — Read the AGENTS.md hierarchy**
  - **Action:** Read user, workspace, repository, and Kotlin/workflow guidance before classification.
  - **Evidence:** `/Users/debop/.codex/AGENTS.md`, `/Users/debop/work/bluetape4k/.github/docs/workspace/AGENTS.md`, repository `AGENTS.md`, `bluetape-workflow`, `bluetape-kotlin-patterns`.
  - **Failure:** Stop before mutation if any governing guidance is unreadable.
- [x] **WF-01 — Classify**
  - **Action:** Classify the local additive public API as Type B.
  - **Evidence:** Existing modules only; no new dependency/module/architecture; issue #1011 and live source inventory.
  - **Failure:** Reclassify to Type A if scope expands across repositories or architecture.
- [x] **WF-02 — Write the first concrete plan**
  - **Action:** Present ordered API, test, documentation, ABI, PR, and CI plan.
  - **Evidence:** Korean plan in active thread, including branch `feat/issue-1011-versioned-record` and base `develop`.
  - **Failure:** Remain read-only until plan exists.
- [x] **WF-03 — Obtain first-plan approval**
  - **Action:** Record explicit user approval before implementation mutation.
  - **Evidence:** User message: `승인. 격리 worktree에서 #1011 RED 테스트부터 진행해.`
  - **Failure:** Do not edit production/test code without approval.
- [x] **WF-04 — Load execution contracts**
  - **Action:** Load common gates and Kotlin testing/compatibility/final checklists.
  - **Evidence:** `checklist-contract.md`, `common-gates.md`, `testing.md`, `compatibility.md`, `checklist.md`, `ecc-kotlin-exposed/SKILL.md` read before mutation.
  - **Failure:** Stop and load missing references.
- [x] **WF-04A — Initialize machine-readable evidence**
  - **Action:** Initialize and start receipt run for the approved Type B scope.
  - **Evidence:** Run `20261214T054930Z-199628ea`, sequence 3, state `running`; initial receipt head `0d9cab8b4f784eaa0086e861e12fb8932f9bacd57349aba3873b1f811a9c67f7`.
  - **Failure:** Diagnose receipt corruption or keep mutation blocked.
- [x] **WF-05 — Execute gates in dependency order**
  - **Action:** Complete checklist rows in order and attach fresh evidence.
  - **Evidence:** Receipt sequences 4–21 cover RED/GREEN, targeted and module tests, docs/ABI, inline review, final review, hosted CI, and delivery component evidence.
  - **Failure:** Mark failed/pending and block dependent work.
- [x] **WF-06 — Repair weak gates**
  - **Action:** Repair any failed or stale proof and rerun affected dependents.
  - **Evidence:** Receipt input schema was corrected before recording final checks; three Maven Central HTTP 429 failures were re-run and passed before final CI read-back.
  - **Failure:** Keep run pending or blocked.

## Common gates

- [x] **CL-01 — Create before mutation**
  - **Action:** Instantiate this checklist before changing source or tests.
  - **Evidence:** This tracked checklist exists in the isolated worktree before RED test edits.
  - **Failure:** Stop and reconstruct the checklist.
- [x] **CL-02 — Classify every item**
  - **Action:** Mark required, conditional, or N/A items with scope evidence.
  - **Evidence:** Type B scope and explicit exclusions above; N/A is not used for required tests or ABI.
  - **Failure:** Treat unclassified items as required and unchecked.
- [x] **CL-03 — Respect dependency order**
  - **Action:** Run receipt/preflight, worktree, RED, GREEN, docs/ABI, review, and delivery in order.
  - **Evidence:** Ordered plan and receipt sequence.
  - **Failure:** Re-run affected downstream proof after any reorder.
- [x] **CG-01 — Re-read authority**
  - **Action:** Re-read current guidance and approved plan immediately before PR creation and final verification.
  - **Evidence:** Fresh repository/workspace/user guidance anchors, issue #1011 metadata, feature head `2b2fbd9d`, canonical `develop`/`origin/develop` `87238c24`, and PR template read-back completed.
  - **Failure:** Stop before PR creation.
- [x] **CG-02 — Query historical/current evidence**
  - **Action:** Search GNO collections and verify live issue/PR state.
  - **Evidence:** `bluetape4k-github` query had no result; `bluetape4k-docs` found the #1005 plan; `bluetape4k-wiki` had no result; live #1011/#248/#284/#293 read-back completed.
  - **Failure:** Do not make history-dependent decisions from stale index results.
- [x] **CG-03 — Protect user work and boundaries**
  - **Action:** Keep canonical `develop` untouched and implement only in isolated worktree.
  - **Evidence:** Root clean at `87238c24e4fd99207afbc2bbe0322a9b02ce8683`; worktree `feat/issue-1011-versioned-record`; unrelated worktrees preserved.
  - **Failure:** Preserve unrelated state and stop on boundary drift.
- [x] **CG-04 — Apply policy and audience boundaries**
  - **Action:** Keep KDoc/README/issue-facing prose Korean and operational checklist prose English.
  - **Evidence:** Repository language policy and scoped files above.
  - **Failure:** Repair language or unauthorized surface drift.
- [x] **CG-05 — Reuse ecosystem patterns**
  - **Action:** Reuse existing `updateByIdOptimistic`, `OptimisticLockException`, fixtures, `bluetape4k-assertions`, and README structure.
  - **Evidence:** Current JDBC/R2DBC source and tests inspected; no new dependency planned.
  - **Failure:** Stop before introducing a new abstraction or dependency.
- [x] **CG-06 — Prove public and documentation contracts**
  - **Action:** Add Korean KDoc, EN/KO README examples, and consumer-style tests for the new overload.
  - **Evidence:** `VersionedRecord` and JDBC/R2DBC overload KDoc, four bilingual README examples, and core/JDBC/R2DBC consumer-style tests are present; `git diff --check` passes.
  - **Failure:** Block delivery of undocumented public behavior.
- [x] **CG-07 — Lock behavior and run targeted proof**
  - **Action:** Write RED tests first, then run targeted compile/test and module validation.
  - **Evidence:** Fresh RED output preceded implementation; targeted core/JDBC/R2DBC tests and full affected module tests passed with recorded counts.
  - **Failure:** Return to implementation; do not accept retry-only passes.
- [x] **CG-08 — Serialize heavyweight checks**
  - **Action:** Run DB/Testcontainers-backed checks sequentially by module and dialect.
  - **Evidence:** Core, JDBC, and R2DBC module tests were run sequentially with H2/PostgreSQL/MySQL V8 coverage; hosted matrix completed afterward.
  - **Failure:** Discard ambiguous parallel evidence and rerun sequentially.
- [x] **CG-09 — Evaluate the lesson gate**
  - **Action:** Decide whether a novel reusable lesson is required after RED/GREEN and review.
  - **Evidence:** `docs/lessons/2026-12-14-issue-1011-versioned-record.md` records the Kotlin generic-bound compiler failure, extension-based repair, verification, and prevention rules.
  - **Failure:** Resolve before PR creation.
- [x] **CG-10 — Converge final pre-PR proof**
  - **Action:** Complete Kotlin final checklist, inline review, clean diff, and exact local head.
  - **Evidence:** P0=0/P1=0 inline review, full affected tests/detekt/ABI pass, Korean terminology audit has zero findings, `git diff --check` passes, and feature worktree is clean at `7d642af8`.
  - **Failure:** Keep PR creation blocked.
- [x] **CG-11 — Verify PR delivery authority**
  - **Action:** Re-read approved authority for `bluetape4k/bluetape4k-exposed`, base `develop`, head branch.
  - **Evidence:** Issue #1011 and approved Type B plan authorize `bluetape4k/bluetape4k-exposed`, base `develop`, head `feat/issue-1011-versioned-record`; live issue is OPEN in milestone `2.2.0`, assigned to `debop`.
  - **Failure:** Stop before push/PR.
- [x] **CG-12 — Publish exact head branch**
  - **Action:** Push only the converged feature branch and read back SHA.
  - **Evidence:** `git push --set-upstream origin feat/issue-1011-versioned-record` succeeded; local and remote exact head both resolve to `7d642af846feeed3d30c66184f484b85619d7ea1` before this checklist status commit.
  - **Failure:** Stop on mismatch.
- [x] **CG-12A — Refresh guidance before PR creation**
  - **Action:** Re-read guidance, PR template, and linked issue immediately before `gh pr create`.
  - **Evidence:** Fresh guidance anchors, PR template `templates/pr-body-step-dod.md`, issue #1011 body, refs, and no existing PR for this head were read back.
  - **Failure:** Reconcile and rerun affected gates.
- [x] **CG-13 — Create and verify the PR**
  - **Action:** Create Korean issue-linked PR with final `## DoD Status` and verify metadata.
  - **Evidence:** PR #1016 `https://github.com/bluetape4k/bluetape4k-exposed/pull/1016` targets `develop`; metadata includes labels `documentation`, `feature`, `test`, milestone `2.2.0`, assignee `debop`, and the body/read-back was verified. The pre-status-commit head was `7d642af846feeed3d30c66184f484b85619d7ea1`.
  - **Failure:** Repair live PR before CI.
- [x] **CG-14 — Pass CI and inline review**
  - **Action:** Verify exact-head CI, review/thread read-back, and single-developer inline review.
  - **Evidence:** Exact-head hosted run `49228290664` completed successfully after a 429-only retry (34 passed, 8 intentional skips, 0 failures); PR #1016 at `7d642af846feeed3d30c66184f484b85619d7ea1` is `MERGEABLE`/`CLEAN`, with zero reviews/comments/threads; P0=0/P1=0 and human review is `N/A (single-developer lane)`.
  - **Failure:** Repair failed/stale evidence.
- [x] **CG-15 — Report merge-ready**
  - **Action:** Report exact PR/head, checks, review, and remaining merge gate.
  - **Evidence:** Receipt required checks are `9/9`; hosted CI has `34` passed and `8` intentional skips; merge rows CG-16/17/17A/17B/18 remain unchecked pending fresh approval and closeout.
  - **Failure:** Repair missing proof.
- [ ] **CG-16 — Obtain fresh merge approval**
  - **Action:** Wait for explicit approval for the exact PR/head.
  - **Evidence:** New user approval after CG-15.
  - **Failure:** Remain pending; never auto-merge.
- [ ] **CG-17 — Execute and verify the merge**
  - **Action:** Merge only after fresh approval and verify merged SHA.
  - **Evidence:** Live merged PR and merge commit.
  - **Failure:** Stop and diagnose.
- [ ] **CG-17A — Synchronize canonical checkout**
  - **Action:** Sync root `develop` to merged base while preserving unrelated worktrees.
  - **Evidence:** Local/upstream SHA and clean/preserved state.
  - **Failure:** Keep closeout pending.
- [ ] **CG-17B — Clean authorized task work**
  - **Action:** Remove only proven merged #1011 worktree/branch after sync.
  - **Evidence:** Cleanup list and ancestry proof.
  - **Failure:** Preserve ambiguous state.
- [ ] **CG-18 — Index committed lessons in canonical GNO**
  - **Action:** Index any committed lesson only after canonical sync and cleanup.
  - **Evidence:** `gno update`, relevant embed, representative search, canonical SHA.
  - **Failure:** Repair from canonical checkout.

## #1011 RED stage

- [x] **RED-01 — Add core contract test**
  - **Action:** Add a production-package test proving `VersionedRecord<Int>` and `VersionedRecord<Long>` expose read-only version values.
  - **Evidence:** Test compiles only after the production contract exists; before implementation it must fail for the missing symbol.
  - **Failure:** Fix fixture/test shape without adding production code.
- [x] **RED-02 — Add JDBC record-overload tests**
  - **Action:** Add tests calling the planned `record` overload for Int success/conflict/missing and Long success.
  - **Evidence:** Compile failure identifies missing overload/contract while existing id-based tests remain unchanged.
  - **Failure:** Do not implement production API during RED.
- [x] **RED-03 — Add R2DBC record-overload tests**
  - **Action:** Add equivalent suspend tests for Int success/conflict/missing and Long success.
  - **Evidence:** Compile failure identifies missing overload/contract; no JDBC dependency enters R2DBC.
  - **Failure:** Keep production source unchanged.
- [x] **RED-04 — Capture RED result**
  - **Action:** Run core/JDBC/R2DBC targeted tests and read the compiler/test failure.
  - **Evidence:** Fresh command outputs and exact missing API diagnostics.
  - **Failure:** If failure is fixture-only, repair tests and rerun RED.

## Post-RED implementation and completion

- [x] **GREEN-01 — Implement shared VersionedRecord contract**
  - **Evidence:** `exposed/core/.../VersionedRecord.kt`; core test 1/1.
- [x] **GREEN-02 — Implement JDBC/R2DBC overloads by delegation**
  - **Evidence:** Public constrained extensions in `JdbcRepository.kt` and `R2dbcRepository.kt`; existing ID overload remains the single update implementation.
- [x] **GREEN-03 — Run targeted and module tests**
  - **Evidence:** Targeted core 1/1, JDBC 31/31, and R2DBC 32/32 across H2, PostgreSQL, and MySQL V8; full core 324 passing/5 pending, JDBC 620/20 pending, and R2DBC 437/17 pending; affected detekt tasks pass.
- [x] **DOC-01 — Update KDoc and EN/KO README parity**
  - **Evidence:** JDBC/R2DBC EN/KO README sections document the record overload, explicit `nextVersion`, repository-owned `extractId`, and caller-owned transaction/rollback/retry/cancellation boundaries.
- [x] **ABI-01 — Update/check core/JDBC/R2DBC ABI only for intended additions**
  - **Evidence:** `api/bluetape4k-exposed-core.api`, `api/bluetape4k-exposed-jdbc.api`, and `api/bluetape4k-exposed-r2dbc.api` contain only the intended interface/extensions; `checkKotlinAbi` and `checkProductionAbi` pass.
- [x] **REVIEW-01 — Complete single-developer inline source/API/test/docs review**
  - **Evidence:** Inline seven-tier pass over core contract, JDBC/R2DBC constrained extensions, fixtures/tests, EN/KO README, ABI diff, transaction/exception boundaries, and history/scope; P0=0, P1=0. Human review is `N/A (single-developer lane)` under repository policy.
- [x] **DELIVERY-01 — Commit, push, PR, CI, exact-head read-back**
  - **Evidence:** Commits, remote branch, PR #1016 metadata, exact-head hosted CI rerun, receipt `final-review`/`ci`, and mergeability/review/thread read-back are complete; this checklist status update is the final documentation commit before a fresh CI run.

## Lesson writer gate

- [x] **SPW-01 — Lock audience, purpose, and evidence**
  - **Evidence:** Korean maintainer-facing lesson; source paths, compiler diagnostic, test counts, ABI commands, and current PR/merge boundary are identified.
- [x] **SPW-02 — Satisfy the lesson contract**
  - **Evidence:** The lesson includes context, discovery/repair, decision, verification, missed assumption, prevention rules, and DoD status.
- [x] **SPW-03 — Apply Korean technical register**
  - **Evidence:** Korean naturalness checklist read; technical identifiers and exact compiler diagnostic preserved; no promotional or vague claims.
- [x] **SPW-04 — Verify technical meaning and traceability**
  - **Evidence:** Claims match the implemented source, fresh test/ABI output, and README changes.
- [x] **SPW-05 — Read back and record writer DoD**
  - **Evidence:** Final Markdown read-back and `audit-korean-terms.mjs --json` returned zero findings for the lesson and changed Korean README files.

## Status

- **Current state:** Implementation, RED/GREEN tests, full affected tests, detekt, bilingual documentation, ABI, lesson, inline review, PR metadata, receipt final review, and hosted CI are confirmed; merge and closeout remain pending.
- **Required checks:** `9/9` receipt checks passed; hosted CI `34` passed and `8` intentional path-filtered skips
- **N/A:** `1` human-review subgate (`N/A (single-developer lane)`); no required implementation/verification item waived
- **Blocked:** 0
