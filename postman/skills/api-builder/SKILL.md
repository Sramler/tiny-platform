---
name: api-builder
description: Guides Postman CLI work for tiny-platform APIs, including documentation, contract changes, API tests, and the live regression required for login, logout, or session registration changes.
---

# API Development Guide

## tiny-platform interface changes

Follow the [project API rules](../../../.agent/src/rules/80-api.rules.md#postman-同步必须) when implementing an HTTP or gRPC contract change. The agent owns Postman sync as part of the change. Run `scripts/postman/sync.sh preview` before handoff, review the generated assets, and use `scripts/postman/sync.sh apply` for authorized updates to the bound collections. Report local validation and cloud readback separately.

Use the same workflow for added variable references. Preview reports missing keys in the bound development environment. Apply adds them with empty values and verifies that existing entries are preserved. Keep credential values local.

## Five-round live session regression

When login, logout, or `user_session` registration logic changes, follow the [project authentication rules](../../../.agent/src/rules/91-tiny-platform-auth.rules.md), including for internal changes. Before handoff, confirm the local dev backend is running the changed code. Use the local credentials and database settings in the [run guide](../../README.md#并发用例五轮真实后端回归) and execute this from the repository root:

```sh
node postman/validation/verify-workbench-concurrency.mjs
```

The agent runs the existing Postman concurrency case against the real backend with `tiny-platform dev`. Each round starts with an empty Cookie jar, logs in once, and uses the same session for the three overlapping GET requests. Confirm all three return `200` and finish before logout, the next current-user request returns `401`, backend logs contain no `uk_user_session_session_id` conflict, and read-only MySQL verification finds one `LOGGED_OUT` row per session. Keep the original single-round case and reuse its collection.

Report the actual rounds and assertions passed, the overlap in each round, the HTTP and database results, and the exit code. If the run is blocked or fails, report the specific blocker or the failed round and check. Keep passwords, tokens, and session cookies out of the report.

## Overview

spec         (none yet - author one before writing code)
collections  postman/collections/
cli          postman 1.73.0

---

# Process

## 🚀 High-Level Workflow

Working on an API always involves a three phase process, in order. Idea is code never moves ahead of the contract.

1. **Design the api contract.** Write or update the OpenAPI spec, then lint it. Generate the postman collection for the spec. Write appropriate api tests scripts.
2. **Make code satisfy the contract.** Implement the contract and ensure all api tests are passing by running the collection.
3. **Publish.** Carry out authorized updates to the bound workspace and verify the result.

Before you begin, ensure postman skills are up to date: run `postman skills status`. If it reports the skills are behind, run `postman skills update` and re-read this file.

---

### Phase 1: Design the Contract

#### 1.1 Research good API design (new endpoints)

When the work is a new feature, decide the design before writing the spec. Resource naming, the HTTP method, the status codes the operation returns, idempotency, pagination, and the error shape. These decisions are the contract, so they come first. Skip this when you are documenting code that already exists.

#### 1.2 Write or update the spec

Write OpenAPI 3 to the spec path the repo declares. Specs are written in postman/specs

Do not guess. If a method, status code, parameter, or auth scheme is not determinable from the code, record it as a gap and leave the field out. A spec that looks complete but is not poisons every assertion built on it.

#### 1.3 Lint the spec

Lint before anything derives from it. A change to the API is not done until the spec changes and the lint passes.

#### 1.4 Generate the collection and environment

Build the collection from the spec. Add appropriate test scripts for the requests.

The collection is a directory of YAML in the Postman Collection v3 format. Read the schema reference before writing any collection file.


---

### Phase 2: Make Code Satisfy the Contract

#### 2.1 Implement

Write or change the implementation so the running service matches the spec. The spec leads; the code follows it.

#### 2.2 Run the collection and surface the result

Prove the endpoint by running the collection. Surface the collection run result to user exactly as it printed, including failures.


---

### Phase 3: Publish

Publishing changes cloud resources. Use existing authorization for updates within its scope. If cloud publishing is outside that scope, complete and validate the local assets first.

Precondition: the repo must record a workspace id, which `init` command writes. If it is missing, say so and stop. Do not invent one. Use the default push strategy, which only creates and updates.

---

# Reference Files

## 📚 Documentation Library

Load these as needed during the work.

### Load during Phase 1

- [Collection Schema v3](reference/collection_schema_v3.md) - The Postman Collection v3 directory and YAML format. Read before writing or editing any collection/environment file so you match the schema instead of inventing structure.
