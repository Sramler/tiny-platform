#!/usr/bin/env bash
# MySQL session-local legacy fixture; no persistent writes.
set -euo pipefail
checks=$(bash "$(dirname "$0")/verify-chain-tenant-integrity.sh" --sql dag)
cat <<'SQL'
CREATE TEMPORARY TABLE tenant(id BIGINT);
CREATE TEMPORARY TABLE scheduling_dag(id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_dag_version(id BIGINT,dag_id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_task(id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_dag_task(id BIGINT,dag_version_id BIGINT,tenant_id BIGINT,task_id BIGINT,node_code VARCHAR(32));
CREATE TEMPORARY TABLE scheduling_dag_edge(id BIGINT,dag_version_id BIGINT,tenant_id BIGINT,from_node_code VARCHAR(32),to_node_code VARCHAR(32));
CREATE TEMPORARY TABLE scheduling_dag_run(id BIGINT,dag_id BIGINT,dag_version_id BIGINT,tenant_id BIGINT);
INSERT INTO tenant VALUES(1);
INSERT INTO scheduling_dag VALUES(1,1),(2,NULL);
INSERT INTO scheduling_dag_version VALUES(1,1,1),(2,2,NULL);
INSERT INTO scheduling_task VALUES(1,1),(2,NULL);
INSERT INTO scheduling_dag_task VALUES(1,1,1,1,'a'),(2,2,NULL,2,'b');
INSERT INTO scheduling_dag_run VALUES(1,1,1,1);
CREATE TEMPORARY TABLE fixture_result(check_name VARCHAR(100),violations BIGINT);
SQL
emit_checks() {
  # The two node aliases cannot reopen a TEMPORARY table in MySQL.
  printf '%s\n' "$checks" | awk '/^SELECT/ && !/SELECT '\''edge_endpoints'\''/ {sub(/;$/, ""); print "INSERT INTO fixture_result " $0 ";"}'
}
emit_checks
printf '%s\n' "SELECT 'legacy_healthy',COUNT(*) FROM fixture_result WHERE violations<>0;"
printf '%s\n' 'UPDATE scheduling_dag_version SET tenant_id=0 WHERE id=1; TRUNCATE TABLE fixture_result;'
emit_checks
printf '%s\n' "SELECT 'legacy_orphan_detected',IF(EXISTS(SELECT 1 FROM fixture_result WHERE check_name='scheduling_dag_version.orphan_tenant' AND violations=1),0,1);"
printf '%s\n' "SELECT 'legacy_owner_mismatch_detected',IF(EXISTS(SELECT 1 FROM fixture_result WHERE check_name='version_owner' AND violations=1),0,1);"
