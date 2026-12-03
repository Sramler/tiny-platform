#!/usr/bin/env bash
# Read-only verification after SpringLiquibase 268. Credentials must be supplied by caller.
set -euo pipefail
bash "$(dirname "$0")/verify-chain-tenant-integrity.sh"
mysql_bin="${MYSQL_BIN:-mysql}"
export MYSQL_PWD="${DB_PASSWORD:-${E2E_DB_PASSWORD:?DB_PASSWORD or E2E_DB_PASSWORD required}}"
db_name="${DB_NAME:-${E2E_DB_NAME:-tiny_web}}"
query() {
  "$mysql_bin" -h "${DB_HOST:-127.0.0.1}" -P "${DB_PORT:-3306}" \
    -u "${DB_USER:-${E2E_DB_USER:-root}}" -N -B "$db_name" -e "$1"
}
for suffix in '' _version _node _edge _run; do
  actual="scheduling_chain${suffix}"
  legacy="scheduling_dag${suffix}"
  [[ "$suffix" != _node ]] || legacy=scheduling_dag_task
  [[ "$(query "SELECT TABLE_TYPE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='$actual'")" == 'BASE TABLE' ]]
  [[ "$(query "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='$legacy'")" == 0 ]]
  echo "$actual: physical table only, no legacy alias"
done
[[ "$(query "SELECT COUNT(*) FROM scheduling_chain_version v LEFT JOIN scheduling_chain c ON c.id=v.chain_id WHERE c.id IS NULL OR NOT(c.tenant_id <=> v.tenant_id)")" == 0 ]]
[[ "$(query "SELECT COUNT(*) FROM scheduling_chain_node n LEFT JOIN scheduling_chain_version v ON v.id=n.chain_version_id WHERE v.id IS NULL OR NOT(n.tenant_id <=> v.tenant_id)")" == 0 ]]
[[ "$(query "SELECT COUNT(*) FROM scheduling_chain_edge e LEFT JOIN scheduling_chain_version v ON v.id=e.chain_version_id WHERE v.id IS NULL OR NOT(e.tenant_id <=> v.tenant_id)")" == 0 ]]
[[ "$(query "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID='267-scheduling-chain-tables' AND EXECTYPE='EXECUTED'")" == 1 ]]
echo 'Chain table cutover: OK'
[[ "$(query "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID='268-remove-dag-table-views' AND EXECTYPE='EXECUTED'")" == 1 ]]
echo 'Legacy table aliases removed: OK'
[[ "$(query "SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID='269-chain-storage-model' AND EXECTYPE='EXECUTED'")" == 1 ]]
[[ "$(query "SELECT COUNT(*) FROM scheduling_chain_version WHERE JSON_CONTAINS_PATH(definition,'one','$.controlFlow','$.viewport')")" == 0 ]]
[[ "$(query "SELECT COUNT(*) FROM scheduling_chain_edge e LEFT JOIN scheduling_chain_node s ON s.chain_version_id=e.chain_version_id AND s.node_code=e.from_node_code LEFT JOIN scheduling_chain_node t ON t.chain_version_id=e.chain_version_id AND t.node_code=e.to_node_code WHERE s.id IS NULL OR t.id IS NULL")" == 0 ]]
[[ "$(query "SELECT COUNT(*) FROM scheduling_chain_viewport p LEFT JOIN scheduling_chain_version v ON v.id=p.chain_version_id WHERE v.id IS NULL OR NOT(p.tenant_id <=> v.tenant_id)")" == 0 ]]
echo 'Unified control graph and separate viewport storage: OK'
