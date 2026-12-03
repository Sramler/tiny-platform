#!/usr/bin/env bash
set -euo pipefail

required=(
  NUMBERING_E2E_GRPC_TARGET_A
  NUMBERING_E2E_GRPC_TARGET_B
  NUMBERING_E2E_TOKEN_A
  NUMBERING_E2E_TOKEN_B
  NUMBERING_E2E_RULE_CODE
)

for name in "${required[@]}"; do
  if [[ -z "${!name:-}" ]]; then
    echo "[numbering-e2e] missing required environment variable: ${name}" >&2
    exit 2
  fi
done

if [[ "${NUMBERING_E2E_GRPC_TARGET_A}" == "${NUMBERING_E2E_GRPC_TARGET_B}" ]]; then
  echo "[numbering-e2e] node A and node B must use different gRPC targets" >&2
  exit 2
fi

export NUMBERING_E2E_ENABLED=true
mvn -pl tiny-numbering/tiny-numbering-client -am \
  -Dtest=GrpcMySqlDualNodeE2ETest -Dsurefire.failIfNoSpecifiedTests=false test
