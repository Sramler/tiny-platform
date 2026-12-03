#!/usr/bin/env bash
# Emits an isolated MySQL regression fixture. All tables are TEMPORARY and
# disappear when the connection closes; no persistent data/schema is modified.
# Pipe to mysql -N -B <database>; every returned case must have failures=0.
set -euo pipefail
checks=$(bash "$(dirname "$0")/verify-chain-tenant-integrity.sh" --sql chain)
cat <<'SQL'
CREATE TEMPORARY TABLE tenant(id BIGINT);
CREATE TEMPORARY TABLE scheduling_chain(id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_chain_version(id BIGINT,chain_id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_task(id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_chain_node(id BIGINT,chain_version_id BIGINT,tenant_id BIGINT,task_id BIGINT,node_code VARCHAR(32),child_version_id BIGINT);
CREATE TEMPORARY TABLE scheduling_chain_edge(id BIGINT,chain_version_id BIGINT,tenant_id BIGINT,from_node_code VARCHAR(32),to_node_code VARCHAR(32));
CREATE TEMPORARY TABLE scheduling_chain_run(id BIGINT,chain_id BIGINT,chain_version_id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_chain_viewport(id BIGINT,chain_version_id BIGINT,tenant_id BIGINT);
CREATE TEMPORARY TABLE scheduling_task_instance(id BIGINT,tenant_id BIGINT,task_id BIGINT,chain_id BIGINT,chain_version_id BIGINT,chain_run_id BIGINT);
CREATE TEMPORARY TABLE scheduling_task_history(id BIGINT,tenant_id BIGINT,task_instance_id BIGINT,task_id BIGINT,chain_id BIGINT,chain_run_id BIGINT);
CREATE TEMPORARY TABLE scheduling_execution_log(id BIGINT,tenant_id BIGINT,instance_id BIGINT);
CREATE TEMPORARY TABLE scheduling_handler_execution(id BIGINT,tenant_id BIGINT,instance_id BIGINT);
INSERT INTO tenant VALUES(1),(2);
INSERT INTO scheduling_chain VALUES(1,1),(2,NULL);
INSERT INTO scheduling_chain_version VALUES(1,1,1),(2,2,NULL);
INSERT INTO scheduling_task VALUES(1,1),(2,NULL);
INSERT INTO scheduling_chain_node VALUES(1,1,1,1,'a',NULL),(2,2,NULL,2,'b',NULL);
INSERT INTO scheduling_chain_edge VALUES(1,1,1,'a','a');
INSERT INTO scheduling_chain_run VALUES(1,1,1,1);
INSERT INTO scheduling_chain_viewport VALUES(1,1,1);
INSERT INTO scheduling_task_instance VALUES(1,1,1,1,1,1),(2,NULL,2,NULL,NULL,NULL);
INSERT INTO scheduling_task_history VALUES(1,1,1,1,1,1),(2,NULL,2,2,NULL,NULL);
INSERT INTO scheduling_execution_log VALUES(1,1,1),(2,NULL,2);
INSERT INTO scheduling_handler_execution VALUES(1,1,1),(2,NULL,2);
SQL
# MySQL cannot reopen a TEMPORARY table twice in one query. Materialize each
# check separately; edge_endpoints uses two node aliases and is covered by the
# actual persistent-schema read-only gate, not this temporary fixture.
emit_checks() {
  printf '%s\n' "$checks" | awk '
    /^SELECT/ && !/SELECT '\''edge_endpoints'\''/ {sub(/;$/, ""); print "INSERT INTO fixture_result " $0 ";"}
  '
}
printf '%s\n' 'CREATE TEMPORARY TABLE fixture_result(check_name VARCHAR(100),violations BIGINT);'
emit_checks
printf '%s\n' "SELECT 'healthy_tenant_and_platform_null',COUNT(*) FROM fixture_result WHERE violations<>0;"
printf '%s\n' 'UPDATE scheduling_chain_version SET tenant_id=0 WHERE id=1; TRUNCATE TABLE fixture_result;'
emit_checks
printf '%s\n' "SELECT 'orphan_tenant_zero_detected',IF(EXISTS(SELECT 1 FROM fixture_result WHERE check_name='scheduling_chain_version.orphan_tenant' AND violations=1),0,1);"
printf '%s\n' "SELECT 'parent_mismatch_detected',IF(EXISTS(SELECT 1 FROM fixture_result WHERE check_name='version_owner' AND violations=1),0,1);"
printf '%s\n' 'UPDATE scheduling_chain_version SET tenant_id=1 WHERE id=1; UPDATE scheduling_task SET tenant_id=2 WHERE id=1; TRUNCATE TABLE fixture_result;'
emit_checks
printf '%s\n' "SELECT 'cross_tenant_task_detected',IF(EXISTS(SELECT 1 FROM fixture_result WHERE check_name='node_task' AND violations=1),0,1);"
printf '%s\n' 'UPDATE scheduling_task SET tenant_id=1 WHERE id=1; UPDATE scheduling_chain_node SET child_version_id=2 WHERE id=1; TRUNCATE TABLE fixture_result;'
emit_checks
printf '%s\n' "SELECT 'tenant_to_platform_child_rejected',IF(EXISTS(SELECT 1 FROM fixture_result WHERE check_name='child_version' AND violations=1),0,1);"
printf '%s\n' 'UPDATE scheduling_chain_node SET child_version_id=NULL; UPDATE scheduling_execution_log SET tenant_id=2 WHERE id=1; UPDATE scheduling_handler_execution SET tenant_id=2 WHERE id=1; UPDATE scheduling_task_history SET tenant_id=2 WHERE id=1; UPDATE scheduling_task_instance SET chain_run_id=999 WHERE id=1; TRUNCATE TABLE fixture_result;'
emit_checks
for check in instance_run history_instance scheduling_execution_log.instance scheduling_handler_execution.instance; do
  printf "SELECT '%s_detected',IF(EXISTS(SELECT 1 FROM fixture_result WHERE check_name='%s' AND violations=1),0,1);\n" "$check" "$check"
done
