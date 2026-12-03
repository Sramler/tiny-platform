#!/usr/bin/env python3
"""Plan and generate finite code-evidenced presentation metadata. Never execute SQL or grant roles."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from resource_api_dependencies import protocol_catalog, scope, sql_literal as lit, endpoint_predicate, verify_evidence


def identity(n):
    if n.get('level') not in ('PLATFORM', 'TENANT') or (n.get('level') == 'PLATFORM' and n.get('tenantId') not in (None, '*')):
        raise ValueError('Explicit compatible resource scope required')
    tenant = n.get('tenantId')
    if tenant not in (None, '*') and (type(tenant) is not int or tenant <= 0):
        raise ValueError('Canonical tenant identity required')
    if n.get('kind') not in ('TAB', 'UI_ACTION'):
        raise ValueError('TAB/UI_ACTION required')
    if not n.get('pagePath', '').startswith('/') or not re.fullmatch(r'[a-z][a-z0-9-]*', n.get('actionKey', '')):
        raise ValueError('Explicit pagePath and actionKey required')
    return n['level'], n.get('tenantId'), n['kind'], n['pagePath'], n['actionKey']


def ordered_nodes(manifests):
    entries, seen = [], set()
    for manifest in manifests:
        if manifest.get('schemaVersion') != 1:
            raise ValueError('schemaVersion 1 required')
        for n in manifest['nodes']:
            key = identity(n)
            public_key = (n['level'], n.get('tenantId'), n['pagePath'], n['actionKey'])
            if public_key in seen:
                raise ValueError('Duplicate presentation node')
            seen.add(public_key)
            if not n.get('title') or not n.get('evidence') or not isinstance(n.get('apis'), list) or not isinstance(n.get('requirements'), list):
                raise ValueError('Title/evidence/explicit APIs/requirements required')
            if len(n['apis']) > 100:
                raise ValueError('API dependency budget exceeded')
            api_keys = set()
            for ref in n['apis']:
                if any(k in ref for k in ('level', 'tenantId', 'scope')):
                    raise ValueError('API scope override forbidden')
                if ref.get('method') not in ('GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS') or not ref.get('uri', '').startswith('/') or '?' in ref['uri']:
                    raise ValueError('Canonical method/template required')
                key = (ref['method'], ref['uri'])
                if key in api_keys:
                    raise ValueError('Duplicate API relation')
                api_keys.add(key)
            for r in n['requirements']:
                if not r.get('permissionCode') or type(r.get('group')) is not int or r['group'] < 0 or type(r.get('negated')) is not bool:
                    raise ValueError('Complete typed permission requirement required')
            verify_evidence([{'owners': [{'evidence': n['evidence'], 'protocols': n.get('protocols', [])}]}])
            for ref in n.get('protocols', []):
                if (ref.get('method'), ref.get('uri')) not in protocol_catalog() or not ref.get('evidence'):
                    raise ValueError('Exact authentication protocol evidence required')
            entries.append(n)
    result, pending = [], list(entries)
    while pending:
        available = []
        for n in pending:
            parent = n.get('parentActionKey')
            dependencies = [p for p in pending if p['level'] == n['level'] and p.get('tenantId') == n.get('tenantId') and p['pagePath'] == n['pagePath'] and p['actionKey'] == parent] if parent else []
            if any(p['kind'] != 'TAB' for p in dependencies):
                raise ValueError('Parent must be TAB')
            if not dependencies:
                available.append(n)
        if not available:
            raise ValueError('Presentation parent cycle')
        for n in available:
            result.append(n)
            pending.remove(n)
    return result


def catalogue_codes(catalogue):
    result = set()
    for entry in catalogue.get('actions', []):
        if not entry.get('permissionCode') or not entry.get('evidence'):
            raise ValueError('Code-owned action evidence required')
        verify_evidence([{'owners': [{'evidence': entry['evidence']}]}])
        result.add(entry['permissionCode'])
    return result


def node_name(n):
    return 'presentation-catalogue-' + hashlib.sha256(json.dumps(identity(n), ensure_ascii=False).encode()).hexdigest()[:24]


def node_pred(n, alias='u', owner='m', include_kind=True):
    kind = f" AND BINARY {alias}.presentation_kind=BINARY {lit(n['kind'])}" if include_kind else ''
    return f"{alias}.tenant_id <=> {owner}.tenant_id AND BINARY {alias}.resource_level=BINARY {owner}.resource_level{kind} AND BINARY {alias}.page_path=BINARY {lit(n['pagePath'])} AND BINARY {alias}.action_key=BINARY {lit(n['actionKey'])}"


def page_pred(n, alias='m'):
    value = f"{alias}.enabled=1 AND {alias}.type=1 AND BINARY {alias}.resource_level=BINARY {lit(n['level'])} AND BINARY {alias}.path=BINARY {lit(n['pagePath'])}"
    if n.get('tenantId') != '*':
        value += f" AND {alias}.tenant_id <=> {lit(n.get('tenantId'))}"
    return value


def plan(manifests, menus, actions, endpoints, permissions, catalogue):
    nodes, codes = ordered_nodes(manifests), catalogue_codes(catalogue)
    errors, resolved, gate = [], [], []
    virtual_actions = list(actions)
    resolved_keys = set()
    for n in nodes:
        pages = [m for m in menus if m.get('enabled') and m.get('type') == 1 and m['level'] == n['level'] and m['path'] == n['pagePath'] and (n.get('tenantId') == '*' or m.get('tenantId') == n.get('tenantId'))]
        if not pages:
            errors.append({'node': n, 'error': 'missing_active_page'})
        scopes = set()
        for m in pages:
            current = scope(m)
            if current in scopes:
                errors.append({'node': n, 'error': 'ambiguous_active_page', 'scope': current})
                continue
            scopes.add(current)
            resolved_key = (*current, n['pagePath'], n['actionKey'])
            if resolved_key in resolved_keys:
                errors.append({'node': n, 'error': 'overlapping_node_declaration', 'scope': current})
            resolved_keys.add(resolved_key)
            same = lambda row: scope(row) == current
            existing = [a for a in virtual_actions if same(a) and a.get('pagePath') == n['pagePath'] and a.get('actionKey') == n['actionKey']]
            if len(existing) > 1 or any(not a.get('enabled') or a.get('kind') != n['kind'] for a in existing):
                errors.append({'node': n, 'error': 'ambiguous_or_disabled_node', 'scope': current})
            if len(existing) == 1 and 'id' in existing[0] and existing[0].get('name') != node_name(n):
                errors.append({'node': n, 'error': 'existing_custom_node_conflict', 'scope': current})
            parent = n.get('parentActionKey')
            matches = []
            if len(existing) == 1 and 'id' in existing[0] and (existing[0].get('parentMenuId') != m['id'] or (not parent and existing[0].get('parentUiActionId') is not None)):
                errors.append({'node': n, 'error': 'existing_node_lineage_conflict', 'scope': current})
            if parent:
                matches = [a for a in virtual_actions if same(a) and a.get('kind') == 'TAB' and a.get('pagePath') == n['pagePath'] and a.get('actionKey') == parent and a.get('enabled')]
                if len(matches) != 1:
                    errors.append({'node': n, 'error': 'parent_tab_missing_or_ambiguous', 'scope': current})
                elif len(existing) == 1 and 'id' in existing[0] and existing[0].get('parentUiActionId') != matches[0].get('id'):
                    errors.append({'node': n, 'error': 'existing_node_lineage_conflict', 'scope': current})
            missing_permissions = []
            for req in n['requirements']:
                matches = [p for p in permissions if p.get('tenantId') == m.get('tenantId') and p.get('permissionCode') == req['permissionCode']]
                if len(matches) > 1 or any(not p.get('enabled') for p in matches):
                    errors.append({'node': n, 'error': 'permission_ambiguous_or_disabled', 'permissionCode': req['permissionCode'], 'scope': current})
                elif not matches:
                    if req['permissionCode'] not in codes:
                        errors.append({'node': n, 'error': 'unknown_code_action', 'permissionCode': req['permissionCode'], 'scope': current})
                    missing_permissions.append(req['permissionCode'])
            for ref in n['apis']:
                if ref.get('method') not in ('GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS') or not ref.get('uri', '').startswith('/') or '?' in ref['uri']:
                    raise ValueError('Canonical method/template required')
                if any(k in ref for k in ('level', 'tenantId', 'scope')):
                    raise ValueError('API scope override forbidden')
                matches = [a for a in endpoints if same(a) and a.get('method') == ref['method'] and a.get('uri') == ref['uri'] and a.get('enabled')]
                if len(matches) != 1:
                    errors.append({'node': n, 'error': 'endpoint_missing_or_ambiguous', 'api': ref, 'scope': current})
            resolved.append({'node': n, 'tenantId': m.get('tenantId'), 'existing': bool(existing), 'missingPermissions': missing_permissions})
            if not existing:
                virtual_actions.append({**n, 'tenantId': m.get('tenantId'), 'enabled': 1})
        gate.append({'owner': {'type': 'UI_ACTION', 'kind': n['kind'], 'level': n['level'], 'tenantId': n.get('tenantId'), 'pagePath': n['pagePath'], 'actionKey': n['actionKey']}, 'evidence': n['evidence'], 'apis': n['apis'], 'protocols': n.get('protocols', []), **({'noApiReason': n.get('noApiReason', 'Pure presentation grouping; child nodes own their calls')} if not n['apis'] else {})})
    return {'schemaVersion': 1, 'resolved': resolved, 'errors': errors, 'catalogue': {'schemaVersion': 1, 'owners': gate}}


def generate(manifests, catalogue, change_id):
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_-]{0,100}', change_id):
        raise ValueError('Canonical change ID required')
    nodes, codes = ordered_nodes(manifests), catalogue_codes(catalogue)
    checks, statements = [], []
    reason = lit(change_id)
    for n in nodes:
        page = page_pred(n)
        natural = node_pred(n)
        all_key = node_pred(n, include_kind=False)
        name = lit(node_name(n))
        checks += [f'SELECT IF(COUNT(*)=0,1,0) bad FROM menu m WHERE {page}', f'SELECT COUNT(*) bad FROM (SELECT m.tenant_id FROM menu m WHERE {page} GROUP BY m.tenant_id HAVING COUNT(*)<>1) duplicate_pages', f'SELECT COUNT(*) bad FROM menu m WHERE {page} AND ((SELECT COUNT(*) FROM ui_action u WHERE {all_key})>1 OR EXISTS(SELECT 1 FROM ui_action u WHERE {all_key} AND (u.enabled=0 OR BINARY u.presentation_kind<>BINARY {lit(n['kind'])} OR BINARY u.name<>BINARY {name})))']
        for ref in n['apis']:
            checks.append(f'SELECT COUNT(*) bad FROM menu m WHERE {page} AND (SELECT COUNT(*) FROM api_endpoint a WHERE {endpoint_predicate(ref, owner="m")})<>1')
        for req in n['requirements']:
            code = lit(req['permissionCode'])
            count = f'(SELECT COUNT(*) FROM permission p WHERE p.tenant_id <=> m.tenant_id AND BINARY p.permission_code=BINARY {code})'
            checks.append(f'SELECT COUNT(*) bad FROM menu m WHERE {page} AND ({count}>1 OR EXISTS(SELECT 1 FROM permission p WHERE p.tenant_id <=> m.tenant_id AND BINARY p.permission_code=BINARY {code} AND p.enabled=0)' + (')' if req['permissionCode'] in codes else f' OR {count}<>1)'))
            if req['permissionCode'] in codes:
                statements.append(f"INSERT INTO permission(tenant_id,permission_code,permission_name,module_code,action_code,permission_type,description,enabled,built_in_flag,created_at,updated_at) SELECT DISTINCT m.tenant_id,{code},{code},'presentation-catalogue',{lit(req['permissionCode'].split(':')[-1])},'BUTTON','Code-owned action definition only; no grant',1,0,NOW(),NOW() FROM menu m WHERE {page} AND NOT EXISTS(SELECT 1 FROM permission p WHERE p.tenant_id <=> m.tenant_id AND BINARY p.permission_code=BINARY {code})")
        parent = n.get('parentActionKey')
        parent_select = 'NULL'
        if parent:
            parent_condition = f"p.enabled=1 AND p.tenant_id <=> m.tenant_id AND BINARY p.resource_level=BINARY m.resource_level AND p.presentation_kind='TAB' AND BINARY p.page_path=BINARY {lit(n['pagePath'])} AND BINARY p.action_key=BINARY {lit(parent)}"
            # Parent rows inserted earlier in this changeset cannot be checked before changes.
            if not any(x['kind'] == 'TAB' and x['level'] == n['level'] and x.get('tenantId') == n.get('tenantId') and x['pagePath'] == n['pagePath'] and x['actionKey'] == parent for x in nodes):
                checks.append(f'SELECT COUNT(*) bad FROM menu m WHERE {page} AND (SELECT COUNT(*) FROM ui_action p WHERE {parent_condition})<>1')
            parent_select = f'(SELECT p.id FROM ui_action p WHERE {parent_condition})'
        statements.append(f"INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) SELECT 'MENU_CONFIG',m.tenant_id,m.resource_level,m.tenant_id,UUID(),1,{reason},NOW(),NOW() FROM menu m WHERE {page} AND ((m.resource_level='PLATFORM' AND m.tenant_id IS NULL) OR (m.resource_level='TENANT' AND m.tenant_id IS NOT NULL)) AND NOT EXISTS(SELECT 1 FROM ui_action u WHERE {all_key}) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason={reason},updated_at=NOW()")
        statements.append(f"INSERT INTO ui_action(tenant_id,resource_level,name,title,action_key,page_path,permission,required_permission_id,parent_menu_id,parent_ui_action_id,sort,enabled,presentation_kind,dependency_revision,dependency_declared,created_at,updated_at) SELECT m.tenant_id,m.resource_level,{name},{lit(n['title'])},{lit(n['actionKey'])},{lit(n['pagePath'])},'',NULL,m.id,{parent_select},0,1,{lit(n['kind'])},1,1,NOW(),NOW() FROM menu m WHERE {page} AND NOT EXISTS(SELECT 1 FROM ui_action u WHERE {all_key})")
        for index, req in enumerate(n['requirements']):
            statements.append(f"INSERT INTO ui_action_permission_requirement(tenant_id,ui_action_id,requirement_group,sort_order,permission_id,negated,created_at,updated_at) SELECT u.tenant_id,u.id,{req['group']},{index},p.id,{int(req['negated'])},NOW(),NOW() FROM menu m JOIN ui_action u ON {natural} AND u.name={name} JOIN permission p ON p.tenant_id <=> m.tenant_id AND BINARY p.permission_code=BINARY {lit(req['permissionCode'])} AND p.enabled=1 WHERE {page} AND NOT EXISTS(SELECT 1 FROM ui_action_permission_requirement r WHERE r.ui_action_id=u.id AND r.requirement_group={req['group']} AND r.sort_order={index} AND r.permission_id=p.id AND r.negated={int(req['negated'])})")
        for ref in n['apis']:
            statements.append(f'INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id) SELECT u.id,a.id FROM menu m JOIN ui_action u ON {natural} AND u.name={name} JOIN api_endpoint a ON {endpoint_predicate(ref, owner="m")} WHERE {page} AND NOT EXISTS(SELECT 1 FROM ui_action_api_dependency d WHERE d.ui_action_id=u.id AND d.api_endpoint_id=a.id)')
    check = 'SELECT COALESCE(SUM(bad),0) FROM (' + ' UNION ALL '.join(checks) + ') presentation_checks'
    return {'databaseChangeLog': [{'changeSet': {'id': change_id, 'author': 'tiny-platform', 'runInTransaction': True, 'preConditions': [{'onFail': 'HALT'}, {'onError': 'HALT'}, {'sqlCheck': {'expectedResult': '0', 'sql': check}}], 'changes': [{'sql': {'dbms': 'mysql', 'splitStatements': True, 'sql': ';\n'.join(statements) + ';'}}]}}]}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for name in ('menus', 'actions', 'endpoints', 'permissions', 'action-catalog', 'report'):
        p.add_argument('--' + name, required=True)
    p.add_argument('--nodes', action='append', required=True)
    p.add_argument('--generate')
    p.add_argument('--change-id', default='465-resource-presentation-catalogue')
    p.add_argument('--catalogue-output')
    a = p.parse_args()
    load = lambda path: json.loads(Path(path).read_text())
    manifests, catalogue = [load(x) for x in a.nodes], load(a.action_catalog)
    report = plan(manifests, load(a.menus), load(a.actions), load(a.endpoints), load(a.permissions), catalogue)
    Path(a.report).write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n')
    if a.catalogue_output:
        Path(a.catalogue_output).write_text(json.dumps(report['catalogue'], ensure_ascii=False, indent=2) + '\n')
    if a.generate:
        if report['errors']:
            p.error('Generation requires zero plan errors')
        Path(a.generate).write_text(json.dumps(generate(manifests, catalogue, a.change_id), ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'resolved': len(report['resolved']), 'errors': len(report['errors'])}))
    return int(bool(report['errors']))


if __name__ == '__main__':
    raise SystemExit(main())
