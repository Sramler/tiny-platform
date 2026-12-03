Historical governance bootstrap codec compatibility (2026-10-31)

The legacy source writer remains retired for deployments with pbac_source_authorization and requires its original separately reviewed bootstrap state; do not run it on current tiny_web or revive any source.

The read-only Java codec bridge no longer treats the pure execution contract as a configured permission registry. Its inputs are plan.json, actual-application-schemas.json, and the separately reviewed schema SHA-256. The existing runner passes its hash-bound --schemas input. Both historical bridges share the schema artifact reader in ValidateHumanSelfPlan and must be compiled/frozen together; freeze_maintenance_runtime.py already compiles all three official validators. Missing or mismatched evidence fails closed; no Frozen seed/default fallback. Compatibility compilation is not write authorization.
