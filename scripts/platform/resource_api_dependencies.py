#!/usr/bin/env python3
"""Read-only explicit resource/API dependency inventory audit. Never grants permissions."""
import argparse
import json
import re
from copy import deepcopy
from pathlib import Path


def scope(row):
    level, tenant = row.get('level'), row.get('tenantId')
    if level not in ('PLATFORM', 'TENANT') or (level == 'PLATFORM' and tenant is not None):
        raise ValueError('Invalid explicit scope')
    return level, tenant


def owner_key(row):
    base = scope(row)
    if row.get('type') == 'MENU':
        return ('MENU', *base, row['path'])
    if row.get('type') != 'UI_ACTION' or row.get('kind') not in ('UI_ACTION', 'TAB'):
        raise ValueError('Explicit MENU or UI_ACTION/TAB owner required')
    return ('UI_ACTION', *base, row['kind'], row['pagePath'], row['actionKey'])


def protocol_catalog():
    root = Path(__file__).resolve().parents[2]
    paths = list(root.glob('tiny-identity-access-*/src/main/java/**/DefaultSecurityConfig.java'))
    if len(paths) != 1:
        raise ValueError('Unique authentication protocol source required')
    return {(m, u) for m, u in re.findall(r'authenticationRoute\("[A-Z_]+",\s*HttpMethod\.([A-Z]+),\s*"([^"\n]+)"\)', paths[0].read_text())}


def hierarchy_issues(menus, actions):
    """Validate explicit parent identities; identical IDs in different tables remain independent."""
    menu_index, action_index = {}, {}
    for row in menus:
        menu_index.setdefault(row['id'], []).append(row)
    for row in actions:
        action_index.setdefault(row['id'], []).append(row)
    invalid = []
    def unique(index, identity):
        matches = index.get(identity, [])
        return matches[0] if len(matches) == 1 else None
    def menu_problem(start):
        seen, cursor = set(), start
        while cursor is not None:
            if cursor['id'] in seen:
                return 'menu_parent_cycle'
            seen.add(cursor['id'])
            parent_id = cursor.get('parentId')
            if parent_id is None:
                return None
            parent = unique(menu_index, parent_id)
            if parent is None or not parent.get('enabled'):
                return 'missing_active_menu_parent'
            if scope(parent) != scope(start):
                return 'cross_scope_menu_parent'
            cursor = parent
        return None
    for row in menus:
        if not row.get('enabled'):
            continue
        reason = 'ambiguous_menu_identity' if len(menu_index[row['id']]) != 1 else menu_problem(row)
        if reason:
            invalid.append({'type': 'MENU', 'id': row['id'], 'reason': reason})
    for row in actions:
        if not row.get('enabled'):
            continue
        page = unique(menu_index, row.get('parentMenuId'))
        reason = None
        if len(action_index[row['id']]) != 1:
            reason = 'ambiguous_ui_action_identity'
        elif page is None or not page.get('enabled') or page.get('type') != 1:
            reason = 'missing_active_page'
        elif scope(page) != scope(row):
            reason = 'cross_scope_page'
        elif not row.get('pagePath') or page.get('path') != row.get('pagePath'):
            reason = 'page_path_mismatch'
        else:
            reason = menu_problem(page)
        seen, cursor = {row['id']}, row
        while not reason and cursor.get('parentUiActionId') is not None:
            parent_id = cursor['parentUiActionId']
            if parent_id in seen:
                reason = 'ui_action_parent_cycle'
                break
            seen.add(parent_id)
            parent = unique(action_index, parent_id)
            if parent is None or not parent.get('enabled'):
                reason = 'missing_active_ui_action_parent'
            elif scope(parent) != scope(row):
                reason = 'cross_scope_ui_action_parent'
            elif parent.get('kind') != 'TAB':
                reason = 'ui_action_parent_not_tab'
            elif parent.get('parentMenuId') != row.get('parentMenuId') or parent.get('pagePath') != row.get('pagePath'):
                reason = 'ui_action_parent_page_mismatch'
            else:
                cursor = parent
        if reason:
            invalid.append({'type': 'UI_ACTION', 'id': row['id'], 'reason': reason, 'pagePath': row.get('pagePath')})
    return invalid


