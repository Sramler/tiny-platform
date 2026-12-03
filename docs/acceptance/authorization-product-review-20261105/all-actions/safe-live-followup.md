# Remaining live acceptance boundaries

No destructive MySqlIT may be pointed at tiny_web. No test in this review creates or drops a database. New unit fixtures do not establish InnoDB commit/rollback, real workload credentials, or browser success.

## Existing three dynamic integration cases

- Tenant demo generation fail and expire: production cleanup explicitly rejects an already-active transaction, so wrapping its public method in a rollback transaction is **not a valid safe adaptation**. Use a dedicated formally authorized generation request through the existing UI/API, capture generation ID and baseline row counts, let its finite consent naturally expire, then let the existing registered workload execute expiry. For fail, use only a dedicated private test generation and its actual owner/epoch through the existing worker lifecycle; do not manufacture workload credentials, mutate state/lease rows, or inject failure into shared runs. If no supported formal command can cause fail safely, retain an explicit live acceptance gap rather than invoke the private cleanup service with fabricated state. Cleanup through the existing generation cleanup lifecycle; verify no dedicated generation rows remain except intentional audit/receipts.
- Tenant avatar deletion: use a dedicated existing authorized test account, capture its empty avatar baseline, upload a small test image through the official interface, delete through the official interface with returned revision, read back absent and reject stale revision. This writes account-owned material and therefore needs the user's authorized test-account scope; do not use the administrator/reviewer or overwrite a real avatar. No new account/authorization may be inferred from this plan.

## Scheduling

Use an existing dedicated test chain and workload, never production schedules. Current unit fixtures verify PEP and scope/object rejection, but cannot prove run/node transitions or atomic rollback. A complete live test requires formally authorized tenant test identity, published immutable test graph, current revision, and existing worker. Snapshot state before each operation; perform only the named test chain/node; for revoked identity use the old session after formal revocation and verify no revision/status change. Do not simulate success by changing tenant_id or grant rows. Viewport can use a dedicated user's test graph and restore its original JSON by the normal CAS command; do not change administrator preferences.

These are executable acceptance prerequisites and compensation boundaries, **not results**. The parent task must attach actual run receipts before marking live closure.
