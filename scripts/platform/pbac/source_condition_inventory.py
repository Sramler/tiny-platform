"""Restricted offline source-condition inventory; never synthesizes an ALLOW predicate.

Legacy ranges belong to a role/module/access tuple, not a permission-code prefix.
Keep those tuples separate until reviewed execution-point bindings and trusted object
facts can prove a conversion. In particular ALL/READ never implies ALL/WRITE, and a
role without a row does not imply an unconditional grant (legacy fallback was SELF).
"""
from authority_snapshot import compare, digest


def identity(value):
    return type(value) is int and 0 < value <= 9223372036854775807


def assess(snapshot):
    compare(snapshot, snapshot)
    relations = snapshot['relations']
    roles = {row['id']: row for row in relations['role']}
    scopes = {}
    tuples = set()
    for row in relations['role_data_scope']:
        if not identity(row['role_id']) or (row['tenant_id'] is not None and not identity(row['tenant_id'])):
            raise ValueError('Invalid data condition owner identity')
        role = roles.get(row['role_id'])
        if role is None or row['tenant_id'] != role['tenant_id']:
            raise ValueError('Dangling or cross-scope data condition')
        if not isinstance(row['module'], str) or not row['module'].strip():
            raise ValueError('Missing data condition module')
        if row['access_type'] not in ('READ', 'WRITE') or row['scope_type'] not in (
                'ALL', 'TENANT', 'SELF', 'ORG', 'ORG_AND_CHILD', 'DEPT', 'DEPT_AND_CHILD', 'CUSTOM'):
            raise ValueError('Unsupported legacy data condition')
        key = (row['tenant_id'], row['role_id'], row['module'], row['access_type'])
        if key in tuples:
            raise ValueError('Ambiguous duplicate data condition')
        tuples.add(key)
        scopes[row['id']] = {'sourceCondition': dict(row), 'items': [],
                            'conversionStatus': 'REQUIRES_REVIEWED_OPERATION_BINDING'}
    for item in relations['role_data_scope_item']:
        if not identity(item['role_data_scope_id']):
            raise ValueError('Invalid data condition reference')
        condition = scopes.get(item['role_data_scope_id'])
        if condition is None:
            raise ValueError('Dangling data condition item')
        # Non-CUSTOM items are retained too: an ignored historical row is not consent
        # to discard it. Target IDs are evidence, never trusted Workforce facts.
        if not isinstance(item['target_type'], str) or not item['target_type'].strip():
            raise ValueError('Missing data condition target type')
        if not identity(item['target_id']):
            raise ValueError('Invalid data condition target identity')
        condition['items'].append(dict(item))
    conditions = sorted(scopes.values(), key=lambda item: item['sourceCondition']['id'])
    for condition in conditions:
        condition['items'].sort(key=lambda item: item['id'])
    edges = []
    permissions = {row['id']: row for row in relations['permission']}
    by_role = {}
    for row in relations['role_data_scope']:
        by_role.setdefault(row['role_id'], []).append(row['id'])
    for edge in relations['role_permission']:
        if not identity(edge['role_id']) or not identity(edge['permission_id']):
            raise ValueError('Invalid persisted authority reference')
        role = roles.get(edge['role_id'])
        permission = permissions.get(edge['permission_id'])
        if role is None or permission is None or not (
                edge['tenant_id'] == role['tenant_id'] == permission['tenant_id']):
            raise ValueError('Dangling or cross-scope persisted authority edge')
        edges.append({'sourceRelationId': edge['id'], 'roleId': role['id'],
                      'sourcePermissionId': permission['id'], 'tenantId': edge['tenant_id'],
                      'candidateConditionIds': sorted(by_role.get(role['id'], [])),
                      'conversionStatus': 'REQUIRES_REVIEWED_OPERATION_BINDING'})
    return {'schemaVersion': 1, 'evidenceLevel': 'SOURCE_CONDITION_INVENTORY_ONLY',
            'sourceSha256': snapshot['sourceSha256'], 'environment': snapshot.get('environment'),
            'database': snapshot.get('database'), 'conditions': conditions,
            'authorityEdges': sorted(edges, key=lambda edge: edge['sourceRelationId']),
            'conditionEvidenceSha256': digest({table: relations[table] for table in
                ('role_data_scope', 'role_data_scope_item')}),
            'missingRuleSemantics': 'REVIEW_LEGACY_SELF_AT_EACH_EXECUTION_POINT',
            'dataConditionConversionComplete': False, 'cutoverReady': False}
