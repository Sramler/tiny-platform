#!/usr/bin/env bash
# Actual full-master verification, only a random owned MySQL schema; always cleaned by finally.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${DB_PASSWORD:?Owned MySQL verification needs DB_PASSWORD}"
: "${BOOTSTRAP_VERIFICATION_CLASSPATH_FILE:?Provide the resolved platform runtime classpath file (Liquibase/JDBC/native IAM adapters)}"
[[ -f "$BOOTSTRAP_VERIFICATION_CLASSPATH_FILE" ]] || exit 2
OUTPUT="$(mktemp -d "${TMPDIR:-/tmp}/tp-pbac-bootstrap-classes.XXXXXX")"
trap 'rm -rf "$OUTPUT"' EXIT
CLASSPATH="$(cat "$BOOTSTRAP_VERIFICATION_CLASSPATH_FILE")"
cd "$ROOT"
javac -cp "$CLASSPATH" -d "$OUTPUT" scripts/platform/bootstrap/NativeAuthenticationBootstrapOwnedMySql.java
java -cp "$OUTPUT:$CLASSPATH" NativeAuthenticationBootstrapOwnedMySql
