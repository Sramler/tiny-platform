# Cross-context migration adapters

This module owns the existing one-time credential and PBAC data conversions.
It is an outer infrastructure adapter, not an identity domain service or an
online authorization API. Boot packages the changelogs and depends on this module;
identity, access-control, workflow and scheduling modules must not depend on it.

The conversions validate complete policy releases using workflow and scheduling
metadata. Moving them into identity-access-management would create a cycle because
workflow-camunda7 already depends on identity-access-management.

The relocation preserves the SQL, transactions, material hashes, immutable receipts,
policy validation, strong session invalidation and compare-and-set checks. There
are no old-package forwarding classes. Existing changelog identities stay unchanged;
only the exact recorded pre-relocation checksums are accepted. Never use `ANY`,
clear checksums or replay an applied credential migration to validate packaging.

Tests: `mvn -o -pl tiny-platform-migration -am -Dtest=AccountPasswordMigrationTest,PlatformGovernanceReviewerMigrationTest,RoleBasedPresentationPolicyMigrationTest -Dsurefire.failIfNoSpecifiedTests=false test`.
Runtime validation uses the original IDEA DEBUG dev application and local tiny_web.
