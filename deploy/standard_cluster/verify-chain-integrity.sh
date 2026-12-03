#!/usr/bin/env bash
# Read-only release preflight for the existing tiny_web cluster database.
# Unknown/transitional schemas fail closed; this never repairs ownership.
set -euo pipefail
base=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
gate="$base/../../scripts/platform/verify-chain-tenant-integrity.sh"
query() {
  kubectl --kubeconfig "$base/../standard/.local/kubeconfig" -n tiny-platform exec -i mysql-0 -- sh -ec \
    'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysql -uroot -N -B tiny_web'
}
layout=$(printf '%s\n' "SELECT CASE WHEN EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='scheduling_chain_version' AND column_name='chain_id') THEN 'chain' WHEN EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='scheduling_dag' AND table_type='BASE TABLE') THEN 'dag' ELSE 'unsupported' END;" | query)
case "$layout" in chain|dag) ;; *) echo 'Unsupported scheduling schema; release blocked' >&2; exit 1;; esac
sql=$(bash "$gate" --sql "$layout")
expected=$(printf '%s\n' "$sql" | grep -c '^SELECT ')
result=$(printf '%s\n' "$sql" | query)
printf '%s\n' "$result"
printf '%s\n' "$result" | awk -F '\t' -v expected="$expected" '
  NF!=2 || $2 !~ /^[0-9]+$/ || $2!=0 {bad=1}
  END {exit (bad || NR!=expected)}'
echo "Cluster chain integrity: OK ($layout; $expected checks)"
