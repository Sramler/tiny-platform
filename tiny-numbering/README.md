# Tiny Numbering

`tiny-numbering` provides tenant-isolated business numbering. The current
delivery includes the executable allocation slice: immutable published-rule
lookup, MySQL-backed distributed sequence allocation, controlled rendering,
reservation/binding/release/expiry/void/replacement operations, an embedded starter, and a
standalone Spring gRPC server/client.

The name is intentionally `numbering`: this module does not own files or the
application-document aggregate. A future `tiny-document` domain may consume
`NumberingFacade` for document numbers while this module also serves contracts,
work orders, cases, and other business identifiers.

## Three consumption modes

### 1. Direct modules

Use `tiny-numbering-core` and implement its ports, or add `tiny-numbering-jdbc`
and construct `DefaultNumberingService` explicitly. This is intended for
applications that own their Spring configuration and do not want auto-configuration.
The constructor requires an explicit `DocumentNumberTransactionExecutor`; production
integrations must provide a real REQUIRED transaction implementation so replacement
cannot degrade into a partial two-step operation.

### 2. Embedded Spring Boot starter

Add:

```xml
<dependency>
  <groupId>com.tiny</groupId>
  <artifactId>tiny-numbering-spring-boot-starter</artifactId>
</dependency>
```

The starter configures JDBC adapters and `NumberingFacade` when a
`JdbcClient` and transaction manager exist. The host application remains the
service lifecycle owner and must apply `db/tiny-numbering-schema.sql` through
its own Liquibase master changelog.

### 3. Standalone Spring gRPC service

Deploy `tiny-numbering-server` on multiple nodes behind an HTTP/2-capable gRPC
load balancer. Consumers add `tiny-numbering-client` and configure the logical
channel:

```yaml
spring:
  grpc:
    client:
      channel:
        tiny-numbering:
          target: static://tiny-numbering.internal:9090
          ssl:
            enabled: true
```

`tiny-numbering-client` exposes the same `NumberingFacade`. Its gRPC
request deliberately does not contain `tenantId`; the server derives
`tenant_id` from the authenticated JWT. Production should use TLS or mTLS and
service OAuth2 credentials. Plaintext is only appropriate for isolated tests.

The client auto-configures Spring gRPC's standard bearer interceptor whenever
the host provides a `TokenSupplier`. For a service identity, expose Spring
gRPC's `ClientCredentialsTokenSupplier`; for an authenticated inbound request,
provide a tenant-preserving token-relay supplier. The module does not store a
client secret or accept a tenant ID from caller payloads.

The opt-in real cluster gate is `scripts/verify-grpc-mysql-dual-node.sh`. It
requires two distinct live gRPC targets backed by the same MySQL schema, a
published rule available to both test tenants, and one valid JWT per tenant.
It verifies unauthenticated rejection, cross-node idempotency, concurrent
uniqueness, and tenant isolation. TLS is the default; only isolated CI may set
`NUMBERING_E2E_PLAINTEXT=true`.

For release acceptance use `scripts/verify-production-readiness.sh preprod`.
The `production-evidence` mode additionally requires readable mTLS, node failover,
alert-routing, and disaster-recovery evidence files. Runtime backlogs are exposed as
`tiny_numbering_operational_items{kind="..."}` when a Micrometer registry is present.

## Standalone configuration

Required environment variables:

```text
NUMBERING_DB_URL
NUMBERING_DB_USERNAME
NUMBERING_DB_PASSWORD
NUMBERING_OAUTH2_ISSUER_URI
NUMBERING_GRPC_SSL_BUNDLE
```

Optional:

```text
NUMBERING_GRPC_PORT=9090
NUMBERING_GRPC_SSL_ENABLED=true
NUMBERING_HTTP_PORT=8080
```

The standalone server owns its Liquibase lifecycle. Embedded consumers must
include the module SQL in their existing migration chain instead of relying on
runtime table creation.

## Current boundary

### Rule management HTTP API

When `tiny-numbering-web` is present, it auto-configures tenant-scoped endpoints:

