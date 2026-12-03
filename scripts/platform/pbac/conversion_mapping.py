"""Explicit offline action mapping gate; never applies grants or proves policy equivalence.

Every persisted role/permission edge must have an explicit mapping. Wildcards may
only map to a frozen finite operation list. Snapshot, operation catalog and mapping
are digest-bound; unavailable or retired entries block conversion rather than drop
an existing authorization. Output contains IDs and must remain a restricted file.
"""
import argparse
import json
from pathlib import Path
import re

from authority_snapshot import compare, digest
from restricted_evidence import write_evidence

ACTION = re.compile(r'[a-z][a-z0-9-]*(:[a-z][a-z0-9-]*){2,3}')


def plan(snapshot, catalog, mapping):
    compare(snapshot, snapshot)
    if set(catalog) != {'schemaVersion', 'operations'} or catalog['schemaVersion'] != 1:
        raise ValueError('Unsupported operation catalog')
    operations = {}
    for operation in catalog['operations']:
        if set(operation) != {'action', 'resource'} or not ACTION.fullmatch(operation['action']):
            raise ValueError('Invalid target operation')
        if not isinstance(operation['resource'], str) or not operation['resource'].strip():
            raise ValueError('Missing target resource')
        if operation['action'] in operations:
            raise ValueError('Duplicate target operation')
        operations[operation['action']] = operation['resource']
    if set(mapping) != {'schemaVersion', 'environment', 'database', 'sourceSha256', 'catalogSha256', 'entries'} or mapping['schemaVersion'] != 1:
        raise ValueError('Unsupported mapping schema')
    for key in ('environment', 'database'):
        if not isinstance(snapshot.get(key), str) or not snapshot[key] or mapping[key] != snapshot[key]:
            raise ValueError('Mapping environment/database mismatch')
    if mapping['sourceSha256'] != snapshot['sourceSha256'] or mapping['catalogSha256'] != digest(catalog):
        raise ValueError('Mapping is not bound to this snapshot and operation catalog')
    relations = snapshot['relations']
    permissions = {p['id']: p for p in relations['permission']}
    roles = {r['id']: r for r in relations['role']}
    mapped = {}
    for entry in mapping['entries']:
        if set(entry) != {'permissionId', 'sourceAction', 'targetActions', 'evidence'}:
            raise ValueError('Invalid mapping entry')
        identity = entry['permissionId']
        if type(identity) is not int or identity not in permissions or identity in mapped:
            raise ValueError('Unknown or duplicate source permission')
        if entry['sourceAction'] != permissions[identity]['permission_code']:
            raise ValueError('Source action changed')
        targets = entry['targetActions']
        if not isinstance(targets, list) or not targets or len(targets) != len(set(targets)):
            raise ValueError('A finite nonempty unique target list is required')
        if any(target not in operations for target in targets):
            raise ValueError('Unregistered target action')
        if not isinstance(entry['evidence'], str) or not entry['evidence'].strip():
            raise ValueError('Explicit semantic mapping evidence is required')
        mapped[identity] = entry
    edges, missing = [], set()
    for edge in relations['role_permission']:
        permission, role = permissions.get(edge['permission_id']), roles.get(edge['role_id'])
        if permission is None or role is None:
            raise ValueError('Dangling persisted authority edge')
        if not (edge['tenant_id'] == role['tenant_id'] == permission['tenant_id']):
            raise ValueError('Cross-scope persisted authority edge')
        source = mapped.get(permission['id'])
        if source is None:
            missing.add(permission['id'])
            continue
        edges.append({'sourceRelationId': edge['id'], 'sourcePermissionId': permission['id'],
                      'roleId': role['id'], 'tenantId': role['tenant_id'],
                      'sourceEnabled': permission['enabled'], 'roleEnabled': role['enabled'],
                      'targets': [{'action': action, 'resource': operations[action]}
                                  for action in sorted(source['targetActions'])]})
    # Preserve relation identity and validity evidence without interpreting it as a grant.
    # Data conditions, hierarchy, identity state and queued-work conversion are separate gates.
    return {'schemaVersion': 1, 'evidenceLevel': 'EXPLICIT_ACTION_MAPPING_ONLY',
            'environment': snapshot['environment'], 'database': snapshot['database'],
            'sourceSha256': snapshot['sourceSha256'], 'catalogSha256': digest(catalog),
            'mappingSha256': digest(mapping), 'mappedEdges': edges,
            'missingPermissionIds': sorted(missing), 'actionMappingComplete': not missing,
            'remainingGates': ['semantic-equivalence', 'data-condition-conversion',
                               'source-and-validity-preservation', 'all-entry-pep-coverage',
                               'identity-security-state', 'queued-work', 'write-freeze',
                               'restore-validation'],
            'cutoverReady': False}


