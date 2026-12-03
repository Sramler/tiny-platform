# Handler reconciliation closure

Read-only baseline (2026-11-05, tiny_web): instance 871 is PLATFORM, attempt 1, FAILED with no delegation; handler ledger UNKNOWN, consumed=false, local_exited=true, execution_epoch=1, authorization_lease=NULL, updated_at 2026-10-10 06:56:37.921060. The same refusal exists before migrations 499/500 (496/498 backend logs). No credentials or original source can safely be reconstructed.

Implemented 501 adds independent technical reconciliation state, reason, failure count, first/last failure time and next attempt. Exact missing original lease is BLOCKED. Other failures retry with exponential delay bounded at 300 seconds. Candidate polling excludes blocked and not-yet-due rows. Business phase, consumed, original lease and instance state are not changed by this bookkeeping. Failure updates compare instance, tenant, attempt and physical epoch; blocking additionally checks the lease is still NULL to avoid racing valid publication. No account or grant changes.

Existing authorized control status exposes a read-only reconciliation DTO. Frontend displays blocked/retry reasons without modifying allowedActions. No new authorization or endpoint.

Automated execution: `/private/tmp/handler-reconcile-reviewed-final.log`, reactor BUILD SUCCESS, 16 tests across HandlerReconciliationBoundaryTest (5), SchedulingDelegatedExecutionTest (4), HandlerControlControllerTest (2), JobControlHandlerContractTest (5). Includes missing-proof refusal without claim/consume, technical retry record, valid original lease normal path and concurrent-state SQL predicates. Frontend worker reports 12 component tests and type checking passed.

Actual SpringLiquibase 501 application startup and subsequent 871 technical status/quiet-log verification are pending parent live acceptance. Unit tests do not substitute this verification. This change does not repair 871's missing authority or make its historical result consumable.

Independent review fixes: observation query/cancel exceptions now propagate to reconciliation retry (interruption flag preserved), rather than silently clearing the failure state. Unsupported/unregistered handlers retain the read-only reconciliation payload and no control actions. Both success and failure updates compare a dedicated monotonic reconcile_revision and refuse to overwrite BLOCKED; source/physical epoch predicates remain. Tests call the actual handler query failure path and assert it was reached. No remote exception message is exposed in the status DTO or log.
