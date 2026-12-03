#!/usr/bin/env python3
"""Read-only before/after comparison of existing protected rows; never emit row data."""
import collections
import gzip
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys

TABLES = ('role', 'role_permission', 'role_navigation_grant', 'pbac_grant_condition',
          'pbac_source_authorization', 'pbac_source_authorization_receipt', 'permission', 'role_assignment', 'user')


def snapshot():
    env = os.environ.copy()
    env['MYSQL_PWD'] = env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD', '')
    result = {}
    for table in TABLES:
        columns = '*' if table != 'user' else ('id,username,enabled,builtin,account_non_expired,account_non_locked,'
                    'credentials_non_expired,deleted_at,identity_revision,user_code,nickname,email,phone')
        query = f'SELECT {columns} FROM `{table}`'
        command = ['mysql', '-h127.0.0.1', '-u', env.get('DB_USER', 'root'), '-N', '-B', '--raw', 'tiny_web', '-e', query]
        process = subprocess.run(command, env=env, text=True, capture_output=True)
        if process.returncode:
            raise RuntimeError('Protected-row read failed: ' + table)
        result[table] = dict(collections.Counter(hashlib.sha256(row.encode()).hexdigest()
                            for row in process.stdout.splitlines()))
    return result


def main():
    mode, baseline = sys.argv[1:3]
    current = snapshot()
    if mode == 'before':
        if Path(baseline).exists():
            raise RuntimeError('Refusing to overwrite the original baseline')
        with gzip.open(baseline, 'wt') as stream:
            json.dump(current, stream, sort_keys=True)
        print(json.dumps({'mode': mode, 'rows': {t: sum(v.values()) for t, v in current.items()}}))
    elif mode == 'after':
        with gzip.open(baseline, 'rt') as stream:
            before = json.load(stream)
        result = {table: {'beforeRows': sum(before[table].values()), 'afterRows': sum(current[table].values()),
                  'changedOrMissingPreexistingRows': sum((collections.Counter(before[table]) - collections.Counter(current[table])).values()),
                  'newRows': sum((collections.Counter(current[table]) - collections.Counter(before[table])).values())}
                  for table in TABLES}
        Path(sys.argv[3]).write_text(json.dumps(result, indent=2) + '\n')
        print(json.dumps(result))
        return int(any(v['changedOrMissingPreexistingRows'] for v in result.values()))
    else:
        raise RuntimeError('Expected before or after')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
