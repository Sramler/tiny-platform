#!/usr/bin/env python3
"""Render a finite, reviewed title-only Liquibase migration; never connect to a DB."""
import argparse
import json
from pathlib import Path

TABLES = {'MENU': ('menu', 'path'), 'UI_ACTION': ('ui_action', 'page_path'), 'API_ENDPOINT': ('api_endpoint', 'uri')}
REASON = '472-reviewed-resource-display-names'


def literal(value):
    return "CONVERT(X'%s' USING utf8mb4)" % value.encode('utf-8').hex()


def validate(document):
    if document.get('schemaVersion') != 1 or not document.get('entries'):
        raise ValueError('A nonempty versioned reviewed plan is required')
    seen = set()
    for row in document['entries']:
        if set(row) - {'carrier', 'scope', 'tenantId', 'name', 'path', 'method', 'actionKey', 'oldTitle', 'newTitle'}:
            raise ValueError('Only display-title matching fields are allowed')
        if row.get('carrier') not in TABLES or row.get('scope') not in ('PLATFORM', 'TENANT'):
            raise ValueError('Explicit carrier namespace and scope required')
        if 'tenantId' not in row or (row['tenantId'] is not None and (type(row['tenantId']) is not int or row['tenantId'] <= 0)) or (row['scope'] == 'PLATFORM' and row['tenantId'] is not None):
            raise ValueError('Exact existing owner or template identity required')
        for field in ('name', 'oldTitle', 'newTitle'):
            value = row.get(field)
            if not isinstance(value, str) or not value.strip() or len(value) > 100 or any(ord(c) < 32 for c in value):
                raise ValueError('Canonical bounded text required: ' + field)
        if row['oldTitle'] == row['newTitle'] or not row.get('path', '').startswith('/'):
            raise ValueError('An actual title change and exact resource path are required')
        if row['carrier'] == 'API_ENDPOINT' and row.get('method') not in ('GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS'):
            raise ValueError('Exact API method required')
        if row['carrier'] == 'UI_ACTION' and not row.get('actionKey'):
            raise ValueError('Exact presentation action key required')
        identity = tuple(row.get(k) for k in ('carrier', 'scope', 'tenantId', 'name', 'path', 'method', 'actionKey', 'oldTitle'))
        if identity in seen:
            raise ValueError('Duplicate source identity')
        seen.add(identity)
    return document['entries']


def predicate(row, reverse=False):
    _, path_column = TABLES[row['carrier']]
    fields = [('resource_level', row['scope']), ('name', row['name']), (path_column, row['path']),
              ('title', row['newTitle'] if reverse else row['oldTitle'])]
    if row['carrier'] == 'API_ENDPOINT':
        fields.append(('method', row['method']))
    if row['carrier'] == 'UI_ACTION':
        fields.append(('action_key', row['actionKey']))
    return ' AND '.join('BINARY %s=BINARY %s' % (key, literal(value)) for key, value in fields) + ' AND tenant_id <=> ' + ('NULL' if row['tenantId'] is None else str(row['tenantId']))


def version_signal(rows, reverse=False):
    selections = ['SELECT tenant_id,resource_level FROM %s WHERE %s' % (TABLES[r['carrier']][0], predicate(r, reverse))
                  for r in rows if r['carrier'] != 'API_ENDPOINT']
    if not selections:
        return ''
    return ("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at)\n"
            "SELECT 'MENU_CONFIG',tenant_id,resource_level,tenant_id,UUID(),1,%s,NOW(),NOW() FROM (%s) changed\n"
            "WHERE (resource_level='PLATFORM' AND tenant_id IS NULL) OR (resource_level='TENANT' AND tenant_id IS NOT NULL)\n"
            "GROUP BY tenant_id,resource_level ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=%s,updated_at=NOW();\n"
            % (literal(REASON), '\nUNION\n'.join(selections), literal(REASON)))


def sql(rows, reverse=False):
    # Signal only scopes containing an exact old-title match, before changing the title.
    result = version_signal(rows, reverse)
    for row in rows:
        table, _ = TABLES[row['carrier']]
        result += 'UPDATE %s SET title=%s,updated_at=NOW() WHERE %s;\n' % (
            table, literal(row['oldTitle'] if reverse else row['newTitle']), predicate(row, reverse))
    return result


def migration(document):
    rows = validate(document)
    return {'databaseChangeLog': [{'changeSet': {
        'id': REASON, 'author': 'tiny-platform', 'runInTransaction': True,
        'preConditions': [{'onFail': 'HALT'}, {'onError': 'HALT'}, {'dbms': {'type': 'mysql'}},
                          *[{'tableExists': {'tableName': table}} for table in ('menu', 'ui_action', 'api_endpoint', 'runtime_version_signal')]],
        'changes': [{'sql': {'splitStatements': True, 'sql': sql(rows)}}],
        'rollback': [{'sql': {'splitStatements': True, 'sql': sql(rows, True)}}],
    }}]}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('plan', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    args.output.write_text(json.dumps(migration(json.loads(args.plan.read_text())), ensure_ascii=False, indent=2) + '\n')
