Maintenance-only workload governance (forward-only)

This tool does not run App, create a USER request, grant new actions, publish policy,
restore disabled principals, or extend original user delegation authentication.

PREVIEW: approved ticket mode=PREVIEW and previewPrincipal (one existing registered
principal). Target binding must match the actual database/server, published policy
head, operator and drained all-writer freeze. Explicit runtimeStoredTimeZone must
match the reviewed transport storedTimeZone; there is no timezone default.
Native JDBC preview returns the current revision/digest/expiry and the complete
ordered grant-set SHA computed from actual native civil timestamps in that zone.
Do not recreate that SHA with Python timestamp heuristics.

EXECUTE: approved ticket mode=EXECUTE pins the SHA of a private reviewed plan:
  schemaVersion: 1
  kind: PBAC_WORKLOAD_GOVERNANCE_REVIEWED_PLAN
  binding: complete TargetBinding (same ticket, operator, freeze, head, target)
  command: commandId,verb,principal,expectedRevision,expectedDigest,
           grantSetSha256,expectedExpiresAt,replacementDigest,renewedUntil
All fields are required; inapplicable replacementDigest/renewedUntil are JSON null.
ROTATE: replace only an active principal's digest. New runtime secret must match.
RENEW: only active principal and every active grant, explicitly up to 30 days.
REVOKE: permanent disable; there is no restore/delete/re-register operation.
The receipt hashes the complete binding and command, including actual plan SHA.
Same UUID changed operator/freeze/head/target/plan rejects; retry does not extend.

Run govern_workloads_maintenance.py --repo <exact-reviewed-repo> --java <java>
 --python <python> --classes <reviewed-exact-class-dir>
 --classpath-file <private-frozen-cp> --runtime-manifest <private-frozen-manifest>
 --manifest <reviewed-implementation-manifest> --intent <private-reviewed-ticket>
 --freeze <private-all-writer-freeze> --governance <private-plan>
 --schemas <private-pinned-current-schemas> --transport <private-pinned-transport>
 --output <fresh-private-result-directory>

Ticket also pins repositoryPath, maintenanceImplementationSha256,
maintenanceClasspathSha256, runtimeDependencyManifestSha256,
maintenanceBridgeSha256, schemasSha256, transportSha256, approvedPlanSha256,
writerFreezeSha256 and runtimeStoredTimeZone.
The ticket must also pin javaExecutablePath and javaExecutableSha256 to the
actual reviewed executable; executable substitution or symlinks are rejected.
The operational maintenance bridge authenticates the actual operator and drained
writers; no fake test authority.

Receipt 425 is immutable for UPDATE/DELETE and requires reviewed forward recovery.
Failure is NOT_CONFIRMED: reconcile receipt/current principal/audit before retry.
Do not delete receipts or infer that a timeout means rollback.

Evidence: owned-r7.log uses actual published head, original Doc3, real principal
credential verification, exact source/policy, single physical JDBC/JPA renewal
and audit. 425 actual migrations/immutable guards are tested against an owned
schema; full authoritative master startup and actual cluster maintenance are
separate root-owned gates and must not be inferred from isolated javac.
