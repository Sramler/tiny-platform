#!/usr/bin/env python3
"""Read-only final verification; never grants authority or submits a disposition."""
import datetime as dt
import importlib.util
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('finite_readback', HERE / 'execute-finite-disposition.py')
helper = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helper)


def main():
    helper.db_target()
    original = json.loads((HERE / 'finite-disposition-20261110004937_A6F6CB58.json').read_text())
    completed = json.loads((HERE / 'finite-disposition-20261110010459_7A8ABAB7.json').read_text())
    before = next(e['rows'] for e in original['events'] if e['kind'] == 'execution-baseline')
    accepted = next(e['rows'] for e in completed['events'] if e['kind'] == 'execution-after')
    current = helper.execution_snapshot()
    data = {'capturedAt': dt.datetime.now().astimezone().isoformat(), 'mode': 'read-only',
            'database': 'tiny_web', 'serverUuid': helper.SERVER_UUID, 'executions': current}
    queries = {
        'heads': "SELECT JSON_OBJECT('policyEpoch',p.epoch,'configurationRevision',c.revision,'configurationDigest',c.digest) FROM pbac_policy_head p CROSS JOIN operation_configuration_head c WHERE p.id=1 AND c.id=1",
        'roles': "SELECT JSON_OBJECT('id',r.id,'enabled',r.enabled,'assignments',(SELECT COUNT(*) FROM role_assignment a WHERE a.role_id=r.id),'bindings',(SELECT COUNT(*) FROM role_permission p WHERE p.role_id=r.id),'sources',(SELECT COUNT(*) FROM pbac_source_authorization s JOIN role_permission p ON p.id=s.role_permission_id WHERE p.role_id=r.id),'navigation',(SELECT COUNT(*) FROM role_navigation_grant n WHERE n.role_id=r.id),'pending',(SELECT COUNT(*) FROM platform_role_assignment_request q WHERE q.role_id=r.id AND q.status='PENDING')) FROM role r WHERE r.id IN (4201,4202) ORDER BY r.id",
        'approvals': "SELECT JSON_OBJECT('id',id,'role',role_id,'target',target_user_id,'action',action_type,'status',status,'requester',requested_by,'reviewer',reviewed_by,'deadline',requested_end_time) FROM platform_role_assignment_request WHERE id IN (31,32,33,34) ORDER BY id",
        'receipts': "SELECT JSON_OBJECT('control',control_id,'instance',instance_id,'attempt',attempt_no,'epoch',execution_epoch,'sha256',receipt_sha256,'digestValid',receipt_sha256=SHA2(receipt_document,256)) FROM scheduling_handler_result_disposition WHERE instance_id IN (916,920) ORDER BY instance_id",
        'retainedTasks': "SELECT JSON_OBJECT('id',id,'enabled',enabled,'autoScheduleEnabled',auto_schedule_enabled) FROM scheduling_task WHERE id BETWEEN 858 AND 873 ORDER BY id",
        'cancelledInstance': "SELECT JSON_OBJECT('id',id,'status',status,'active',execution_active) FROM scheduling_task_instance WHERE id=924",
    }
    data.update({name: helper.db(query) for name, query in queries.items()})
    checks = {
        'originalExecutionAndOccupancyPreserved': len(current) == 2 and all(
            all(a[k] == b[k] for k in helper.STABLE_EXECUTION) for a, b in zip(before, current)),
        'reconciliationRemainsBlockedWithoutRetry': current == accepted,
        'uniqueValidReceipts': len(data['receipts']) == 2 and
            [(r['control'], r['instance'], r['attempt'], r['epoch']) for r in data['receipts']] == [(3,916,1,1),(4,920,1,1)] and
            all(r['digestValid'] for r in data['receipts']),
        'bothFiniteSourcesFullyRemoved': len(data['roles']) == 2 and all(
            not any(r[k] for k in ('enabled','assignments','bindings','sources','navigation','pending')) for r in data['roles']),
        'independentFormalGrantAndRevoke': len(data['approvals']) == 4 and all(
            r['target'] == r['requester'] == 1481 and r['reviewer'] == 3289 and r['status'] == 'APPLIED' for r in data['approvals']),
        'fixedOriginalDeadlineNotRenewed': all(
            r['deadline'] == '2026-11-10 01:19:39.000000' if r['action'] == 'GRANT' else r['deadline'] is None for r in data['approvals']),
        'policyAndConfigurationUnchanged': data['heads'] == [{'policyEpoch':17,'configurationRevision':6,'configurationDigest':'72165a302e917ec45bc0ca1d8ccde681835f45e3adb8cdf130f266e84da38181'}],
        'dedicatedTasksRemainDisabled': len(data['retainedTasks']) == 16 and all(not r['enabled'] and not r['autoScheduleEnabled'] for r in data['retainedTasks']),
        'cancelledInstanceUnchanged': data['cancelledInstance'] == [{'id':924,'status':'CANCELLED','active':0}],
    }
    data['checks'] = checks
    (HERE / 'finite-disposition-final-readback.json').write_text(json.dumps(data, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps(checks))
    return int(not all(checks.values()))


if __name__ == '__main__':
    raise SystemExit(main())