```text
POST /sys/numbering/rules/drafts
POST /sys/numbering/rules/structured-drafts
GET  /sys/numbering/rules/{ruleCode}/versions/{version}/structured
PUT  /sys/numbering/rules/{ruleCode}/versions/{version}/structured?expectedVersionLock=0
POST /sys/numbering/rules/{ruleCode}/versions/{version}/preview
POST /sys/numbering/rules/{ruleCode}/versions/{version}/detailed-preview
POST /sys/numbering/rules/{ruleCode}/versions/{version}/publish
GET  /sys/numbering/rules
GET  /sys/numbering/rules/{ruleCode}/versions
POST /sys/numbering/rules/{ruleCode}/versions/{version}/copy-to-draft
POST /sys/numbering/rules/{ruleCode}/versions/{version}/schedule-publication
POST /sys/numbering/rules/{ruleCode}/versions/{version}/retire
DELETE /sys/numbering/rules/{ruleCode}/versions/{version}
GET  /sys/numbering/numbers
GET  /sys/numbering/numbers/{allocationId}/history
GET  /sys/numbering/numbers/export
POST /sys/numbering/numbers/manual
POST /sys/numbering/numbers/{allocationId}/release
POST /sys/numbering/numbers/{allocationId}/void
POST /sys/numbering/numbers/{allocationId}/replace
POST /sys/numbering/business-flow/external-numbers
POST /sys/numbering/business-flow/relations
GET  /sys/numbering/business-flow/{aggregateType}/{aggregateId}/external-numbers
GET  /sys/numbering/business-flow/{aggregateType}/{aggregateId}/relations
```

They require the canonical authorities `numbering:rule:create`,
`numbering:rule:preview`, and `numbering:rule:publish`. The reusable module only
provides runtime guards; carrier data belongs to each host's governed migration.
Tiny Platform's embedded integration supplies permission, API endpoint, and
requirement carriers in changelog 217. It intentionally supplies no menu carrier
until a real rule-management page exists.

Implemented:

- tenant-scoped rules and unique constraints;
- immutable rule-version storage and current published-version lookup;
- tenant-scoped rule draft, controlled preview, and optimistic-lock immediate publication;
- day/month/year/never reset periods;
- controlled date, variable, and sequence tokens;
- MySQL `SELECT ... FOR UPDATE` allocation across nodes;
- request-id idempotency at sequence and document-number levels;
- final tenant-level document-number uniqueness;
- tenant-isolated external identifiers and PUSH/PULL/WRITE_BACK/SPLIT/MERGE/REVERSE/REPLACE relations;
- same-transaction Outbox writes and an opt-in `NumberingOutboxPublisher` clustered delivery worker with retry/dead-letter states;
- transactional allocation history and request-fingerprint idempotency for lifecycle operations;
- explicit-tenant, bounded-batch reservation expiry service;
- atomic replacement transaction with immutable old-number history and replacement lineage;
- Spring Boot 4.1 gRPC client/server adapters for all implemented lifecycle operations.
- structured rule policy/element API types and a controlled compiler for constant,
  date, attribute, numeric-sequence, and Excel-style character-sequence elements;
- publication-time guards that reject duplicate formal identifiers and unsafe
  numeric/character sequence truncation.
- manual-number registration, tenant-scoped allocation ledger/history queries,
  release/void/replacement intervention, and explicit high-risk authorities;
- invocation audit fields for entry point (`REST`, `GRPC`, or `EMBEDDED`), actor,
  correlation ID and execution node, plus bounded CSV log export;
- safe gap filling for never-bound `RELEASED`/`EXPIRED` numbers using
  `FOR UPDATE SKIP LOCKED`; `VOIDED` numbers are never reusable;
- draft deletion, immediate retirement, and database-leased scheduled publication.
- SaaS governance with `tenant_id IS NULL` published-rule templates, tenant
  template diff, missing-only transactional derivation, plan subscriptions,
  and rule/monthly-allocation quota snapshots.

Planned, not represented as completed:

- a visual element designer (structured create/read/update APIs already exist);
- platform tenant enumeration/scheduling for expiry;
- application-document type, transaction type, action, and business-flow model;
- platform template derivation and tenant diff;
- regulated continuous ledgers;
- application-document and platform-template slices described in the domain design.
