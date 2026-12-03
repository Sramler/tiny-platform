#!/usr/bin/env python3
"""Review finite parent dependency pruning; never executes SQL or modifies grants."""
import argparse
import json
from pathlib import Path
import re
from resource_api_dependencies import scope, sql_literal as lit, owner_predicate, endpoint_predicate, verify_evidence


def api_key(ref):
    return ref['method'], ref['uri']


def introduced_by_463(document):
    result = []
    for entry in document['databaseChangeLog']:
        for change in entry['changeSet']['changes']:
            for statement in change.get('sql', {}).get('sql', '').split(';'):
                if not statement.strip().startswith('INSERT INTO menu_api_dependency('):
                    continue
                def value(column, alias):
                    match = re.search(r'BINARY '+alias+r'\.'+column+r"=BINARY CONVERT\(X'([0-9a-f]+)' USING utf8mb4\)", statement)
                    if not match:
                        raise ValueError('Exact generated 463 natural key required')
                    return bytes.fromhex(match[1]).decode()
                tenant = re.search(r'o\.tenant_id <=> (NULL|[0-9]+)', statement)
                result.append({'level': value('resource_level', 'o'), 'tenantId': '*' if tenant is None else None if tenant[1] == 'NULL' else int(tenant[1]), 'path': value('path', 'o'), 'method': value('method', 'a'), 'uri': value('uri', 'a')})
    return result


def baseline_pairs(menus, endpoints, edges):
    mi, ai = {m['id']: m for m in menus}, {a['id']: a for a in endpoints}
    result = set()
    for e in edges:
        if e['type'] == 'MENU':
            m, a = mi[e['ownerId']], ai[e['apiEndpointId']]
            result.add((*scope(m), m['path'], a['method'], a['uri']))
    return result


def plan(manifests, menus, actions, endpoints, edges, introduced, protected):
    errors, removable, preserved, absent, seen = [], [], [], [], set()
    current = {(e['type'], e['ownerId'], e['apiEndpointId']) for e in edges}
    for manifest in manifests:
        if manifest.get('schemaVersion') != 1:
            raise ValueError('schemaVersion 1 required')
        for entry in manifest['owners']:
            spec = entry['owner']
            if spec['type'] != 'MENU':
                raise ValueError('Only explicit parent MENU dependencies may be pruned')
            key = json.dumps(spec, sort_keys=True)
            if key in seen:
                raise ValueError('Duplicate parent pruning declaration')
            seen.add(key)
            verify_evidence([{'owners': [{'evidence': entry.get('evidence', [])}]}])
            if not entry.get('evidence'):
                raise ValueError('Pruning source evidence required')
            keep = {api_key(x) for x in entry['retainApis']}
            refs = entry['removeOnlyIfIntroducedBy463']
            if len({api_key(x) for x in refs}) != len(refs) or keep.intersection(map(api_key, refs)):
                raise ValueError('Disjoint distinct retain/remove relations required')
            owners = [m for m in menus if m.get('enabled') and m.get('type') == 1 and m['level'] == spec['level'] and m['path'] == spec['path'] and (spec.get('tenantId') == '*' or m.get('tenantId') == spec.get('tenantId'))]
            if not owners:
                errors.append({'owner': spec, 'error': 'missing_parent'})
            by_scope = {}
            for m in owners:
                by_scope.setdefault(scope(m), []).append(m)
            for target_scope, same_owners in by_scope.items():
                if len(same_owners) != 1:
                    errors.append({'owner': spec, 'error': 'ambiguous_parent', 'scope': target_scope})
                    continue
                m = same_owners[0]
                for ref in refs:
                    if ref.get('classification') not in ('child-owned', 'incorrectly-attributed') or not ref.get('reason'):
                        raise ValueError('Source-reviewed classification and reason required')
                    pair = (*target_scope, m['path'], *api_key(ref))
                    matches = [a for a in endpoints if a.get('enabled') and scope(a) == target_scope and api_key(a) == api_key(ref)]
                    if len(matches) != 1:
                        errors.append({'owner': spec, 'api': ref, 'error': 'endpoint_missing_or_ambiguous', 'scope': target_scope})
                        continue
                    a = matches[0]
                    item = {'owner': {**spec, 'tenantId': m.get('tenantId')}, 'ownerId': m['id'], 'apiEndpointId': a['id'], 'api': ref, 'revision': m['revision'], 'evidence': entry['evidence']}
                    if pair in protected:
                        preserved.append({**item, 'reason': 'pre463_baseline'})
                        continue
                    if not any(x['level'] == target_scope[0] and x['path'] == m['path'] and x['tenantId'] in ('*', target_scope[1]) and api_key(x) == api_key(ref) for x in introduced):
                        preserved.append({**item, 'reason': 'not_introduced_by_463'})
                        continue
                    if ('MENU', m['id'], a['id']) not in current:
                        absent.append(item)
                        continue
                    if ref['classification'] == 'child-owned':
                        keys = ref.get('childActionKeys', [])
                        valid = bool(keys)
                        for child_key in keys:
                            children = [u for u in actions if u.get('enabled') and scope(u) == target_scope and u.get('parentMenuId') == m['id'] and u.get('pagePath') == m['path'] and u.get('actionKey') == child_key]
                            valid &= len(children) == 1 and ('UI_ACTION', children[0]['id'], a['id']) in current
                        if not valid:
                            errors.append({**item, 'error': 'child_dependency_not_proven'})
                            continue
                    removable.append(item)
    return {'schemaVersion': 1, 'remove': removable, 'preserved': preserved, 'absent': absent, 'errors': errors}


