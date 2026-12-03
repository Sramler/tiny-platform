#!/usr/bin/env python3
"""Read-only navigation authority evidence; restricted local file, never grants access."""
import hashlib
import argparse
import importlib.util
import json
import os
import sys
from datetime import datetime, timezone
from pathlib import Path
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts/platform/pbac'))
from restricted_evidence import open_evidence_directory, write_evidence
from business_database import resolve_business_database

TABLES = {
    'menu': ('id', 'tenant_id', 'resource_level', 'type', 'parent_id', 'path', 'enabled', 'required_permission_id'),
    'menu_permission_requirement': ('id', 'tenant_id', 'menu_id', 'permission_id', 'requirement_group', 'sort_order', 'negated'),
    'permission': ('id', 'tenant_id', 'permission_code', 'enabled'),
}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--database', help='Optional assertion; must match the live business deployment')
    parser.add_argument('--carriers', action='store_true', help='Include UI/API authorization metadata and full requirements')
    args = parser.parse_args()
    tables = dict(TABLES)
    if args.carriers:
        tables.update({
            'ui_action': ('id', 'tenant_id', 'resource_level', 'parent_menu_id', 'action_key', 'page_path', 'enabled', 'required_permission_id'),
            'api_endpoint': ('id', 'tenant_id', 'resource_level', 'uri', 'method', 'enabled', 'required_permission_id'),
            'ui_action_permission_requirement': ('id', 'tenant_id', 'ui_action_id', 'permission_id', 'requirement_group', 'sort_order', 'negated'),
            'api_endpoint_permission_requirement': ('id', 'tenant_id', 'api_endpoint_id', 'permission_id', 'requirement_group', 'sort_order', 'negated'),
        })
    destination = ROOT / 'deploy/standard_cluster/.local/pbac' / (('carrier-authority-' if args.carriers else 'navigation-authority-') + uuid4().hex + '.json')
    directory = open_evidence_directory(destination.parent)
    os.close(directory)
    spec = importlib.util.spec_from_file_location('cluster_access', Path(__file__).with_name('verify-pbac-components.py'))
    cluster = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(cluster)
    binding = resolve_business_database(cluster, args.database)
    statements = ['USE `%s`;' % binding['database'], 'SET TRANSACTION READ ONLY;', 'START TRANSACTION WITH CONSISTENT SNAPSHOT;']
    for table, columns in tables.items():
        pairs = ','.join("'%s',`%s`" % (column, column) for column in columns)
        statements.append("SELECT '%s',HEX(JSON_OBJECT(%s)) FROM `%s` ORDER BY id LIMIT 100001;" % (table, pairs, table))
    statements.append('COMMIT;')
    relations = {table: [] for table in tables}
    for line in cluster.sql('\n'.join(statements)).decode().splitlines():
        table, payload = line.split('\t', 1)
        if table not in relations:
            raise ValueError('Unexpected evidence table')
        relations[table].append(json.loads(bytes.fromhex(payload)))
    if any(len(rows) > 100000 for rows in relations.values()):
        raise ValueError('Evidence row bound exceeded; no truncated evidence saved')
    digest = hashlib.sha256(json.dumps(relations, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
    write_evidence(destination, {'schemaVersion': 2 if args.carriers else 1, 'environment': 'standard_cluster', 'database': binding['database'], 'deploymentBinding': binding, 'capturedAt': datetime.now(timezone.utc).isoformat(),
                                'navigationSha256': digest, 'relations': relations, 'cutoverReady': False})
    print(json.dumps({'output': str(destination), 'database': binding['database'], 'sha256': digest,
                      'counts': {table: len(rows) for table, rows in relations.items()}, 'cutoverReady': False}))

if __name__ == '__main__':
    main()
