#!/usr/bin/env bash
# Read-only maintenance gate. --sql dag emits pre-cutover SQL; --sql chain emits
# post-278 SQL for a DBA/cluster MySQL connection. Never infers or repairs ownership.
set -euo pipefail
layout=chain
emit_only=0
if [[ "${1:-}" == --sql ]]; then
  emit_only=1
  layout="${2:-chain}"
elif [[ $# != 0 ]]; then
  echo 'Usage: verify-chain-tenant-integrity.sh [--sql dag|chain]' >&2; exit 2
fi
case "$layout" in
  dag) base=scheduling_dag; node=scheduling_dag_task; owner=dag_id; version=dag_version_id ;;
  chain) base=scheduling_chain; node=scheduling_chain_node; owner=chain_id; version=chain_version_id ;;
  *) echo 'Unsupported schema layout' >&2; exit 2 ;;
esac
sql=""
add_check() {
  [[ -z "$sql" ]] || sql+=$'\nUNION ALL\n'
  sql+="SELECT '$1' AS check_name, COUNT(*) AS violations FROM $2"
}
# NULL is the platform scope; 0 is not a substitute for NULL.
for table in "$base" "${base}_version" "$node" "${base}_edge" "${base}_run" scheduling_task; do
  add_check "$table.orphan_tenant" "\`$table\` a LEFT JOIN \`tenant\` t ON t.id=a.tenant_id WHERE a.tenant_id IS NOT NULL AND t.id IS NULL"
done
add_check version_owner "\`${base}_version\` v LEFT JOIN \`$base\` c ON c.id=v.\`$owner\` WHERE c.id IS NULL OR NOT(v.tenant_id <=> c.tenant_id)"
add_check node_version "\`$node\` n LEFT JOIN \`${base}_version\` v ON v.id=n.\`$version\` WHERE v.id IS NULL OR NOT(n.tenant_id <=> v.tenant_id)"
add_check node_task "\`$node\` n LEFT JOIN \`scheduling_task\` t ON t.id=n.task_id WHERE n.task_id IS NOT NULL AND (t.id IS NULL OR NOT(n.tenant_id <=> t.tenant_id))"
add_check edge_version "\`${base}_edge\` e LEFT JOIN \`${base}_version\` v ON v.id=e.\`$version\` WHERE v.id IS NULL OR NOT(e.tenant_id <=> v.tenant_id)"
add_check edge_endpoints "\`${base}_edge\` e LEFT JOIN \`$node\` s ON s.\`$version\`=e.\`$version\` AND s.node_code=e.from_node_code LEFT JOIN \`$node\` t ON t.\`$version\`=e.\`$version\` AND t.node_code=e.to_node_code WHERE s.id IS NULL OR t.id IS NULL"
add_check run_chain "\`${base}_run\` r LEFT JOIN \`$base\` c ON c.id=r.\`$owner\` WHERE c.id IS NULL OR NOT(r.tenant_id <=> c.tenant_id)"
add_check run_version "\`${base}_run\` r LEFT JOIN \`${base}_version\` v ON v.id=r.\`$version\` WHERE v.id IS NULL OR NOT(r.tenant_id <=> v.tenant_id) OR NOT(r.\`$owner\` <=> v.\`$owner\`)"
if [[ "$layout" == chain ]]; then
  add_check child_version "\`$node\` n LEFT JOIN \`${base}_version\` v ON v.id=n.child_version_id WHERE n.child_version_id IS NOT NULL AND (v.id IS NULL OR NOT(n.tenant_id <=> v.tenant_id))"
  add_check viewport_version "\`scheduling_chain_viewport\` p LEFT JOIN \`${base}_version\` v ON v.id=p.chain_version_id WHERE v.id IS NULL OR NOT(p.tenant_id <=> v.tenant_id)"
  for table in scheduling_task_instance scheduling_task_history scheduling_execution_log scheduling_handler_execution; do
    add_check "$table.orphan_tenant" "\`$table\` a LEFT JOIN \`tenant\` t ON t.id=a.tenant_id WHERE a.tenant_id IS NOT NULL AND t.id IS NULL"
  done
  add_check instance_run "scheduling_task_instance i LEFT JOIN scheduling_chain_run r ON r.id=i.chain_run_id WHERE i.chain_run_id IS NOT NULL AND (r.id IS NULL OR NOT(i.tenant_id <=> r.tenant_id) OR NOT(i.chain_id <=> r.chain_id) OR NOT(i.chain_version_id <=> r.chain_version_id))"
  add_check instance_task "scheduling_task_instance i LEFT JOIN scheduling_task t ON t.id=i.task_id WHERE i.task_id IS NOT NULL AND (t.id IS NULL OR NOT(i.tenant_id <=> t.tenant_id))"
  add_check history_instance "scheduling_task_history h LEFT JOIN scheduling_task_instance i ON i.id=h.task_instance_id WHERE i.id IS NULL OR NOT(h.tenant_id <=> i.tenant_id) OR NOT(h.chain_id <=> i.chain_id) OR NOT(h.chain_run_id <=> i.chain_run_id) OR NOT(h.task_id <=> i.task_id)"
  for table in scheduling_execution_log scheduling_handler_execution; do
    add_check "$table.instance" "\`$table\` e LEFT JOIN scheduling_task_instance i ON i.id=e.instance_id WHERE i.id IS NULL OR NOT(e.tenant_id <=> i.tenant_id)"
  done
fi
sql+=';'
if [[ "$emit_only" == 1 ]]; then printf '%s\n' "$sql"; exit 0; fi
mysql_bin="${MYSQL_BIN:-mysql}"
command -v "$mysql_bin" >/dev/null || { echo 'MySQL client unavailable' >&2; exit 2; }
export MYSQL_PWD="${DB_PASSWORD:-${E2E_DB_PASSWORD:-${MYSQL_PWD:-}}}"
[[ -n "$MYSQL_PWD" ]] || { echo 'Database credentials unavailable' >&2; exit 2; }
result=$("$mysql_bin" -h "${DB_HOST:-127.0.0.1}" -P "${DB_PORT:-3306}" \
  -u "${DB_USER:-${E2E_DB_USER:-root}}" -N -B "${DB_NAME:-${E2E_DB_NAME:-tiny_web}}" -e "$sql")
printf '%s\n' "$result"
printf '%s\n' "$result" | awk -F '\t' 'NF!=2 || $2 !~ /^[0-9]+$/ || $2!=0 {bad=1} END {exit bad}'
echo 'Chain tenant integrity: OK'