def generate(report, change_id='466-parent-direct-api-dependencies'):
    if report['errors'] or not re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_-]{0,100}', change_id):
        raise ValueError('Zero-error reviewed plan and canonical change ID required')
    migration = lit(change_id)
    checks, inserts = [], []
    for item in report['remove']:
        owner = owner_predicate(item['owner'], 'm')
        ep = endpoint_predicate(item['api'], owner='m')
        predicate = f'{owner} AND {ep}'
        checks.append(f'SELECT COUNT(*) bad FROM menu m WHERE {owner} AND (SELECT COUNT(*) FROM api_endpoint a WHERE {ep})<>1')
        checks.append(f'SELECT IF(COUNT(*)=1,0,1) bad FROM menu m WHERE {owner}')
        checks.append(f"SELECT COUNT(*) bad FROM menu m WHERE {owner} AND m.dependency_revision<>{item['revision']}")
        if item['api']['classification'] == 'child-owned':
            for key in item['api']['childActionKeys']:
                checks.append(f"SELECT COUNT(*) bad FROM menu m JOIN api_endpoint a ON {ep} WHERE {owner} AND (SELECT COUNT(*) FROM ui_action u JOIN ui_action_api_dependency ud ON ud.ui_action_id=u.id AND ud.api_endpoint_id=a.id WHERE u.enabled=1 AND u.tenant_id <=> m.tenant_id AND BINARY u.resource_level=BINARY m.resource_level AND u.parent_menu_id=m.id AND BINARY u.page_path=BINARY m.path AND BINARY u.action_key=BINARY {lit(key)})<>1")
        proof = json.dumps({'classification': item['api']['classification'], 'reason': item['api']['reason'], 'childActionKeys': item['api'].get('childActionKeys', []), 'evidence': item['evidence']}, ensure_ascii=False)
        inserts.append(f"INSERT INTO resource_dependency_prune_receipt(migration_id,menu_id,api_endpoint_id,tenant_id,resource_level,original_document,proof_document,created_at) SELECT {migration},m.id,a.id,m.tenant_id,m.resource_level,JSON_OBJECT('path',m.path,'method',a.method,'uri',a.uri,'dependencyRevision',m.dependency_revision,'dependencyDeclared',CAST(m.dependency_declared AS UNSIGNED)),CAST({lit(proof)} AS JSON),NOW(6) FROM menu m JOIN api_endpoint a ON {ep} JOIN menu_api_dependency d ON d.menu_id=m.id AND d.api_endpoint_id=a.id WHERE {owner} AND NOT EXISTS(SELECT 1 FROM resource_dependency_prune_receipt r WHERE BINARY r.migration_id=BINARY {migration} AND r.menu_id=m.id AND r.api_endpoint_id=a.id)")
    if not checks:
        raise ValueError('Nonempty explicit pruning plan required')
    sql = ';\n'.join(inserts) + ';\n'
    changed = f"BINARY r.migration_id=BINARY {migration} AND CAST(JSON_UNQUOTE(JSON_EXTRACT(r.original_document,'$.dependencyRevision')) AS UNSIGNED)=m.dependency_revision AND EXISTS(SELECT 1 FROM menu_api_dependency d WHERE d.menu_id=r.menu_id AND d.api_endpoint_id=r.api_endpoint_id)"
    sql += f"INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) SELECT 'MENU_CONFIG',m.tenant_id,m.resource_level,m.tenant_id,UUID(),1,{migration},NOW(),NOW() FROM menu m JOIN resource_dependency_prune_receipt r ON r.menu_id=m.id WHERE {changed} AND ((m.resource_level='PLATFORM' AND m.tenant_id IS NULL) OR (m.resource_level='TENANT' AND m.tenant_id IS NOT NULL)) GROUP BY m.tenant_id,m.resource_level ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason={migration},updated_at=NOW();\n"
    sql += f"UPDATE menu m JOIN (SELECT DISTINCT menu_id,CAST(JSON_UNQUOTE(JSON_EXTRACT(original_document,'$.dependencyRevision')) AS UNSIGNED) revision FROM resource_dependency_prune_receipt WHERE BINARY migration_id=BINARY {migration}) r ON r.menu_id=m.id AND r.revision=m.dependency_revision SET m.dependency_revision=m.dependency_revision+1;\n"
    sql += f"DELETE d FROM menu_api_dependency d JOIN resource_dependency_prune_receipt r ON r.menu_id=d.menu_id AND r.api_endpoint_id=d.api_endpoint_id WHERE BINARY r.migration_id=BINARY {migration};"
    ddl = "CREATE TABLE resource_dependency_prune_receipt(migration_id VARCHAR(120) NOT NULL,menu_id BIGINT NOT NULL,api_endpoint_id BIGINT NOT NULL,tenant_id BIGINT NULL,resource_level VARCHAR(16) NOT NULL,original_document JSON NOT NULL,proof_document JSON NOT NULL,created_at DATETIME(6) NOT NULL,PRIMARY KEY(migration_id,menu_id,api_endpoint_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci"
    check = 'SELECT COALESCE(SUM(bad),0) FROM ('+' UNION ALL '.join(checks)+') pruning_checks'
    return {'databaseChangeLog': [{'changeSet': {'id': change_id+'-receipt', 'author': 'tiny-platform', 'changes': [{'sql': {'dbms': 'mysql', 'sql': ddl}}]}}, {'changeSet': {'id': change_id, 'author': 'tiny-platform', 'runInTransaction': True, 'preConditions': [{'onFail': 'HALT'}, {'onError': 'HALT'}, {'sqlCheck': {'expectedResult': '0', 'sql': check}}], 'changes': [{'sql': {'dbms': 'mysql', 'splitStatements': True, 'sql': sql}}], 'rollback': [{'sql': {'dbms': 'mysql', 'sql': f"SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Restore reviewed edges from resource_dependency_prune_receipt with current parent and child checks; no automatic rollback'"}}]}}]}


