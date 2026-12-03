"""Exact execution-point projection of captured legacy ranges into native DSL.

ALL/READ is confined to an explicitly reviewed READ consumer and actual registered
attributes. Missing tuples do not imply unrestricted: SELF needs a proven stable
object-owner mapping. No organization membership is used as an authority anchor.
"""
import re
from authority_snapshot import digest
from source_condition_inventory import assess

READ_VERBS = frozenset(('read', 'list', 'view', 'options', 'baseline-read', 'baseline-list', 'baseline-diff'))


def read_action(action):
    return isinstance(action, str) and action.split(':')[-1] in READ_VERBS


def validate_native(predicate, attributes, depth=1, nodes=None):
    """Same finite wire DSL/type/budget contract; actual Java codec/schema validates again."""
    if nodes is None:
        nodes = [0]
    nodes[0] += 1
    if depth > 24 or nodes[0] > 512 or not isinstance(predicate, dict):
        raise ValueError('Native source predicate shape/budget invalid')
    kind = predicate.get('kind')
    def attribute(value):
        if not isinstance(value, dict) or set(value) != {'namespace', 'name'}:
            raise ValueError('Explicit registered attribute required')
        key = value['namespace'] + '.' + value['name']
        if key not in attributes:
            raise ValueError('Unregistered native source attribute')
        return attributes[key]
    def typed(value):
        if not isinstance(value, dict) or set(value) != {'kind', 'value'}:
            raise ValueError('Explicit native typed value required')
        k, v = value['kind'], value['value']
        if k == 'text' and isinstance(v, str) and v and v == v.strip(): return 'TEXT'
        if k == 'flag' and type(v) is bool: return 'FLAG'
        if k == 'integer' and isinstance(v, str) and re.fullmatch('0|-?[1-9][0-9]{0,18}', v) and -9223372036854775808 <= int(v) <= 9223372036854775807: return 'INTEGER'
        raise ValueError('Native value type invalid')
    if kind == 'constant':
        if set(predicate) != {'kind', 'value'} or type(predicate['value']) is not bool:
            raise ValueError('Explicit boolean constant required')
    elif kind == 'equal':
        if set(predicate) != {'kind', 'attribute', 'expected'} or attribute(predicate['attribute']) != typed(predicate['expected']):
            raise ValueError('Native equality type mismatch')
    elif kind == 'same':
        if set(predicate) != {'kind', 'left', 'right'} or attribute(predicate['left']) != attribute(predicate['right']):
            raise ValueError('Native object-owner type mismatch')
    elif kind in ('all', 'any'):
        if set(predicate) != {'kind', 'conditions'} or not isinstance(predicate['conditions'], list) or not predicate['conditions']:
            raise ValueError('Empty composite predicate forbidden')
        for child in predicate['conditions']:
            validate_native(child, attributes, depth + 1, nodes)
    elif kind == 'not':
        if set(predicate) != {'kind', 'condition'}:
            raise ValueError('Invalid native negation')
        validate_native(predicate['condition'], attributes, depth + 1, nodes)
    else:
        # Comparison predicates require the actual Java DSL/schema validator;
        # this initial converter intentionally supports no guessed range/operator.
        raise ValueError('Unsupported forward source projection kind')


def project(snapshot, catalog, schema_catalog, specs):
    if (schema_catalog.get('schemaVersion') != 1
            or schema_catalog.get('evidenceLevel') != 'ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS'):
        raise ValueError('Actual application schema catalog required')
    registered = {o['action']: o['resource'] for o in catalog['operations']}
    schemas = {o['action']: o for o in schema_catalog['operations']}
    if (len(registered) != len(catalog['operations']) or len(schemas) != len(schema_catalog['operations'])
            or set(registered) != set(schemas)):
        raise ValueError('Duplicate or incomplete actual application catalog')
    for action, operation in schemas.items():
        attrs = operation.get('attributes', [])
        keys = [(a['namespace'], a['name']) for a in attrs]
        if operation['resource'] != registered[action] or len(set(keys)) != len(keys):
            raise ValueError('Actual action/resource or attribute schema drift')
    inventory = assess(snapshot)
    originals = {c['sourceCondition']['id']: c['sourceCondition'] for c in inventory['conditions']}
    edges = {e['id']: e for e in snapshot['relations']['role_permission']}
    result, seen = [], set()
    for spec in specs:
        required = {'sourceRelationId', 'targetAction', 'targetAccess', 'module', 'accessType',
                    'conditionId', 'consumerEvidence', 'semanticEvidence', 'selfResourceAttribute'}
        if set(spec) != required:
            raise ValueError('Complete execution/source projection review required')
        edge = edges.get(spec['sourceRelationId'])
        action = spec['targetAction']
        key = spec['sourceRelationId'], action
        if edge is None or action not in registered or key in seen:
            raise ValueError('Unavailable or duplicate source/action projection')
        seen.add(key)
        access = spec['targetAccess']
        if access not in ('READ', 'WRITE') or (access == 'READ') != read_action(action):
            raise ValueError('Target semantic access cannot disguise a write as READ')
        for field in ('consumerEvidence', 'semanticEvidence'):
            if not isinstance(spec[field], str) or not spec[field].strip():
                raise ValueError('Actual consumer and semantic evidence required')
        binding = {k: spec[k] for k in ('module', 'accessType', 'conditionId', 'consumerEvidence')}
        condition_id = spec['conditionId']
        if condition_id is not None:
            original = originals.get(condition_id)
            if original is None or original['role_id'] != edge['role_id'] or original['tenant_id'] != edge['tenant_id']:
                raise ValueError('Cross-source legacy predicate')
            if original['module'] != spec['module'] or original['access_type'] != spec['accessType']:
                raise ValueError('Original range belongs to another module/access tuple')
            if spec['accessType'] != access:
                raise ValueError('Legacy ALL/READ cannot authorize target WRITE')
            range_type = original['scope_type']
        elif spec['accessType'] == 'NO_DATA_SCOPE_CONSUMER':
            range_type = 'NO_DATA_SCOPE_CONSUMER'
        elif spec['accessType'] == access:
            range_type = 'SELF'
        else:
            raise ValueError('Missing original range is not an unrestricted grant')
        operation = schemas.get(action)
        if operation is None or operation['resource'] != registered[action]:
            raise ValueError('Actual action/resource schema drift')
        attrs = {a['namespace'] + '.' + a['name']: a['type'] for a in operation['attributes']}
        if range_type in ('ALL', 'TENANT', 'NO_DATA_SCOPE_CONSUMER'):
            predicate = {'kind': 'constant', 'value': True}
            if spec['selfResourceAttribute'] is not None:
                raise ValueError('Unneeded SELF evidence on unrestricted exact consumer')
        elif range_type == 'SELF':
            field = spec['selfResourceAttribute']
            if not isinstance(field, str) or not field:
                raise ValueError('SELF needs exact stable native object-owner evidence')
            predicate = {'kind': 'same', 'left': {'namespace': 'RESOURCE', 'name': field},
                         'right': {'namespace': 'SUBJECT', 'name': 'id'}}
        else:
            raise ValueError('Organization/CUSTOM range requires separate proven native projection')
        validate_native(predicate, attrs)
        result.append({'sourceRelationId': edge['id'], 'targetAction': action,
                       'legacyExecutionBinding': binding, 'nativeCondition': predicate,
                       'evidence': spec['semanticEvidence'] + '; actual schema ' + digest(operation)})
    return result