def dependency_usage(owner_type, ref):
    usage = ref.get('usage', 'REQUIRED')
    if usage not in ('REQUIRED', 'OPTIONAL_GESTURE') or (usage != 'REQUIRED' and owner_type != 'UI_ACTION'):
        raise ValueError(f'Unsupported {owner_type} dependency usage: {usage}')
    return usage


def audit(manifests, menus, actions, endpoints, edges=(), protocols=None):
    protocols = protocol_catalog() if protocols is None else protocols
    owners = {}
    excluded = []
    for row in menus:
        if not row.get('enabled'):
            continue
        if row.get('type') != 1:
            excluded.append({'type': 'MENU', 'id': row['id'], 'reason': 'directory'})
            continue
        key = owner_key({**row, 'type': 'MENU'})
        owners.setdefault(key, []).append(row)
    for row in actions:
        if row.get('enabled'):
            key = owner_key({**row, 'type': 'UI_ACTION'})
            owners.setdefault(key, []).append(row)
    api_index = {}
    for row in endpoints:
        if row.get('enabled'):
            api_index.setdefault((*scope(row), row['method'], row['uri']), []).append(row)
    actual_edges = {(x['type'], int(x['ownerId']), int(x['apiEndpointId'])): dependency_usage(x['type'], x) for x in edges}
    invalid = hierarchy_issues(menus, actions)
    results, seen, errors = [], set(), []
    for manifest in manifests:
        if manifest.get('schemaVersion') != 1:
            raise ValueError('schemaVersion 1 required')
        expanded = []
        for original in manifest['owners']:
            spec = original['owner']
            if spec.get('tenantId') == '*':
                expanded_before = len(expanded)
                levels = {k[2] for k in owners if k[0] == spec['type'] and k[1] == spec['level']}
                for tenant in sorted(levels, key=lambda x: (x is not None, str(x))):
                    clone = deepcopy(original)
                    clone['owner']['tenantId'] = tenant
                    candidate = owner_key(clone['owner'])
                    if candidate in owners:
                        expanded.append(clone)
                if len(expanded) == expanded_before:
                    errors.append({'owner': spec, 'error': 'wildcard_owner_missing'})
            else:
                expanded.append(original)
        for entry in expanded:
            spec = entry['owner']
            key = owner_key(spec)
            if key in seen:
                raise ValueError('Duplicate manifest owner: ' + str(key))
            seen.add(key)
            if not entry.get('evidence') or not all(isinstance(x, str) and x.strip() for x in entry['evidence']):
                raise ValueError('Source evidence required: ' + str(key))
            protocol_refs = entry.get('protocols', [])
            for ref in protocol_refs:
                if (ref.get('method'), ref.get('uri')) not in protocols or not ref.get('evidence'):
                    raise ValueError('Exact source-owned authentication protocol and evidence required')
            refs = entry.get('apis')
            if not isinstance(refs, list) or len(refs) > 100 or (not refs and not entry.get('noApiReason')):
                raise ValueError('Explicit APIs or noApiReason required')
            matches = owners.get(key, [])
            if len(matches) != 1:
                errors.append({'owner': spec, 'error': 'owner_missing_or_ambiguous', 'count': len(matches)})
                continue
            row = matches[0]
            ids, ref_keys, optional_ids = [], set(), []
            for ref in refs:
                if any(k in ref for k in ('level', 'tenantId', 'scope')):
                    raise ValueError('API scope override forbidden')
                method, uri = ref['method'], ref['uri']
                if method not in ('GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS') or not uri.startswith('/') or '?' in uri:
                    raise ValueError('Canonical method/template required')
                ref_key = (*scope(spec), method, uri)
                if ref_key in ref_keys:
                    raise ValueError('Duplicate API reference')
                ref_keys.add(ref_key)
                candidates = api_index.get(ref_key, [])
                if len(candidates) != 1:
                    errors.append({'owner': spec, 'api': ref, 'error': 'endpoint_missing_or_ambiguous', 'count': len(candidates)})
                    continue
                endpoint_id = candidates[0]['id']
                ids.append(endpoint_id)
                expected_usage = dependency_usage(spec['type'], ref)
                if expected_usage == 'OPTIONAL_GESTURE':
                    optional_ids.append(endpoint_id)
                stored = actual_edges.get((spec['type'], row['id'], endpoint_id))
                if stored is not None and stored != expected_usage:
                    errors.append({'owner': spec, 'api': ref, 'error': 'dependency_usage_mismatch',
                                   'expectedUsage': expected_usage, 'actualUsage': stored})
            existing = sorted(e[2] for e in actual_edges if e[:2] == (spec['type'], row['id']))
            missing = sorted(set(ids) - set(existing))
            results.append({'owner': spec, 'id': row['id'], 'revision': row.get('revision', 0), 'declared': bool(row.get('declared')), 'expectedApiIds': sorted(ids), 'optionalGestureApiIds': sorted(optional_ids), 'existingApiIds': existing, 'missingApiIds': missing, 'extraApiIds': sorted(set(existing) - set(ids)), 'evidence': entry['evidence'], 'protocols': protocol_refs})
    unmapped = [{'key': list(key), 'ids': [x['id'] for x in values]} for key, values in owners.items() if key not in seen]
    return {'schemaVersion': 1, 'mapped': results, 'unmapped': unmapped, 'errors': errors, 'excluded': excluded, 'invalid': invalid, 'activeOwnerCount': sum(map(len, owners.values())), 'edgeInventoryProvided': bool(edges)}