def update_active(manifests, pruning):
    by_key = {json.dumps(e['owner'], sort_keys=True): e for p in pruning for e in p['owners']}
    for manifest in manifests:
        for e in manifest['owners']:
            p = by_key.get(json.dumps(e['owner'], sort_keys=True))
            if p:
                e['apis'] = p['retainApis'] + p.get('unresolvedApis', [])
                if not e['apis']:
                    e['noApiReason'] = 'Presentation container; registered child nodes own business requests'
    return manifests


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('menus', 'actions', 'endpoints', 'edges', 'baseline-dir', 'introduced-changelog', 'report'):
        parser.add_argument('--'+name, required=True)
    parser.add_argument('--pruning', action='append', required=True)
    parser.add_argument('--generate')
    parser.add_argument('--change-id', default='466-parent-direct-api-dependencies')
    args = parser.parse_args()
    load = lambda path: json.loads(Path(path).read_text())
    base = Path(args.baseline_dir)
    protected = baseline_pairs(load(base/'resource-menu-inventory.json'), load(base/'resource-endpoint-inventory.json'), load(base/'resource-edge-inventory.json'))
    report = plan([load(p) for p in args.pruning], load(args.menus), load(args.actions), load(args.endpoints), load(args.edges), introduced_by_463(load(args.introduced_changelog)), protected)
    Path(args.report).write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n')
    if args.generate:
        Path(args.generate).write_text(json.dumps(generate(report, args.change_id), ensure_ascii=False, indent=2)+'\n')
    print(json.dumps({key: len(report[key]) for key in ('remove', 'preserved', 'absent', 'errors')}))
    return int(bool(report['errors']))


if __name__ == '__main__':
    raise SystemExit(main())
