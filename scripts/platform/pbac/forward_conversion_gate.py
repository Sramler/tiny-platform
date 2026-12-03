"""Promote exact scoped candidates only after digest-bound complete closure review.

This offline gate never writes grants and never declares cutover. An evidence hash
identifies an owner-reviewed artifact; it is not proof that a fabricated assertion
is true. Independent source-condition/lineage and deployment gates still apply.
"""
import re
from authority_snapshot import digest
from conversion_mapping import draft_mapping, plan
from mapping_backlog import GROUPS

HEX = re.compile('[0-9a-f]{64}')
WORKFLOW_ADDITIONAL = ('exact-command-definition-and-instance-binding',
    'cancel-terminal-receipt', 'original-document3-material-fence',
    'source-condition-and-validity-no-expansion-review')


def evaluate(snapshot, catalog, candidates, review):
    if set(candidates) != {'schemaVersion', 'status', 'rules'} or candidates['schemaVersion'] != 1 or candidates['status'] != 'CANDIDATE_ONLY':
        raise ValueError('Explicit candidate document required')
    if set(review) != {'schemaVersion', 'sourceSha256', 'catalogSha256', 'candidateSha256', 'reviews'} or review['schemaVersion'] != 1:
        raise ValueError('Unsupported closure review')
    if (review['sourceSha256'] != snapshot['sourceSha256'] or review['catalogSha256'] != digest(catalog)
            or review['candidateSha256'] != digest(candidates)):
        raise ValueError('Review source/catalog/candidate drift')
    by_review = {}
    for entry in review['reviews']:
        if set(entry) != {'sourceAction', 'sourceScope', 'completeTargetActions', 'semanticReviewSha256', 'evidence'}:
            raise ValueError('Exact scoped complete closure review required')
        key = (entry['sourceAction'], entry['sourceScope'])
        if key in by_review or entry['sourceScope'] not in ('TENANT', 'PLATFORM'):
            raise ValueError('Duplicate or unscoped review')
        by_review[key] = entry
    reviewed, blocked, keys = [], [], set()
    registered = {o['action'] for o in catalog['operations']}
    for rule in candidates['rules']:
        if set(rule) != {'sourceAction', 'sourceScope', 'targetActions', 'group', 'requiredEvidence'}:
            raise ValueError('Invalid candidate')
        action, scope, group = rule['sourceAction'], rule['sourceScope'], rule['group']
        key = action, scope
        if key in keys or scope not in ('TENANT', 'PLATFORM') or group not in GROUPS or action not in GROUPS[group]['codes']:
            raise ValueError('Unknown, duplicate or unscoped candidate')
        keys.add(key)
        targets = rule['targetActions']
        if not isinstance(targets, list) or not targets or any(not isinstance(t, str) for t in targets) or len(set(targets)) != len(targets) or any(t not in registered or '*' in t for t in targets):
            raise ValueError('Finite registered complete target actions required')
        if scope == 'TENANT' and any(t.startswith(('platform:', 'workflow:platform:')) for t in targets):
            raise ValueError('Tenant source cannot infer platform authority')
        required = set(GROUPS[group]['requires']) | {'source-condition-and-validity-no-expansion-review'}
        if group == 'workflow-business-delegation':
            required.update(WORKFLOW_ADDITIONAL)
            if scope != 'PLATFORM' or targets != [action]:
                raise ValueError('Workflow phases preserve exact PLATFORM action; domain grants are independent')
        if not isinstance(rule['requiredEvidence'], list) or any(not isinstance(e, str) for e in rule['requiredEvidence']) or len(rule['requiredEvidence']) != len(set(rule['requiredEvidence'])) or not required.issubset(rule['requiredEvidence']):
            raise ValueError('Candidate omits required complete closure evidence')
        required.update(rule['requiredEvidence'])
        entry = by_review.get(key)
        missing = sorted(required)
        if entry is not None:
            complete = entry['completeTargetActions']
            if not isinstance(complete, list) or any(not isinstance(t, str) for t in complete) or len(complete) != len(set(complete)) or set(complete) != set(targets):
                raise ValueError('Partial or extra compound action mapping')
            if not isinstance(entry['semanticReviewSha256'], str) or not HEX.fullmatch(entry['semanticReviewSha256']):
                raise ValueError('Explicit semantic review artifact required')
            if not isinstance(entry['evidence'], dict):
                raise ValueError('Owned evidence manifest required')
            missing = []
            for name in sorted(required):
                evidence = entry['evidence'].get(name)
                if (not isinstance(evidence, dict) or set(evidence) != {'status', 'owner', 'artifactSha256'}
                        or evidence['status'] != 'PASS' or not isinstance(evidence['owner'], str)
                        or not evidence['owner'].strip() or not isinstance(evidence['artifactSha256'], str)
                        or not HEX.fullmatch(evidence['artifactSha256'])):
                    missing.append(name)
        if missing:
            blocked.append({'sourceAction': action, 'sourceScope': scope, 'missingEvidence': missing})
        else:
            reviewed.append({'sourceAction': action, 'sourceScope': scope, 'targetActions': targets,
                'evidence': 'Digest-bound owner closure review '+entry['semanticReviewSha256']+'; manifest '+digest(entry['evidence'])})
    if set(by_review) - keys:
        raise ValueError('Review cannot introduce unproposed action or scope')
    rules = {'schemaVersion': 1, 'rules': reviewed}
    mapping = draft_mapping(snapshot, catalog, rules)
    assessment = plan(snapshot, catalog, mapping)
    return {'schemaVersion': 1, 'evidenceLevel': 'OWNER_REVIEW_GATED_ACTION_MAPPING_ONLY',
        'reviewSha256': digest(review), 'candidateSha256': digest(candidates),
        'approvedRules': rules, 'blockedCandidates': blocked, 'mapping': mapping,
        'assessment': assessment, 'cutoverReady': False}


def main():
    import argparse
    import json
    from pathlib import Path
    from restricted_evidence import write_evidence
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('snapshot', 'catalog', 'candidates', 'review', 'output'):
        parser.add_argument('--' + name, required=True, type=Path)
    args = parser.parse_args()
    result = evaluate(*(json.loads(getattr(args, name).read_text())
        for name in ('snapshot', 'catalog', 'candidates', 'review')))
    write_evidence(args.output, result)
    print(json.dumps({'approvedRuleCount': len(result['approvedRules']['rules']),
        'blockedCandidateCount': len(result['blockedCandidates']),
        'missingPermissionCount': len(result['assessment']['missingPermissionIds']),
        'cutoverReady': False}))
    return 1 if result['blockedCandidates'] or not result['assessment']['actionMappingComplete'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
