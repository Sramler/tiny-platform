#!/usr/bin/env python3
"""Read-only verification of the reviewed migration and retained scheduling history."""
import datetime
import json
import os
from pathlib import Path
import subprocess
import sys

env = os.environ.copy()
env['MYSQL_PWD'] = env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD', '')

def read(sql):
    command = ['mysql', '-h127.0.0.1', '-u', env.get('DB_USER', 'root'),
               '-N', '-B', '--raw', 'tiny_web', '-e', sql]
    result = subprocess.run(command, env=env, text=True, capture_output=True, check=True)
    return [json.loads(line) for line in result.stdout.splitlines()]

deployment = read("SELECT JSON_OBJECT('database',DATABASE(),'serverUuid',@@server_uuid)")
assert deployment == [{'database': 'tiny_web', 'serverUuid': 'dc67ad14-9914-11f0-8286-9863279b9310'}]
queries = {
    'head': "SELECT JSON_OBJECT('policyEpoch',p.epoch,'configurationRevision',c.revision,'configurationDigest',c.digest) FROM pbac_policy_head p CROSS JOIN operation_configuration_head c WHERE p.id=1 AND c.id=1",
    'endpoint': "SELECT JSON_OBJECT('id',id,'name',name,'uri',uri,'method',method,'enabled',enabled,'requiredPermissionId',required_permission_id,'requirementsRevision',requirements_revision) FROM api_endpoint WHERE id=22004",
    'requirements': "SELECT JSON_OBJECT('id',r.id,'permissionId',r.permission_id,'permission',p.permission_code,'group',r.requirement_group,'negated',r.negated) FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id=22004 ORDER BY r.id",
    'receipt': "SELECT JSON_OBJECT('migration',migration_id,'sha256',document_sha256,'digestValid',document_sha256=SHA2(document,256)) FROM operation_configuration_migration_receipt WHERE migration_id='509-api-reset-execution-requirements'",
    'liquibase': "SELECT JSON_OBJECT('id',id,'executedAt',DATEEXECUTED,'type',EXECTYPE) FROM databasechangelog WHERE id LIKE '509%' OR id LIKE '510%'",
    'instances': "SELECT JSON_OBJECT('id',id,'taskId',task_id,'status',status,'attempt',attempt_no,'executionActive',execution_active,'error',error_message) FROM scheduling_task_instance WHERE id IN (916,920,924) ORDER BY id",
    'handlers': "SELECT JSON_OBJECT('instanceId',instance_id,'attempt',attempt_no,'phase',phase,'localExited',local_exited,'consumed',consumed,'reconcileState',reconcile_state,'reconcileReason',reconcile_reason) FROM scheduling_handler_execution WHERE instance_id IN (916,920) ORDER BY instance_id",
    'retainedTasks': "SELECT JSON_OBJECT('id',id,'enabled',enabled,'autoScheduleEnabled',auto_schedule_enabled) FROM scheduling_task WHERE id BETWEEN 858 AND 873 ORDER BY id",
}
data = {'capturedAt': datetime.datetime.now().astimezone().isoformat(), 'mode': 'read-only', 'deployment': deployment}
data.update({key: read(sql) for key, sql in queries.items()})
checks = {
    'policyUnchanged': data['head'][0]['policyEpoch'] == 17,
    'configurationUnchanged': data['head'][0]['configurationRevision'] == 5 and data['head'][0]['configurationDigest'] == '81bbf7a09ff32aa6b199ff865fdc6a978f952b4d0f372d7549098bc57996a886',
    'requirementsUnchangedAfterRejectedWrite': data['endpoint'][0]['requirementsRevision'] == 1 and {(r['permissionId'], r['group'], r['negated']) for r in data['requirements']} == {(21927, 0, 0), (21928, 0, 0)} and len(data['requirements']) == 2,
    'receiptValid': len(data['receipt']) == 1 and bool(data['receipt'][0]['digestValid']) and data['receipt'][0]['sha256'] == '6ff149a0c2ae4776f06176bc70bc791e15ffa6a023f08c69691dbd135b60005a',
    'only509Executed': len(data['liquibase']) == 1 and data['liquibase'][0]['id'] == '509-api-reset-execution-requirements',
    'oldResultsNotConsumed': len(data['handlers']) == 2 and all(row['phase'] == 'SUCCESS' and not row['consumed'] for row in data['handlers']),
    'pendingInstancesNotReleased': len(data['instances']) == 3 and all(row['status'] == 'RUNNING' and row['executionActive'] for row in data['instances'] if row['id'] in (916, 920)),
    'cancelledInstanceRemainsClosed': any(row['id'] == 924 and row['status'] == 'CANCELLED' and not row['executionActive'] for row in data['instances']),
    'dedicatedTasksRemainDisabled': len(data['retainedTasks']) == 16 and all(not row['enabled'] and not row['autoScheduleEnabled'] for row in data['retainedTasks']),
}
data['checks'] = checks
Path(sys.argv[1]).write_text(json.dumps(data, ensure_ascii=False, indent=2) + '\n')
print(json.dumps(checks))
raise SystemExit(0 if all(checks.values()) else 1)
