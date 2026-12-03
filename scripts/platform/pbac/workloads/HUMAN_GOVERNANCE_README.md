# Reviewed human workload governance maintenance

This is an explicit installation-maintenance entry, not a normal role-assignment API or a self-approval exception. It establishes new finite human governance sources for two distinct platform subjects. Online workload-source proposals still require independent approval and their original evidence. Existing roles, receipts, credentials and retired sources are not adopted.

## Actual boundary

`HumanWorkloadGovernanceMaintenanceCli` uses the current database `JdbcOperationConfiguration`, including configuration version and field capabilities. It does not reconstruct permissions from a supplied manifest or use a legacy policy initializer. `ReviewedHumanWorkloadGovernance` writes activation receipts and installation audit in the same JPA transaction and reuses immutable human-governance receipt/lifecycle tables.

The local adapter is explicitly `local-dev`. It verifies:

- Actual OS UID/user and hardware host UUID; namespace is `local-dev:<uid>` and operator is `<uid>:<username>@<lowercase-host-uuid>`.
- Deployment UID is SHA-256 of `hostUuid + newline + realRepositoryPath + newline + SHA256(originalCommandBytes)`.
- Pinned original launch command, freeze and intent files; all writer entrances must be explicitly declared, including `TinyPlatformBootApplication`.
- Every declared writer process is absent and every declared listening port is free. Process inspection failure rejects the command.
- Same physical JDBC connection, actual database/server UUID, current policy head, current versioned operation configuration, and no other target-database sessions. Explicit global PROCESS visibility is required; an own-session-only view is insufficient.
- The actual Java executable and every file in the executing classpath against the exact reviewed runtime manifest, again before commit. Use a frozen classpath: live target/classes changes invalidate the command.

This adapter does not claim Kubernetes deployment identity. It does not stop applications or terminate sessions. Operators must stop all declared writers and drain connections before invoking it. Missing deployment/stop evidence is a blocker, not an implied permission to proceed.

## Invocation and phases

Nine arguments, in order:

```
HumanWorkloadGovernanceMaintenanceCli \
  REPOSITORY INTENT_JSON FREEZE_JSON ORIGINAL_COMMAND_JSON \
  RUNTIME_MANIFEST_JSON TRANSPORT_JSON PLAN_JSON ROLLBACK_EVIDENCE_JSON OUTPUT_JSON
```

All input evidence files must be private regular files. The output must not exist. Do not put passwords on the command line or commit the transport file.

Intent kind is `HUMAN_WORKLOAD_GOVERNANCE_CHANGE_TICKET`. Required common fields: `mode`, boolean `approved`, exact `binding`, `repositoryPath`, `originalCommandSha256`, `runtimeSha256`, `registryVersion`, `transportSha256`, `storedTimeZone`, `approvedPlanSha256`. Provision additionally requires explicit `approvedMaximumSeconds`; apply additionally pins `rollbackEvidenceSha256`.

Phases:

1. `SNAPSHOT`: plan contains explicit `proposerId`/`reviewerId`; returns current account snapshot digests without creating sources. It still requires the actual stopped-writer fence.
2. `VERIFY_PROVISION`: full reviewed plan, original fixed starts/ends, separate capabilities and bounded grant ceilings. Executes the full source/assignment/audit transaction, rolls it back and independently compares fingerprints of affected tables. Auto-increment gaps may remain; no usable authority may remain.
3. `APPLY_PROVISION`: requires the exact successful rollback evidence, matching plan/runtime/target/version and unchanged database fingerprint. Executes once; the original provision UUID is permanently consumed.
4. `VERIFY_REVOKE`: plan contains `provisionCommandId` and `expectedInputSha256` from the original installation receipt. Runs exact-source permanent revocation and rolls it back with the same independent fingerprint check.
5. `APPLY_REVOKE`: requires matching rollback proof and unchanged baseline. Revokes the receipt-owned assignments and activations, disables the new roles and retains immutable history. Expiry must not prevent cleanup.

A successful process exit alone is not online acceptance. Inspect the output mode and `committed` flag and reconcile the immutable database receipt. After provisioning, independently authenticate both users and prove online propose/approve behavior; after revocation, prove old sessions are refused. A lost output or timeout requires read-only reconciliation, never an automatic new UUID or replay.

## JSON shapes

Freeze fields are exactly `kind=LOCAL_DEV_WRITERS_FROZEN`, `validUntil` (explicit UTC instant), `allWriterEntrancesDeclared=true`, `databaseSessionDrain=NO_OTHER_TARGET_DATABASE_SESSIONS`, and `writerEntrances=[{name, processMarker, ports:[integer]}]`.

The runtime manifest is `kind=HUMAN_GOVERNANCE_FROZEN_RUNTIME`, `javaPath`, `javaSha256`, ordered absolute `classpath`, and complete `files=[{path,sha256}]`. Manifest hash is the reviewed `runtimeSha256`. Symlinked runtime artifacts and undeclared files are rejected.

A provision plan follows `ReviewedHumanWorkloadGovernancePlan.Plan`; its conditions use the official `PolicyReleaseCodec` JSON representation. Grant ceilings explicitly include field rules or JSON null. The parser rejects unknown envelope fields. Runtime schema validation remains mandatory after parsing.

## Validation status

The current local tests exercise plan contracts, receipt encoding and malformed command/freeze envelopes without touching the database. They do not prove a real stopped-writer run, rollback, source activation, online independent approval or permanent revocation. Those are separate required acceptance steps.
