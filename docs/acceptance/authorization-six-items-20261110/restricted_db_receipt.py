#!/usr/bin/env python3
"""Read-only database evidence for this approved, journal-bound acceptance run."""
import datetime as dt
import json
import os
from pathlib import Path
import re
import subprocess
import sys

HERE = Path(__file__).resolve().parent
EXPECTED_UUID = 'dc67ad14-9914-11f0-8286-9863279b9310'


def number(value):
    value = str(value)
    if not re.fullmatch(r'[1-9][0-9]{0,18}', value):
        raise ValueError('Only positive journal-bound IDs')
    return value


def main():
    phase = sys.argv[1]
    if not re.fullmatch(r'[a-z][a-z0-9-]{0,50}', phase):
        raise ValueError('Invalid receipt phase')
    journal = json.loads((HERE / 'restricted-lifecycle-journal.json').read_text())
    if journal['approval'] != 'call_d0332b909762433797271985e1ba38cd' or not journal['started']:
        raise ValueError('Approved fixed run required')
    user = number(journal['userId'])
    roles = [number(v) for v in journal['roles'].values()]
    if len(roles) > 2 or len(set(roles)) != len(roles):
        raise ValueError('At most the two exact new roles')
    role_list = ','.join(roles) or '0'
    observed_path = HERE / 'restricted-db-observed-ids.json'
    observed = json.loads(observed_path.read_text()) if observed_path.exists() else {
        'run': journal['run'], 'userId': user, 'roleIds': sorted(roles), 'bindingIds': []}
    if (observed['run'], observed['userId'], observed['roleIds']) != (journal['run'], user, sorted(roles)):
        raise ValueError('Database evidence belongs to a different run')
    env = os.environ.copy()
    env['MYSQL_PWD'] = env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD', '')
    query = f"""
START TRANSACTION READ ONLY;
SELECT JSON_OBJECT('kind','target','database',DATABASE(),'uuid',@@server_uuid,'at',UTC_TIMESTAMP(6));
SELECT JSON_OBJECT('kind','user','id',CAST(id AS CHAR),'enabled',enabled,'builtin',builtin,'deleted',deleted_at IS NOT NULL,'revision',CAST(identity_revision AS CHAR)) FROM `user` WHERE id={user};
SELECT JSON_OBJECT('kind','role','id',CAST(id AS CHAR),'code',code,'enabled',enabled,'builtin',builtin) FROM role WHERE id IN ({role_list}) ORDER BY id;
SELECT JSON_OBJECT('kind','binding','id',CAST(id AS CHAR),'roleId',CAST(role_id AS CHAR),'permissionId',CAST(permission_id AS CHAR)) FROM role_permission WHERE role_id IN ({role_list}) ORDER BY id;
SELECT JSON_OBJECT('kind','navigation','count',COUNT(*)) FROM role_navigation_grant WHERE role_id IN ({role_list});
SELECT JSON_OBJECT('kind','assignment','id',CAST(a.id AS CHAR),'roleId',CAST(a.role_id AS CHAR),'status',a.status,'start',a.start_time,'end',a.end_time,'generation',CAST(r.generation AS CHAR)) FROM role_assignment a LEFT JOIN pbac_authorization_source_revision r ON r.source_kind='ASSIGNMENT' AND r.source_id=a.id WHERE a.principal_type='USER' AND a.principal_id={user} ORDER BY a.id;
SELECT JSON_OBJECT('kind','request','id',CAST(id AS CHAR),'roleId',CAST(role_id AS CHAR),'action',action_type,'status',status,'requestedBy',CAST(requested_by AS CHAR),'reviewedBy',CAST(reviewed_by AS CHAR),'targetAssignmentId',CAST(target_assignment_id AS CHAR),'targetAssignmentRevision',CAST(target_assignment_revision AS CHAR),'end',requested_end_time) FROM platform_role_assignment_request WHERE target_user_id={user} ORDER BY id;
SELECT JSON_OBJECT('kind','codeRows','count',COUNT(*)) FROM demo_export_usage WHERE product_code='RV20261031DEMOAUTH';
COMMIT;
"""
    def read(sql):
        result = subprocess.run(['/Users/bliu/software/mysql/3306/bin/mysql', '-h127.0.0.1', '-u',
                                 env.get('DB_USER') or env.get('E2E_DB_USER') or 'root', '-N', '-B', '--raw',
                                 'tiny_web', '-e', sql], env=env, text=True, capture_output=True)
        if result.returncode:
            raise RuntimeError('Read-only receipt query failed; inspect schema without writing: ' + result.stderr[:500])
        return [json.loads(line) for line in result.stdout.splitlines() if line.strip()]
    rows = read(query)
    target = rows[0]
    if target['database'] != 'tiny_web' or target['uuid'] != EXPECTED_UUID:
        raise ValueError('Unexpected database identity')
    observed['bindingIds'] = sorted(set(observed['bindingIds']) | {r['id'] for r in rows if r['kind'] == 'binding'}, key=int)
    ids = ','.join(number(v) for v in observed['bindingIds']) or '0'
    rows += read(f"""START TRANSACTION READ ONLY;
SELECT JSON_OBJECT('kind','conditions','count',COUNT(*)) FROM pbac_grant_condition WHERE role_permission_id IN ({ids});
SELECT JSON_OBJECT('kind','activeSources','count',COUNT(*)) FROM pbac_source_authorization WHERE role_permission_id IN ({ids});
COMMIT;""")
    observed_path.write_text(json.dumps(observed, indent=2) + '\n')
    result = {'run': journal['run'], 'phase': phase, 'capturedAt': dt.datetime.now(dt.timezone.utc).isoformat(),
              'mode': 'READ_ONLY', 'rows': rows}
    if phase == 'final':
        result['clean'] = (len([r for r in rows if r['kind'] == 'user' and r['deleted'] and not r['enabled']]) == 1
                           and len([r for r in rows if r['kind'] == 'role' and not r['enabled'] and not r['builtin']]) == len(roles)
                           and not any(r['kind'] in ('assignment', 'binding') for r in rows)
                           and not any(r['kind'] == 'request' and r['status'] == 'PENDING' for r in rows)
                           and all(r['count'] == 0 for r in rows if r['kind'] in ('conditions','activeSources','navigation','codeRows')))
    path = HERE / ('restricted-db-' + phase + '.json')
    if path.exists():
        raise ValueError('Do not overwrite a prior receipt')
    path.write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps(result, ensure_ascii=False))
    return int(phase == 'final' and not result['clean'])


if __name__ == '__main__':
    raise SystemExit(main())
