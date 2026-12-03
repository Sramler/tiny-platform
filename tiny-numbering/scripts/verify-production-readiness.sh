#!/usr/bin/env bash
set -euo pipefail

mode="${1:-preprod}"
if [[ "$mode" != "preprod" && "$mode" != "production-evidence" ]]; then
  echo "usage: $0 preprod|production-evidence" >&2; exit 2
fi

for name in NUMBERING_E2E_GRPC_TARGET_A NUMBERING_E2E_GRPC_TARGET_B NUMBERING_E2E_TOKEN_A \
  NUMBERING_E2E_TOKEN_B NUMBERING_E2E_RULE_CODE NUMBERING_E2E_METRICS_URL_A NUMBERING_E2E_METRICS_URL_B; do
  [[ -n "${!name:-}" ]] || { echo "[numbering-production] missing $name" >&2; exit 2; }
done
if [[ "${NUMBERING_E2E_PLAINTEXT:-false}" == "true" && "$mode" == "production-evidence" ]]; then
  echo "[numbering-production] plaintext is forbidden for production evidence" >&2; exit 1
fi

export NUMBERING_E2E_OPERATIONS="${NUMBERING_E2E_OPERATIONS:-1000}"
export NUMBERING_E2E_MAX_P95_MS="${NUMBERING_E2E_MAX_P95_MS:-500}"
export NUMBERING_E2E_MIN_OPS_PER_SECOND="${NUMBERING_E2E_MIN_OPS_PER_SECOND:-20}"
bash "$(dirname "$0")/verify-grpc-mysql-dual-node.sh"

for url in "$NUMBERING_E2E_METRICS_URL_A" "$NUMBERING_E2E_METRICS_URL_B"; do
  body="$(curl --fail --silent --show-error --max-time 10 "$url")"
  grep -q 'tiny_numbering_operational_items' <<<"$body" || {
    echo "[numbering-production] numbering metrics missing at $url" >&2; exit 1; }
done

if [[ "$mode" == "production-evidence" ]]; then
  for name in NUMBERING_DR_RESTORE_EVIDENCE NUMBERING_NODE_FAILOVER_EVIDENCE \
    NUMBERING_ALERT_ROUTING_EVIDENCE NUMBERING_MTLS_EVIDENCE; do
    [[ -r "${!name:-}" ]] || { echo "[numbering-production] unreadable evidence file: $name" >&2; exit 2; }
  done
fi
echo "[numbering-production] $mode gate: OK"
