#!/usr/bin/env python3
"""Opt-in real MySQL contract check using only an owned synthetic database."""
import os
import secrets
import subprocess
from authority_snapshot import COLUMNS, compare, parse_snapshot, snapshot_sql


def main():
    if not os.environ.get('DB_PASSWORD'):
        print('Missing DB_PASSWORD'); return 2
    database = 'tp_pbac_snapshot_' + secrets.token_hex(12)
    environment = {**os.environ, 'MYSQL_PWD': os.environ['DB_PASSWORD']}
    command = ['mysql', '--protocol=TCP', '--batch', '--skip-column-names',
               '--host=' + os.environ.get('DB_HOST', '127.0.0.1'),
               '--port=' + os.environ.get('DB_PORT', '3306'),
               '--user=' + os.environ.get('DB_USER', 'root')]

    def sql(statement):
        result = subprocess.run(command, env=environment, input=statement.encode(), capture_output=True, timeout=30)
        if result.returncode:
            # Never echo SQL, credentials or connection output.
            raise RuntimeError('Synthetic MySQL verification failed')
        return result.stdout

    created = False
    try:
        sql('CREATE DATABASE `' + database + '`'); created = True
        for table, columns in COLUMNS.items():
            definitions = ','.join('`%s` %s' % (name, 'BIGINT PRIMARY KEY' if name == 'id' else 'VARCHAR(255) NULL') for name in columns)
            sql('CREATE TABLE `%s`.`%s` (%s) ENGINE=InnoDB' % (database, table, definitions))
        sql("INSERT INTO `%s`.role_assignment (id,status,end_time) VALUES (1,'ACTIVE','2026-10-01 00:00:00')" % database)
        first = parse_snapshot(sql(snapshot_sql(database)))
        second = parse_snapshot(sql(snapshot_sql(database)))
        assert compare(first, second)['sourceUnchanged'], 'Unchanged snapshot differs'
        sql("UPDATE `%s`.role_assignment SET status='DISABLED' WHERE id=1" % database)
        revoked = parse_snapshot(sql(snapshot_sql(database)))
        assert compare(first, revoked)['changes'] == {'role_assignment': {'added': 0, 'removed': 0, 'changed': 1}}
        sql('DELETE FROM `%s`.role_assignment WHERE id=1' % database)
        deleted = parse_snapshot(sql(snapshot_sql(database)))
        assert compare(first, deleted)['changes']['role_assignment']['removed'] == 1
        print('PASS synthetic MySQL snapshot: stable/revoke/delete; cutoverReady=false')
    finally:
        if created:
            sql('DROP DATABASE `' + database + '`')
            print('PASS owned synthetic database cleanup')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
