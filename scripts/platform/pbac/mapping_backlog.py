"""Classify every unmapped persisted permission without converting or dropping authority.

Classification is a work queue, not semantic equivalence evidence. Unknown codes remain
explicit blockers. Owner scope and persisted edges are retained in a restricted artifact.
"""
import argparse
from collections import Counter
import json
from pathlib import Path

from authority_snapshot import digest
from draft_action_mapping import bundle
from restricted_evidence import write_evidence


GROUPS = {
    'navigation-closure': {
        'codes': {'system:entry:view', 'scheduling:entry:view'},
        'requires': ['full-page-api-dependency-closure', 'navigation-projection-equivalence'],
    },
    'organization-and-data-conditions': {
        'codes': {'system:org:list', 'system:org:view', 'system:datascope:view'},
        'requires': ['organization-meaning-and-scope-review', 'persisted-source-predicate-conversion'],
    },
    'scheduling-main-chain': {
        'codes': {'scheduling:console:view', 'scheduling:console:config', 'scheduling:run:control', 'scheduling:*'},
        'requires': ['task-and-chain-definition-final-pep', 'execution-log-and-run-query-final-pep',
                     'trigger-and-control-final-pep', 'persisted-worker-delegation-and-revocation',
                     'finite-complete-operation-set'],
    },
    'retired-tenant-infrastructure-access': {
        'codes': {'scheduling:cluster:view'},
        'requires': ['explicit-scope-specific-retirement-disposition', 'no-platform-grant-inference'],
    },
    'identity-versus-membership': {
        'codes': {'system:user:list', 'system:user:create', 'system:user:edit', 'system:user:delete',
                  'system:user:batch-delete', 'system:user:enable', 'system:user:batch-enable',
                  'system:user:disable', 'system:user:batch-disable', 'system:user:role:assign'},
        'requires': ['global-identity-versus-membership-semantic-review', 'complete-replacement-command-closure'],
    },
    'delta-and-split-carriers': {
        'codes': {'system:role:permission:assign', 'system:menu:create', 'system:menu:edit',
                  'system:resource:create', 'system:resource:edit', 'system:resource:delete',
                  'system:resource:batch-delete', 'system:resource:list'},
        'requires': ['old-replacement-versus-delta-semantic-review', 'separate-carrier-and-requirement-authority'],
    },
    'tenant-provisioning': {
        'codes': {'system:tenant:list', 'system:tenant:view', 'system:tenant:create',
                  'system:tenant:edit', 'system:tenant:template:initialize'},
        'requires': ['owner-scope-review', 'tenant-create-and-initialization-final-pep'],
    },
    'workflow-business-delegation': {
        'codes': {'workflow:platform:' + business + ':' + verb
                  for business in ('tenant-onboarding', 'tenant-plan-change', 'tenant-suspend-restore',
                                   'permission-publish', 'role-baseline-change', 'connector-publish',
                                   'template-publish', 'config-change')
                  for verb in ('start', 'approve', 'manage')},
        'requires': ['business-definition-bound-policy', 'persisted-workflow-delegation',
                     'approval-to-business-effect-final-pep'],
    },
}


def backlog(snapshot, catalog, rules):
    evidence = bundle(snapshot, catalog, rules)
    missing = set(evidence['assessment']['missingPermissionIds'])
    by_code = {}
    for group, definition in GROUPS.items():
        for code in definition['codes']:
            if code in by_code:
                raise ValueError('Ambiguous work-queue classification')
            by_code[code] = (group, definition['requires'])
    edges = snapshot['relations']['role_permission']
    items = []
    for permission in sorted(snapshot['relations']['permission'], key=lambda p: p['id']):
        if permission['id'] not in missing:
            continue
        code = permission['permission_code']
        group, requires = by_code.get(code, ('unreviewed', ['explicit-semantic-review']))
        # Only the retired tenant scope has been reviewed; never apply that disposition
        # to an unmapped platform permission with the same code.
        if code == 'scheduling:cluster:view' and permission['tenant_id'] is None:
            group, requires = 'unreviewed', ['explicit-platform-mapping-review']
        items.append({'permissionId': permission['id'], 'sourceAction': code,
                      'ownerScope': 'PLATFORM' if permission['tenant_id'] is None else 'TENANT',
                      'tenantId': permission['tenant_id'], 'sourceEnabled': permission['enabled'],
                      'sourceRelationIds': sorted(e['id'] for e in edges if e['permission_id'] == permission['id']),
                      'group': group, 'requiredEvidence': requires, 'status': 'BLOCKED',
                      'targetActions': []})
    assert {item['permissionId'] for item in items} == missing
    return {'schemaVersion': 1, 'evidenceLevel': 'UNMAPPED_AUTHORITY_WORK_QUEUE_ONLY',
            'environment': snapshot['environment'], 'database': snapshot['database'],
            'sourceSha256': snapshot['sourceSha256'], 'catalogSha256': digest(catalog),
            'classificationSha256': digest({name: {'codes': sorted(definition['codes']),
                                                  'requires': definition['requires']}
                                            for name, definition in GROUPS.items()}),
            'rulesSha256': digest(rules), 'missingPermissionCount': len(items),
            'countsByGroup': dict(sorted(Counter(item['group'] for item in items).items())),
            'items': items, 'conversionComplete': False, 'cutoverReady': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('snapshot', 'catalog', 'rules', 'output'):
        parser.add_argument('--' + name, required=True, type=Path)
    args = parser.parse_args()
    result = backlog(*(json.loads(getattr(args, name).read_text()) for name in ('snapshot', 'catalog', 'rules')))
    write_evidence(args.output, result)
    print(json.dumps({key: result[key] for key in ('missingPermissionCount', 'countsByGroup', 'conversionComplete', 'cutoverReady')}))
    return 1 if result['items'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