def draft_mapping(snapshot, catalog, rule_document):
    """Expand reviewed exact source codes to persisted IDs; never infer or apply grants."""
    if set(rule_document) != {'schemaVersion', 'rules'} or rule_document['schemaVersion'] != 1:
        raise ValueError('Unsupported mapping rules')
    rules = {}
    for rule in rule_document['rules']:
        if set(rule) not in ({'sourceAction', 'targetActions', 'evidence'},
                             {'sourceAction', 'sourceScope', 'targetActions', 'evidence'}):
            raise ValueError('Invalid exact action rule')
        source = rule['sourceAction']
        scope = rule.get('sourceScope', 'ALL')
        if scope not in ('ALL', 'PLATFORM', 'TENANT'):
            raise ValueError('Explicit source owner scope required')
        if not isinstance(source, str) or not source or (source, scope) in rules:
            raise ValueError('Duplicate or missing source action')
        if any(code == source and (scope == 'ALL' or owner == 'ALL') for code, owner in rules):
            raise ValueError('Overlapping source scope rules')
        targets = rule['targetActions']
        if not isinstance(targets, list) or not targets or any(not isinstance(target, str) for target in targets):
            raise ValueError('Explicit target actions required')
        if len(set(targets)) != len(targets) or any(target not in {op['action'] for op in catalog['operations']} for target in targets):
            raise ValueError('Unregistered or duplicate target actions')
        if not isinstance(rule['evidence'], str) or not rule['evidence'].strip():
            raise ValueError('Reviewed semantic evidence required')
        rules[source, scope] = rule
    referenced = {edge['permission_id'] for edge in snapshot['relations']['role_permission']}
    entries = []
    for permission in snapshot['relations']['permission']:
        source = permission['permission_code']
        scope = 'PLATFORM' if permission['tenant_id'] is None else 'TENANT'
        rule = rules.get((source, scope), rules.get((source, 'ALL')))
        if permission['id'] in referenced and rule is not None:
            entries.append({'permissionId': permission['id'], **{
                key: rule[key] for key in ('sourceAction', 'targetActions', 'evidence')}})
    result = {'schemaVersion': 1, 'environment': snapshot['environment'], 'database': snapshot['database'],
              'sourceSha256': snapshot['sourceSha256'], 'catalogSha256': digest(catalog), 'entries': entries}
    plan(snapshot, catalog, result)  # Validate scope, hashes and all references before emitting a draft.
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('snapshot', 'catalog', 'mapping', 'output'):
        parser.add_argument('--' + name, required=True, type=Path)
    args = parser.parse_args()
    result = plan(*(json.loads(getattr(args, name).read_text()) for name in ('snapshot', 'catalog', 'mapping')))
    write_evidence(args.output, result)
    print(json.dumps({'actionMappingComplete': result['actionMappingComplete'],
                      'mappedEdgeCount': len(result['mappedEdges']),
                      'missingPermissionCount': len(result['missingPermissionIds']),
                      'cutoverReady': False}))
    return 0 if result['actionMappingComplete'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