def applied(report, edge_inventory_provided):
    return bool(edge_inventory_provided) and not any((report['errors'], report['unmapped'], report['invalid'])) and all(x['declared'] and not x['missingApiIds'] for x in report['mapped'])


def load(path):
    return json.loads(Path(path).read_text())


def capture_database(database, directory):
    # Credentials are consumed by the existing transport from whitelisted DB_* env.
    from pbac.mysql_transaction import MysqlTransaction
    destination = Path(directory)
    destination.mkdir(parents=True, exist_ok=True)
    statements = {
        'menu': "SELECT JSON_OBJECT('id',id,'name',name,'path',path,'type',type,'level',resource_level,'title',title,'enabled',CAST(enabled AS UNSIGNED),'declared',CAST(dependency_declared AS UNSIGNED),'parentId',parent_id,'revision',dependency_revision,'tenantId',tenant_id) FROM menu ORDER BY id",
        'action': "SELECT JSON_OBJECT('id',id,'kind',presentation_kind,'name',name,'level',resource_level,'title',title,'enabled',CAST(enabled AS UNSIGNED),'declared',CAST(dependency_declared AS UNSIGNED),'pagePath',page_path,'revision',dependency_revision,'tenantId',tenant_id,'actionKey',action_key,'parentMenuId',parent_menu_id,'parentUiActionId',parent_ui_action_id) FROM ui_action ORDER BY id",
        'endpoint': "SELECT JSON_OBJECT('id',id,'uri',uri,'name',name,'level',resource_level,'title',title,'method',method,'enabled',CAST(enabled AS UNSIGNED),'tenantId',tenant_id) FROM api_endpoint ORDER BY id",
        'edge': "SELECT JSON_OBJECT('type','MENU','ownerId',menu_id,'apiEndpointId',api_endpoint_id) FROM menu_api_dependency UNION ALL SELECT JSON_OBJECT('type','UI_ACTION','ownerId',ui_action_id,'apiEndpointId',api_endpoint_id,'usage',dependency_usage) FROM ui_action_api_dependency",
    }
    tx = MysqlTransaction(database)
    try:
        tx.query('ROLLBACK; START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY')
        captured = {name: [json.loads(x) for x in tx.query(sql)] for name, sql in statements.items()}
        tx.query('ROLLBACK')
    finally:
        tx.close()
    for name, rows in captured.items():
        (destination / ('resource-' + name + '-inventory.json')).write_text(json.dumps(rows, ensure_ascii=False, indent=2) + '\n')
    return {name: len(rows) for name, rows in captured.items()}


