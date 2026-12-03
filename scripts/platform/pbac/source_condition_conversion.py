"""Digest-bound, independently reviewed native grant conditions; never infer ALL or SELF.

This creates a restricted conversion plan, not runtime compatibility, SQL or a proof
of semantic equivalence. Runtime must validate the exact policy DSL and registered
attributes. Every output condition remains attached to one original edge + action.
"""
import json
from authority_snapshot import digest
from conversion_mapping import plan as action_plan
from source_condition_inventory import assess


def plan(snapshot, catalog, mapping, review):
    actions = action_plan(snapshot, catalog, mapping)
    inventory = assess(snapshot)
    required = {'schemaVersion', 'environment', 'database', 'sourceSha256',
                'catalogSha256', 'mappingSha256', 'conditionEvidenceSha256', 'entries'}
    if set(review) != required or review['schemaVersion'] != 1:
        raise ValueError('Unsupported native source-condition review')
    for key in ('environment', 'database', 'sourceSha256'):
        if review[key] != snapshot[key]:
            raise ValueError('Native source-condition review scope changed')
    if review['catalogSha256'] != digest(catalog) or review['mappingSha256'] != digest(mapping):
        raise ValueError('Native source-condition review is not bound to this operation mapping')
    if review['conditionEvidenceSha256'] != inventory['conditionEvidenceSha256']:
        raise ValueError('Legacy source-condition evidence changed')
    edges = {row['id']: row for row in snapshot['relations']['role_permission']}
    conditions = {item['sourceCondition']['id']: item for item in inventory['conditions']}
    mapped = {entry['permissionId']: entry for entry in mapping['entries']}
    registered = {operation['action']: operation['resource'] for operation in catalog['operations']}
    accepted = {}
    for entry in review['entries']:
        if set(entry) != {'sourceRelationId', 'targetAction', 'legacyExecutionBinding',
                          'nativeCondition', 'evidence'}:
            raise ValueError('Incomplete independently associated native condition')
        if type(entry['sourceRelationId']) is not int or entry['sourceRelationId'] <= 0:
            raise ValueError('Canonical source relation ID required')
        edge = edges.get(entry['sourceRelationId'])
        if edge is None or edge['permission_id'] not in mapped:
            raise ValueError('Condition references unavailable mapped authority edge')
        action = entry['targetAction']
        if action not in mapped[edge['permission_id']]['targetActions']:
            raise ValueError('Native condition cannot add an action')
        key = (edge['id'], action)
        if key in accepted:
            raise ValueError('Duplicate source/action condition')
        binding = entry['legacyExecutionBinding']
        if set(binding) != {'module', 'accessType', 'conditionId', 'consumerEvidence'}:
            raise ValueError('Exact legacy execution-point binding required')
        if not isinstance(binding['consumerEvidence'], str) or not binding['consumerEvidence'].strip():
            raise ValueError('Actual legacy consumer evidence required')
        condition_id = binding['conditionId']
        if condition_id is not None:
            if type(condition_id) is not int or condition_id <= 0:
                raise ValueError('Canonical source condition ID required')
            condition = conditions.get(condition_id)
            if condition is None:
                raise ValueError('Unknown legacy source condition')
            original = condition['sourceCondition']
            if original['role_id'] != edge['role_id'] or original['tenant_id'] != edge['tenant_id']:
                raise ValueError('Cross-source or cross-scope condition association')
            if original['module'] != binding['module'] or original['access_type'] != binding['accessType']:
                raise ValueError('Legacy ALL/READ cannot become another access or module')
        elif binding['accessType'] not in ('READ', 'WRITE', 'NO_DATA_SCOPE_CONSUMER'):
            raise ValueError('Missing-rule behavior requires reviewed actual consumer')
        if not isinstance(entry['evidence'], str) or not entry['evidence'].strip():
            raise ValueError('Explicit non-expansion semantic evidence required')
        predicate = entry['nativeCondition']
        if not isinstance(predicate, dict) or not isinstance(predicate.get('kind'), str):
            raise ValueError('Explicit typed policy condition required')
        encoded = json.dumps(predicate, sort_keys=True, separators=(',', ':'), ensure_ascii=False)
        if len(encoded.encode()) > 65536:
            raise ValueError('Native condition exceeds runtime source budget')
        accepted[key] = {'sourceRelationId': edge['id'], 'sourceRoleId': edge['role_id'],
                         'sourcePermissionId': edge['permission_id'], 'tenantId': edge['tenant_id'],
                         'targetAction': action, 'targetResource': registered[action],
                         'conditionDocument': encoded, 'legacyExecutionBinding': dict(binding),
                         'evidence': entry['evidence']}
    needed = {(edge['id'], action) for edge in edges.values() if edge['permission_id'] in mapped
              for action in mapped[edge['permission_id']]['targetActions']}
    missing = sorted(needed - set(accepted))
    return {'schemaVersion': 1, 'environment': snapshot['environment'], 'database': snapshot['database'],
            'sourceSha256': snapshot['sourceSha256'], 'catalogSha256': digest(catalog),
            'mappingSha256': digest(mapping), 'conditionEvidenceSha256': inventory['conditionEvidenceSha256'],
            'nativeGrantConditions': [accepted[key] for key in sorted(accepted)],
            'missingSourceActionConditions': [{'sourceRelationId': edge, 'targetAction': action}
                                              for edge, action in missing],
            'actionMappingComplete': actions['actionMappingComplete'],
            'sourceConditionBindingsComplete': not missing and actions['actionMappingComplete'],
            'dataConditionConversionComplete': False, 'cutoverReady': False,
            'remainingGates': ['registered-runtime-DSL-validation', 'semantic-equivalence',
                               'locked-current-source-reconciliation', 'atomic-conversion']}


def main():
    import argparse
    from pathlib import Path
    from restricted_evidence import write_evidence
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('snapshot', 'catalog', 'mapping', 'review', 'output'):
        parser.add_argument('--' + name, required=True, type=Path)
    args = parser.parse_args()
    mapping = json.loads(args.mapping.read_text())
    if set(mapping) == {'schemaVersion', 'evidenceLevel', 'mapping', 'assessment', 'sourceConditions', 'sourceLineage', 'cutoverReady'}:
        mapping = mapping['mapping']
    result = plan(json.loads(args.snapshot.read_text()), json.loads(args.catalog.read_text()), mapping,
                  json.loads(args.review.read_text()))
    write_evidence(args.output, result)
    print(json.dumps({'output': str(args.output.absolute()),
                      'nativeConditionCount': len(result['nativeGrantConditions']),
                      'missingSourceActionConditionCount': len(result['missingSourceActionConditions']),
                      'sourceConditionBindingsComplete': result['sourceConditionBindingsComplete'],
                      'dataConditionConversionComplete': False, 'cutoverReady': False}))
    return 0 if result['sourceConditionBindingsComplete'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
