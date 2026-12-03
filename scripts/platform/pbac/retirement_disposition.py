"""Explicit source retirement plan, separate from action mapping and ALLOW conversion.

An independently reviewed retirement may describe real removed capabilities only.
This module never removes grants or pretends a retirement is a mapped operation.
Atomic source receipts and current-state/non-expansion reconciliation remain required.
"""
from authority_snapshot import digest, compare


def plan(snapshot, review):
    compare(snapshot, snapshot)
    required = {'schemaVersion', 'environment', 'database', 'sourceSha256', 'entries'}
    if set(review) != required or review['schemaVersion'] != 1:
        raise ValueError('Unsupported retirement disposition')
    for key in ('environment', 'database', 'sourceSha256'):
        if review[key] != snapshot[key]:
            raise ValueError('Retirement source binding changed')
    permissions = {item['id']: item for item in snapshot['relations']['permission']}
    relations = snapshot['relations']['role_permission']
    accepted = []
    seen = set()
    for entry in review['entries']:
        if set(entry) != {'permissionId', 'sourceAction', 'sourceScope', 'sourceRelationIds',
                          'reason', 'codeEvidenceSha256', 'runtimeEvidenceSha256', 'targetAllowActions'}:
            raise ValueError('Complete explicit retirement evidence required')
        identity = entry['permissionId']
        if type(identity) is not int or identity <= 0 or identity in seen or identity not in permissions:
            raise ValueError('Unknown or duplicate retired permission')
        seen.add(identity)
        permission = permissions[identity]
        scope = {'type': 'PLATFORM' if permission['tenant_id'] is None else 'TENANT',
                 'tenantId': permission['tenant_id']}
        if entry['sourceScope'] != scope or entry['sourceAction'] != permission['permission_code']:
            raise ValueError('Retirement cannot change source scope or capability')
        edges = [item for item in relations if item['permission_id'] == identity]
        expected = sorted(item['id'] for item in edges)
        ids = entry['sourceRelationIds']
        if not isinstance(ids, list) or any(type(item) is not int or item <= 0 for item in ids) or sorted(ids) != expected:
            raise ValueError('Retirement must preserve every exact source relation')
        if any(item['tenant_id'] != permission['tenant_id'] for item in edges):
            raise ValueError('Cross-scope retired source relation')
        if entry['targetAllowActions'] != []:
            raise ValueError('Retirement must not create replacement ALLOW authority')
        if not isinstance(entry['reason'], str) or not entry['reason'].strip():
            raise ValueError('Explicit real capability retirement reason required')
        for key in ('codeEvidenceSha256', 'runtimeEvidenceSha256'):
            value = entry[key]
            if not isinstance(value, str) or len(value) != 64 or any(c not in '0123456789abcdef' for c in value):
                raise ValueError('Code and actual runtime retirement evidence hashes required')
        accepted.append({'permissionId': identity, 'sourceAction': entry['sourceAction'],
                         'sourceScope': scope, 'sourceRelationIds': expected,
                         'originalRelationsSha256': digest(edges), 'targetAllowActions': [],
                         'reason': entry['reason'], 'codeEvidenceSha256': entry['codeEvidenceSha256'],
                         'runtimeEvidenceSha256': entry['runtimeEvidenceSha256'],
                         'executionStatus': 'REQUIRES_ATOMIC_SOURCE_RETIREMENT_RECEIPT'})
    return {'schemaVersion': 1, 'environment': snapshot['environment'], 'database': snapshot['database'],
            'sourceSha256': snapshot['sourceSha256'], 'reviewSha256': digest(review),
            'retiredPermissionCount': len(accepted), 'retiredRelationCount': sum(len(e['sourceRelationIds']) for e in accepted),
            'dispositions': sorted(accepted, key=lambda e: e['permissionId']),
            'actionMappingComplete': False, 'retirementExecutionComplete': False, 'cutoverReady': False,
            'remainingGates': ['current-locked-source-comparison', 'atomic-retirement-audit-receipt',
                               'no-replacement-allow-reconciliation', 'actual-runtime-capability-retirement']}


def reconcile(before, after, disposition_plan):
    """Verify exact retirement-only source diff; no new edge, scope or other mutations.

This is post-state evidence, not evidence that DML and the audit receipt were atomic.
The caller must separately validate the actual DB command receipt and write freeze.
"""
    compare(before, after)
    if disposition_plan['sourceSha256'] != before['sourceSha256'] or any(
            disposition_plan[key] != before[key] for key in ('environment', 'database')):
        raise ValueError('Retirement plan does not match original source')
    ids = {item['permissionId'] for item in disposition_plan['dispositions']}
    edge_ids = {identity for item in disposition_plan['dispositions'] for identity in item['sourceRelationIds']}
    for item in disposition_plan['dispositions']:
        edges = [edge for edge in before['relations']['role_permission'] if edge['permission_id'] == item['permissionId']]
        if digest(edges) != item['originalRelationsSha256'] or item['targetAllowActions'] != []:
            raise ValueError('Retirement plan original evidence changed')
    expected = {table: [dict(row) for row in rows] for table, rows in before['relations'].items()}
    expected['role_permission'] = [row for row in expected['role_permission'] if row['id'] not in edge_ids]
    for row in expected['permission']:
        if row['id'] in ids:
            row['enabled'] = False
    if digest(expected) != after['sourceSha256']:
        raise ValueError('Retirement changed more than explicit disabled capabilities and removed source edges')
    return {'retirementPostStateMatches': True, 'originalSourceSha256': before['sourceSha256'],
            'postSourceSha256': after['sourceSha256'], 'dispositionPlanSha256': digest(disposition_plan),
            'removedRelationCount': len(edge_ids), 'disabledPermissionCount': len(ids),
            'newAllowRelationCount': 0, 'retirementExecutionComplete': False, 'cutoverReady': False,
            'remainingGates': ['actual-atomic-command-audit-receipt', 'write-freeze-and-current-state',
                               'actual-runtime-capability-retirement']}


def main():
    import argparse
    import json
    from pathlib import Path
    from restricted_evidence import write_evidence
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('snapshot', 'review', 'output'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--post-snapshot', type=Path)
    args = parser.parse_args()
    original = json.loads(args.snapshot.read_text())
    result = plan(original, json.loads(args.review.read_text()))
    if args.post_snapshot:
        result = {'plan': result, 'postState': reconcile(original, json.loads(args.post_snapshot.read_text()), result),
                  'cutoverReady': False}
    write_evidence(args.output, result)
    actual = result.get('plan', result)
    print(json.dumps({'output': str(args.output.absolute()),
                      'retiredPermissionCount': actual['retiredPermissionCount'],
                      'retiredRelationCount': actual['retiredRelationCount'],
                      'retirementExecutionComplete': False, 'cutoverReady': False}))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
