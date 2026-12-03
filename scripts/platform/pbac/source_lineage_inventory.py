"""Offline source lineage evidence. Never creates grants or infers current authority.

Trace each assignment separately, retaining its validity/status, each inheritance
path and the role-permission edge. Conditions stay attached to the effective role.
Unsupported principal/scope kinds remain explicit gaps, including inactive sources.
"""
from authority_snapshot import compare
from source_condition_inventory import assess, identity

MAX_DEPTH = 32
MAX_PATHS = 10000


def assess_lineage(snapshot):
    compare(snapshot, snapshot)
    conditions = assess(snapshot)  # Validate condition/permission ownership before tracing.
    relations = snapshot['relations']
    roles = {row['id']: row for row in relations['role']}
    if any(role['tenant_id'] is not None and not identity(role['tenant_id']) for role in roles.values()):
        raise ValueError('Invalid role owner identity')
    memberships = {}
    for member in relations['tenant_user']:
        if not identity(member['tenant_id']) or not identity(member['user_id']):
            raise ValueError('Invalid membership owner or subject identity')
        key = (member['tenant_id'], member['user_id'])
        if key in memberships:
            raise ValueError('Ambiguous tenant membership source')
        memberships[key] = member
    edges = {}
    for row in relations['role_hierarchy']:
        if not identity(row['child_role_id']) or not identity(row['parent_role_id']) or (
                row['tenant_id'] is not None and not identity(row['tenant_id'])):
            raise ValueError('Invalid role hierarchy reference')
        child, parent = roles.get(row['child_role_id']), roles.get(row['parent_role_id'])
        if child is None or parent is None or not (
                row['tenant_id'] == child['tenant_id'] == parent['tenant_id']
                and child['role_level'] == parent['role_level']):
            raise ValueError('Dangling or cross-scope role hierarchy')
        edges.setdefault(child['id'], []).append(row)
    # Validate even unused/disabled role subgraphs; activation must not reveal a
    # hidden cycle. Iterative traversal avoids recursion on malformed input.
    colour, heights = {}, {}
    for root in roles:
        if colour.get(root) == 2:
            continue
        stack = [(root, False)]
        while stack:
            role_id, leaving = stack.pop()
            if leaving:
                heights[role_id] = max((heights[e['parent_role_id']] + 1
                                       for e in edges.get(role_id, [])), default=0)
                if heights[role_id] > MAX_DEPTH:
                    raise ValueError('Role hierarchy exceeds conversion depth budget')
                colour[role_id] = 2
                continue
            if colour.get(role_id) == 1:
                raise ValueError('Cyclic source role hierarchy')
            if colour.get(role_id) == 2:
                continue
            colour[role_id] = 1
            stack.append((role_id, True))
            for edge in edges.get(role_id, []):
                stack.append((edge['parent_role_id'], False))
    by_role = {}
    for edge in conditions['authorityEdges']:
        by_role.setdefault(edge['roleId'], []).append(edge)
    sources, unresolved, membership_gaps = [], [], []
    referenced_memberships = set()
    total_paths = 0
    for assignment in relations['role_assignment']:
        if not identity(assignment['role_id']) or assignment['role_id'] not in roles:
            raise ValueError('Dangling assignment role')
        role = roles[assignment['role_id']]
        if assignment['tenant_id'] != role['tenant_id'] or (
                assignment['tenant_id'] is not None and not identity(assignment['tenant_id'])):
            raise ValueError('Cross-scope assignment role')
        if not identity(assignment['principal_id']):
            raise ValueError('Invalid assignment principal identity')
        scope = assignment['scope_type']
        supported = assignment['principal_type'] == 'USER' and (
            scope == 'TENANT' and identity(assignment['tenant_id']) and identity(assignment['scope_id'])
            and assignment['scope_id'] == assignment['tenant_id'] and role['role_level'] == 'TENANT'
            or scope == 'PLATFORM' and assignment['tenant_id'] is None
            and assignment['scope_id'] is None and role['role_level'] == 'PLATFORM')
        if not supported:
            unresolved.append({'assignment': dict(assignment), 'reason': 'REQUIRES_EXPLICIT_SOURCE_RESOLVER'})
            continue
        member = None
        if scope == 'TENANT':
            member = memberships.get((assignment['tenant_id'], assignment['principal_id']))
            if member is None:
                membership_gaps.append({'assignmentId': assignment['id'], 'reason': 'MEMBERSHIP_MISSING'})
            else:
                referenced_memberships.add(member['id'])
        paths = []
        stack = [(role['id'], [])]
        while stack:
            role_id, path = stack.pop()
            total_paths += 1
            if total_paths > MAX_PATHS:
                raise ValueError('Source lineage expansion exceeds conversion budget')
            paths.append({'effectiveRole': dict(roles[role_id]), 'hierarchyRelationIds': path,
                          'authorityEdges': by_role.get(role_id, [])})
            for edge in sorted(edges.get(role_id, []), key=lambda row: row['id'], reverse=True):
                stack.append((edge['parent_role_id'], path + [edge['id']]))
        sources.append({'assignment': dict(assignment), 'membership': None if member is None else dict(member),
                        'membershipRequirement': 'TENANT_MEMBERSHIP' if scope == 'TENANT' else 'NOT_APPLICABLE',
                        'paths': paths})
    return {'schemaVersion': 1, 'evidenceLevel': 'SOURCE_LINEAGE_INVENTORY_ONLY',
            'sourceSha256': snapshot['sourceSha256'], 'environment': snapshot.get('environment'),
            'database': snapshot.get('database'), 'sources': sources, 'unresolvedSources': unresolved,
            'membershipGaps': membership_gaps,
            'unreferencedMemberships': [dict(member) for member in relations['tenant_user']
                                       if member['id'] not in referenced_memberships],
            'sourceResolutionComplete': False, 'cutoverReady': False,
            'remainingGates': ['current-identity-and-membership', 'validity-timezone-and-freeze',
                               'source-condition-equivalence', 'unsupported-source-resolvers']}
