Offline maintenance workload registration; private review batch, not applied to standard_cluster.

A standalone CLI uses one explicit JDBC connection and one audit-only EntityManagerFactory.
It does not run SpringBoot, component scanning, scheduling, Camunda or export Workers.
JDBC/JPA/MANDATORY offline technical audit share that connection and owning RR transaction.
No USER is fabricated, existing workload registration is not overwritten, and policy head is not published.

Approved intent kind: PBAC_WORKLOAD_REGISTRATION_CHANGE_TICKET, approved=true.
Exact target fields: environment=standard_cluster, database, namespace, deploymentUid,
serverUuid, headEpoch, headDigest (ABSENT for0), operatorIdentity from actual kubectl auth whoami.
The referenced writer freeze must name every reviewed writerDeployment name+UID,
include the app and mysql-business-example-ssh, declare NO_OTHER_TARGET_DATABASE_SESSIONS,
writersDrained=true and a finite offset-aware validUntil. Every named deployment must have
replicas=0 and every owned old writer pod drained. The current SQL session count excludes
only the transport probe itself and the one once-bound maintenance JDBC connection ID.
The same target/operator/freeze/server/head is checked before registration and beforeCommit.
No conversion change-ticket kind is accepted as a workload registration ticket.

Intent digest fields:
 writerFreezeSha256, approvedPlanSha256, catalogSha256, registrationSha256, schemasSha256,
 transportSha256, maintenanceBridgeSha256, maintenanceImplementationSha256,
 maintenanceClasspathSha256, runtimeDependencyManifestSha256.
All evidence/transport files are regular nonsymlink files with no group/other permissions.
Transport JSON has exactly jdbcUrl,username,password,storedTimeZone. It is a local restricted
credential file supplied by root maintenance. Credentials are never CLI arguments or log output.
URL must be mysql and cannot contain embedded user/password parameters or authority userinfo.
Registry schemas must be the formal actual App inventory artifact, not the older workflow-only schema.

Registration input is the approved prepare_workloads.py database-registration-review.json
(5 principals with digests, exact starts/expires <=30d, 98 reviewed positive finite grants,
expectedPrincipalAbsent/expectedGrantSetAbsent=true). Root binds its SHA and official catalog/schema.
No Kubernetes Secret API reads/writes, deployment changes, application startup or live DB export occur in launcher.
The authority bridge performs only the specifically required read-only kubectl and SQL fence checks.

Compile the reviewed 3 Java sources (CLI plus existing OfflineWorkloadAudit and
ReviewedWorkloadRegistration) with the explicitly reviewed runtime dependency classpath.
Run the wrapper only after root reviews the generated implementation/class manifest SHA:
 python3 register_workloads_maintenance.py --repo <repo> --java <approved-java>
 --python <approved-python> --classes <reviewed-classes-dir>
 --classpath-file <private-frozen-classpath-file> --runtime-manifest <frozen-dependency-manifest>
 --manifest <private-manifest>
 --intent <private-approved-workload-ticket> --freeze <private-writer-freeze>
 --registration <private-registration-review> --schemas <formal-App-schema>
 --transport <private-explicit-JDBC-transport> --output <fresh-private-receipt-directory>
Arguments here are paths, never credential literals. Output is a fresh0700 directory with0600 log/receipt.

NOT_CONFIRMED (including timeout or failure after an uncertain commit) requires read-only reconciliation
of the exact original principal set and technical audit before any retry. There is no implicit overwrite,
new credential generation, policy publication, TTL renewal, or automatic retry.

Evidence:
 javac compile successful (no Maven).
 authority_contract_test.py 7 component checks PASS; mocked kubectl/SQL, not live evidence.
 MaintenanceSingleConnectionOwnedRunner 4 real SQL scenarios PASS; latest fullmaster-owned-r3.log
 uses the actual full SpringLiquibase master, one random exact tp_pbac_UUID DB created and cleaned:
  onePhysicalConnectionOneAuditEmfFive98Head0;
  actualSameEmfAuditFailureAllRollback;
  fifthDuplicateRollbackPreviousFour;
  beforeCommitFenceDriftAtomicRollback.
 These owned tests use an explicitly owned operational fence; they do not impersonate live deployment authority.
 Full live maintenance CLI, kubectl operational checks and official cluster cutover remain unexecuted.

The earlier copied runtime (318 dependency JARs / 2405 main classes) is historical evidence,
not the current executable bundle. Its obsolete copied JAR/class files were removed on2026-10-09
to reclaim disk; source, manifests and receipts were retained. Before live execution, create one
fresh frozen runtime from the exact final Boot application classpath and formal schema inventory.
Do not include unrelated standalone-server classes or retired authorization components.
All frozen JAR/class content SHA256 and exact file sets must be checked before invoking Java.
Test class roots are excluded. Reviewed first-party runtime resources are copied into ordered
frozen resource roots; the exact resource paths and contents are included in the runtime manifest.
Mutable original repo target directories and original local Maven repo JAR contents are not loaded.
Registration tickets must pin javaExecutablePath and javaExecutableSha256 to the
actual reviewed executable. The wrapper rejects an unreviewed executable, replaced
bytes or a symlink before any maintenance process starts.
