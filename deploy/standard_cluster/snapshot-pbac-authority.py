#!/usr/bin/env python3
"""Read-only, atomic PBAC source relation snapshot; sensitive IDs stay in a mode-0600 file.

Does not stop writes, transform policy data, or authorize cutover. Refuses overwrite.
The existing aggregate inventory remains available without recording principal IDs.
"""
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
from authority_snapshot import compare, parse_snapshot, snapshot_sql
from restricted_evidence import open_evidence_directory, write_evidence


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / 'deploy/standard_cluster/.local/pbac' /
                        ('authority-' + datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ') + '-' + uuid4().hex + '.json'))
    parser.add_argument('--database', help='Explicit database must match actual deployment datasource')
    parser.add_argument('--compare', type=Path, help='Previously captured source snapshot')
    args = parser.parse_args()
    # Load/validate reference before contacting cluster; never print snapshot contents.
    before = json.loads(args.compare.read_text()) if args.compare else None
    if before is not None:
        compare(before, before)
    if args.output.exists() or args.output.is_symlink():
        parser.error('Output already exists; use a new evidence path')
    # Reject an unsafe destination before any cluster data is exported.
    directory = open_evidence_directory(args.output.parent)
    os.close(directory)
    spec = importlib.util.spec_from_file_location('cluster_access', Path(__file__).with_name('verify-pbac-components.py'))
    cluster = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(cluster)
    from business_database import resolve_business_database
    binding=resolve_business_database(cluster,args.database)
    result = parse_snapshot(cluster.sql(snapshot_sql(binding['database'])))
    # Native grant predicates and ABA generations are part of the authority source.
    # Missing migration tables are evidence of an unmet cutover prerequisite.
    names=cluster.sql("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA='"+binding['database']+"' AND TABLE_NAME IN ('pbac_grant_condition','pbac_authorization_source_revision') ORDER BY TABLE_NAME;").decode().splitlines()
    required={'pbac_grant_condition','pbac_authorization_source_revision'}
    result['nativeFenceTablesPresent']=sorted(names)
    if set(names)==required:
        sql="USE `"+binding['database']+"`; SET TRANSACTION READ ONLY; START TRANSACTION WITH CONSISTENT SNAPSHOT; SELECT 'conditions',HEX(JSON_OBJECT('role_permission_id',role_permission_id,'condition_document',condition_document,'revision',revision)) FROM pbac_grant_condition ORDER BY role_permission_id; SELECT 'generations',HEX(JSON_OBJECT('source_kind',source_kind,'source_id',source_id,'generation',generation)) FROM pbac_authorization_source_revision ORDER BY source_kind,source_id; COMMIT;"
        fences={'conditions':[],'generations':[]}
        for line in cluster.sql(sql).decode().splitlines():
            table,payload=line.split('\t',1)
            if table not in fences:raise ValueError('Unexpected native fence evidence')
            fences[table].append(json.loads(bytes.fromhex(payload)))
        result['nativeFences']=fences
        from authority_snapshot import digest
        result['nativeFenceSha256']=digest(fences)
        result['nativeFenceConsistency']='SEPARATE_READONLY_SNAPSHOT_RECAPTURE_AT_CUTOVER_REQUIRED'
    else:
        result['nativeFencePrerequisiteMissing']=sorted(required-set(names))
    result.update(environment='standard_cluster', database=binding['database'], deploymentBinding=binding,
                  capturedAt=datetime.now(timezone.utc).isoformat())
    write_evidence(args.output, result)
    summary = {'sourceSha256': result['sourceSha256'],
               'output': str(args.output.absolute()),
               'counts': {table: len(rows) for table, rows in result['relations'].items()},
               'cutoverReady': False}
    if before is not None:
        summary['comparison'] = compare(before, result)
    print(json.dumps(summary, ensure_ascii=False))
    return 1 if before is not None and not summary['comparison']['sourceUnchanged'] else 0


if __name__ == '__main__':
    raise SystemExit(main())