def verify_evidence(manifests):
    root = Path(__file__).resolve().parents[2]
    for manifest in manifests:
        for entry in manifest['owners']:
            sources = list(entry.get('evidence', []))
            for ref in entry.get('protocols', []):
                values = ref.get('evidence', [])
                sources.extend([values] if isinstance(values, str) else values)
            for source in sources:
                path = re.sub(r':\d+(?::\d+)?$', '', source)
                resolved = (root / path).resolve()
                if not resolved.is_relative_to(root) or not resolved.is_file():
                    raise ValueError('Missing repository evidence: ' + source)


def sql_literal(value):
    if value is None:
        return 'NULL'
    if isinstance(value, int):
        return str(value)
    return "CONVERT(X'%s' USING utf8mb4)" % str(value).encode().hex()


def owner_predicate(spec, alias='o'):
    parts = [f'{alias}.enabled=1', f'BINARY {alias}.resource_level=BINARY {sql_literal(spec["level"])}']
    if spec.get('tenantId') != '*':
        parts.append(f'{alias}.tenant_id <=> {sql_literal(spec.get("tenantId"))}')
    if spec['type'] == 'MENU':
        parts.extend([f'{alias}.type=1', f'BINARY {alias}.path=BINARY {sql_literal(spec["path"])}'])
    else:
        parts.extend(f'BINARY {alias}.{column}=BINARY {sql_literal(spec[field])}' for field, column in [('kind', 'presentation_kind'), ('pagePath', 'page_path'), ('actionKey', 'action_key')])
    return ' AND '.join(parts)


def endpoint_predicate(ref, alias='a', owner='o'):
    return f"{alias}.enabled=1 AND {alias}.tenant_id <=> {owner}.tenant_id AND BINARY {alias}.resource_level=BINARY {owner}.resource_level AND BINARY {alias}.method=BINARY {sql_literal(ref['method'])} AND BINARY {alias}.uri=BINARY {sql_literal(ref['uri'])}"


