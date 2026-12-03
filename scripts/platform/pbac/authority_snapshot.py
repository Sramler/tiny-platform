"""Offline relation evidence for PBAC conversion; never generates grants or policies.

A matching digest is necessary for conversion planning, not proof of equivalence or
permission to cut over. Source snapshots must be recaptured under the write freeze.
"""
import hashlib
import json
import re

# Code-owned allowlist. No credentials, names, tokens, or arbitrary table selection.
COLUMNS = {
    'permission': ('id', 'tenant_id', 'permission_code', 'module_code', 'action_code', 'enabled'),
    'role': ('id', 'tenant_id', 'role_level', 'enabled'),
    'role_permission': ('id', 'tenant_id', 'role_id', 'permission_id'),
    'role_assignment': ('id', 'principal_type', 'principal_id', 'role_id', 'tenant_id',
                        'scope_type', 'scope_id', 'status', 'start_time', 'end_time'),
    'role_hierarchy': ('id', 'tenant_id', 'parent_role_id', 'child_role_id'),
    'role_data_scope': ('id', 'tenant_id', 'role_id', 'module', 'scope_type', 'access_type'),
    'role_data_scope_item': ('id', 'role_data_scope_id', 'target_type', 'target_id'),
    'tenant_user': ('id', 'tenant_id', 'user_id', 'status', 'joined_at', 'left_at'),
    'user_unit': ('id', 'tenant_id', 'user_id', 'unit_id', 'is_primary', 'status', 'joined_at', 'left_at'),
}


def snapshot_sql(database):
    if not re.fullmatch(r"[a-z][a-z0-9_]{0,63}", database):
        raise ValueError("Invalid snapshot database")
    statements = ["SET SESSION TRANSACTION ISOLATION LEVEL REPEATABLE READ",
                  "SET SESSION time_zone = '+00:00'",
                  "START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY"]
    for table, columns in COLUMNS.items():
        statements.append("SELECT '__table__',TABLE_NAME,ENGINE FROM information_schema.TABLES "
                          "WHERE TABLE_SCHEMA='%s' AND TABLE_NAME='%s'" % (database, table))
        fields = ','.join("'%s',`%s`" % (column, column) for column in columns)
        # HEX avoids mysql batch escaping of JSON strings (backslashes, tabs, unicode).
        statements.append("SELECT '%s',HEX(JSON_OBJECT(%s)) FROM `%s`.`%s` ORDER BY id" %
                          (table, fields, database, table))
    statements += ["SELECT '__snapshot_complete__'", 'COMMIT']
    return ';\n'.join(statements) + ';'


def digest(relations):
    return hashlib.sha256(json.dumps(relations, ensure_ascii=False, sort_keys=True,
                                    separators=(',', ':')).encode()).hexdigest()


def validate_relations(relations):
    if not isinstance(relations, dict) or set(relations) != set(COLUMNS):
        raise ValueError('Incomplete source relation coverage')
    for table, rows in relations.items():
        if not isinstance(rows, list):
            raise ValueError('Source relation must be a row list')
        seen = set()
        for row in rows:
            if not isinstance(row, dict) or set(row) != set(COLUMNS[table]):
                raise ValueError('Invalid source row columns')
            identity = row['id']
            if type(identity) is not int or not 0 < identity <= 9223372036854775807 or identity in seen:
                raise ValueError('Invalid or duplicate source identity')
            seen.add(identity)


def parse_snapshot(output):
    lines = output.decode('utf-8').splitlines()
    if not lines or lines[-1] != '__snapshot_complete__':
        raise ValueError('Incomplete authority snapshot')
    relations = {table: [] for table in COLUMNS}
    seen = {table: set() for table in COLUMNS}
    tables = set()
    for line in lines[:-1]:
        if line.startswith('__table__\t'):
            _, table, engine = line.split('\t')
            if table not in COLUMNS or table in tables or engine != 'InnoDB':
                raise ValueError('Missing or non-transactional source table')
            tables.add(table)
            continue
        table, encoded = line.split('\t', 1)
        if table not in COLUMNS:
            raise ValueError('Unknown source relation')
        row = json.loads(bytes.fromhex(encoded))
        if set(row) != set(COLUMNS[table]) or type(row['id']) is not int or row['id'] <= 0:
            raise ValueError('Invalid source row')
        if row['id'] in seen[table]:
            raise ValueError('Duplicate source identity')
        seen[table].add(row['id'])
        relations[table].append(row)
    if tables != set(COLUMNS):
        raise ValueError('Incomplete source table coverage')
    for rows in relations.values():
        rows.sort(key=lambda row: row['id'])
    validate_relations(relations)
    return {'schemaVersion': 1, 'evidenceLevel': 'RELATION_SNAPSHOT_ONLY',
            'consistency': 'SINGLE_REPEATABLE_READ_SNAPSHOT',
            'coverage': list(COLUMNS), 'relations': relations,
            'sourceSha256': digest(relations),
            'cutoverReady': False,
            'excludedEvidence': ['identity-security-state', 'tenant-lifecycle', 'rbac3-constraints',
                                 'endpoint-bindings', 'queued-work', 'policy-equivalence', 'write-freeze']}


def compare(before, after):
    """Detect any source drift, including revoked/deleted records, without emitting identities."""
    for snapshot in (before, after):
        if not isinstance(snapshot, dict) or type(snapshot.get('schemaVersion')) is not int or snapshot.get('schemaVersion') != 1:
            raise ValueError('Unsupported snapshot schema')
        validate_relations(snapshot.get('relations'))
        if snapshot.get('sourceSha256') != digest(snapshot['relations']):
            raise ValueError('Snapshot digest mismatch')
    if any(before.get(key) != after.get(key) for key in ("environment", "database")):
        raise ValueError("Snapshots belong to different environments or databases")
    changes = {}
    for table in COLUMNS:
        old = {row['id']: row for row in before['relations'][table]}
        new = {row['id']: row for row in after['relations'][table]}
        counts = {'added': len(new.keys() - old.keys()), 'removed': len(old.keys() - new.keys()),
                  'changed': sum(old[key] != new[key] for key in old.keys() & new.keys())}
        if any(counts.values()):
            changes[table] = counts
    return {'sourceUnchanged': not changes, 'changes': changes, 'cutoverReady': False}
