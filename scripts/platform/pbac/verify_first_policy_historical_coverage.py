"""Read-only replay of retained first-publication evidence; no database or publish calls."""
import argparse
import json
from collections import Counter
from pathlib import Path
from unittest.mock import patch

import build_human_first_policy_candidate as builder
from authority_snapshot import digest


def replay(root):
    root = Path(root)
    source_path = root / 'main-cutover-r24-20261011-window2/first-policy-all-committed-source.json'
    human_path = root / 'main-cutover-r24-20261011-window2/first-policy-human-components/human-component.json'
    sources = json.loads(source_path.read_text())
    historical = json.loads(human_path.read_text())
    # Replay only the builder's action/resource lookup, using historical reviewed values.
    # This does not claim current runtime catalog or HTTP verification.
    catalog = {'operations': [dict(action=p['action'], resource=p['resourceType'])
                              for p in historical['candidate']['release']['policies']]}
    with patch.object(builder, 'capture_sources', return_value=sources):
        candidate, capabilities, capture = builder.build(
            sources['database'], sources['binding'],
            root / 'actual417-source-aggregation-input-20261009.json',
            root / 'actual417-execution-semantic-review-20261009.json', catalog, {})
    if candidate != historical['candidate'] or capabilities != historical['reviewedCapabilities']:
        raise ValueError('Historical candidate or capability set changed')
    builder.validate_coverage_manifest(dict(historical, coverageManifest=capture['coverageManifest']), sources)
    coverage = capture['coverageManifest']
    return dict(passed=True, policyCount=len(candidate['release']['policies']),
                targetCount=len(coverage['manifest']['convertedTargets']),
                dispositions=dict(Counter(e['disposition'] for e in coverage['manifest']['entries'])),
                candidateSha256=digest(candidate), coverageSha256=coverage['sha256'])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--evidence-root', required=True)
    print(json.dumps(replay(parser.parse_args().evidence_root), ensure_ascii=False, indent=2))