def generate_changelog(manifests, change_id, author='tiny-platform'):
    """Return a Liquibase JSON document; output is never executed by this tool."""
    if not re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_-]{0,100}', change_id):
        raise ValueError('Canonical change ID required')
    verify_evidence(manifests)
    statements, checks, seen = [], [], set()
    for manifest in manifests:
        for entry in manifest['owners']:
            spec = entry['owner']
            key = owner_key(spec) if spec.get('tenantId') != '*' else json.dumps(spec, sort_keys=True)
            if key in seen:
                raise ValueError('Duplicate manifest owner')
            seen.add(key)
            table = 'menu' if spec['type'] == 'MENU' else 'ui_action'
            predicate = owner_predicate(spec)
            refs = entry['apis']
            # Require at least one enabled exact owner, and one owner per scope.
            checks.append(f'SELECT IF(COUNT(*)=0,1,0) bad FROM {table} o WHERE {predicate}')
            checks.append(f'SELECT COUNT(*) bad FROM (SELECT o.tenant_id,o.resource_level FROM {table} o WHERE {predicate} GROUP BY o.tenant_id,o.resource_level HAVING COUNT(*)<>1) duplicates')
            for ref in refs:
                ep = endpoint_predicate(ref)
                usage = dependency_usage(spec['type'], ref)
                if table == 'ui_action':
                    checks.append(f'SELECT COUNT(*) bad FROM {table} o JOIN ui_action_api_dependency d ON d.ui_action_id=o.id JOIN api_endpoint a ON a.id=d.api_endpoint_id WHERE {predicate} AND {ep} AND d.dependency_usage<>{sql_literal(usage)}')
                checks.append(f'SELECT COUNT(*) bad FROM {table} o WHERE {predicate} AND (SELECT COUNT(*) FROM api_endpoint a WHERE {ep})<>1')
            missing = []
            for ref in refs:
                missing.append(f'NOT EXISTS(SELECT 1 FROM {table}_api_dependency d JOIN api_endpoint a ON a.id=d.api_endpoint_id WHERE d.{table}_id=o.id AND {endpoint_predicate(ref)})')
            needs = '(o.dependency_declared=0' + ((' OR ' + ' OR '.join(missing)) if missing else '') + ')'
            reason = sql_literal('explicit-resource-api-dependency-closure')
            statements.append(f"INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) SELECT 'MENU_CONFIG',o.tenant_id,o.resource_level,o.tenant_id,UUID(),1,{reason},NOW(),NOW() FROM {table} o WHERE {predicate} AND {needs} AND ((o.resource_level='PLATFORM' AND o.tenant_id IS NULL) OR (o.resource_level='TENANT' AND o.tenant_id IS NOT NULL)) GROUP BY o.tenant_id,o.resource_level ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason={reason},updated_at=NOW()")
            statements.append(f'UPDATE {table} o SET o.dependency_declared=1,o.dependency_revision=o.dependency_revision+1 WHERE {predicate} AND {needs}')
            for ref in refs:
                usage_column = ',dependency_usage' if table == 'ui_action' else ''
                usage_value = ',' + sql_literal(dependency_usage(spec['type'], ref)) if usage_column else ''
                statements.append(f'INSERT INTO {table}_api_dependency({table}_id,api_endpoint_id{usage_column}) SELECT o.id,a.id{usage_value} FROM {table} o JOIN api_endpoint a ON {endpoint_predicate(ref)} WHERE {predicate} AND NOT EXISTS(SELECT 1 FROM {table}_api_dependency d WHERE d.{table}_id=o.id AND d.api_endpoint_id=a.id)')
    combined = 'SELECT COALESCE(SUM(bad),0) FROM (' + ' UNION ALL '.join(checks) + ') dependency_checks'
    return {'databaseChangeLog': [{'changeSet': {'id': change_id, 'author': author, 'runInTransaction': True, 'preConditions': [{'onFail': 'HALT'}, {'onError': 'HALT'}, {'dbms': {'type': 'mysql'}}, {'sqlCheck': {'expectedResult': '0', 'sql': combined}}], 'changes': [{'sql': {'dbms': 'mysql', 'splitStatements': True, 'sql': ';\n'.join(statements) + ';'}}]}}]}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--verify-evidence', action='store_true')
    p.add_argument('--generate', help='Write JSON-formatted Liquibase changelog, never execute')
    p.add_argument('--change-id')
    p.add_argument('--capture-db', help='Read-only capture of explicit database')
    p.add_argument('--report-dir', help='Inventory capture directory')
    p.add_argument('--manifest', action='append')
    p.add_argument('--menus')
    p.add_argument('--actions')
    p.add_argument('--endpoints')
    p.add_argument('--edges', help='JSON rows: type, ownerId, apiEndpointId')
    p.add_argument('--report')
    p.add_argument('--require-complete', action='store_true')
    p.add_argument('--require-applied', action='store_true', help='Require all owners valid, declared and expected edges present')
    a = p.parse_args()
    if a.capture_db:
        if not a.report_dir:
            p.error('--capture-db requires --report-dir')
        print(json.dumps(capture_database(a.capture_db, a.report_dir)))
        return 0
    if not all((a.manifest, a.menus, a.actions, a.endpoints, a.report)):
        p.error('audit requires manifest, menus, actions, endpoints and report')
    manifests = [load(x) for x in a.manifest]
    if a.verify_evidence or a.generate:
        verify_evidence(manifests)
    report = audit(manifests, load(a.menus), load(a.actions), load(a.endpoints), load(a.edges) if a.edges else ())
    Path(a.report).write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({k: len(report[k]) for k in ('mapped', 'unmapped', 'errors', 'excluded')}))
    if a.generate:
        if not a.change_id or not a.edges or report['errors']:
            p.error('generation requires change-id, explicit edges snapshot and zero audit errors')
        Path(a.generate).write_text(json.dumps(generate_changelog(manifests, a.change_id), ensure_ascii=False, indent=2) + '\n')
    return 1 if report['errors'] or (a.require_complete and report['unmapped']) or (a.require_applied and not applied(report, a.edges is not None)) else 0


if __name__ == '__main__':
    raise SystemExit(main())
