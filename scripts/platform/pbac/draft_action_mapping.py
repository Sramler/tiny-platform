#!/usr/bin/env python3
"""Produce one restricted, digest-bound action mapping and gap bundle; never writes grants."""
import argparse
import json
from pathlib import Path

from conversion_mapping import draft_mapping, plan
from restricted_evidence import write_evidence
from source_condition_inventory import assess
from source_lineage_inventory import assess_lineage


def bundle(snapshot, catalog, rules):
    mapping = draft_mapping(snapshot, catalog, rules)
    gaps = plan(snapshot, catalog, mapping)
    return {'schemaVersion': 1, 'evidenceLevel': 'EXPLICIT_ACTION_MAPPING_ONLY',
            'mapping': mapping, 'assessment': gaps,
            'sourceConditions': assess(snapshot), 'sourceLineage': assess_lineage(snapshot), 'cutoverReady': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('snapshot', 'catalog', 'rules', 'output'):
        parser.add_argument('--' + name, required=True, type=Path)
    args = parser.parse_args()
    result = bundle(*(json.loads(getattr(args, name).read_text())
                      for name in ('snapshot', 'catalog', 'rules')))
    # A single exclusive, synchronized write prevents mixing independently generated
    # mapping and assessment files from different source/catalog/rule revisions.
    write_evidence(args.output, result)
    assessment = result['assessment']
    print(json.dumps({'output': str(args.output.absolute()),
                      'mappedPermissionCount': len(result['mapping']['entries']),
                      'mappedEdgeCount': len(assessment['mappedEdges']),
                      'missingPermissionCount': len(assessment['missingPermissionIds']),
                      'sourceConditionCount': len(result['sourceConditions']['conditions']),
                      'tracedAssignmentCount': len(result['sourceLineage']['sources']),
                      'unresolvedAssignmentCount': len(result['sourceLineage']['unresolvedSources']),
                      'membershipGapCount': len(result['sourceLineage']['membershipGaps']),
                      'dataConditionConversionComplete': False,
                      'actionMappingComplete': assessment['actionMappingComplete'],
                      'cutoverReady': False}))
    return 0 if assessment['actionMappingComplete'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
