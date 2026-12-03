#!/usr/bin/env python3
"""Read-only equivalence guard for frozen migration input, never a runtime configuration provider."""
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
FROZEN = ROOT / 'docs/acceptance/operation-contract-ownership-20261031/before-runtime-operation-contracts.tsv'
SEED = ROOT / 'tiny-platform-migration/src/main/resources/db/migration/operation-configuration-v1.json'
BASELINE = ROOT / 'tiny-platform-migration/src/main/resources/db/migration/account-baseline-v1.json'

def main():
    seed = json.loads(SEED.read_text())
    assert seed['schemaVersion'] == 1
    assert seed['sourceSha256'] == hashlib.sha256(FROZEN.read_bytes()).hexdigest()
    operations = seed['operations']
    assert len(operations) == 411
    actions, points, canonical = set(), set(), []
    for operation in operations:
        action = operation['action']
        assert isinstance(operation['tenantTemplateAllowed'], bool)
        assert operation['tenantTemplateAllowed'] == (not action.startswith('platform:') and not action.startswith('workflow:platform:')), 'Frozen tenant-template applicability drift'
        assert action not in actions, 'Duplicate action'
        actions.add(action)
        for point in operation['executionPoints']:
            assert point not in points, 'Ambiguous execution point'
            points.add(point)
        attrs = operation['attributes']
        keys = [(a['namespace'], a['name']) for a in attrs]
        assert len(keys) == len(set(keys)), 'Duplicate attribute'
        assert all(a['namespace'] in ('SUBJECT', 'RESOURCE', 'ENVIRONMENT') and a['type'] in ('TEXT', 'FLAG', 'INTEGER') for a in attrs)
        attributes = sorted('Attribute[namespace=' + a['namespace'] + ', name=' + a['name'] + ']=' + a['type'] for a in attrs)
        canonical.append(action + '\t' + operation['resourceType'] + '\t[' + ', '.join(sorted(operation['executionPoints'])) + ']\t[' + ', '.join(attributes) + ']')
    assert len(points) == 520
    assert sorted(canonical) == sorted(FROZEN.read_text().splitlines()), 'Execution contract drift'
    groups = json.loads(BASELINE.read_text())
    assert {(g['family'], g['scopeType']) for g in groups} == {(f, s) for f in ('SELF_SERVICE', 'NAVIGATION') for s in ('PLATFORM', 'TENANT')}
    assert sum(len(g['rules']) for g in groups) == 24
    for group in groups:
        assert len({r['action'] for r in group['rules']}) == len(group['rules'])
        for row in group['rules']:
            assert row['action'] in actions
            assert row['revision'] == 1
            json.loads(row['conditionDocument'])
    print('PASS: 411 actions / 520 points / 4 baseline groups / 24 rules equal frozen pre-conversion evidence')

if __name__ == '__main__':
    main()
