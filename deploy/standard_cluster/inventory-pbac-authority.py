#!/usr/bin/env python3
"""Read-only aggregate migration inventory. No principal identities, secrets or mutations."""
import importlib.util
import json
from datetime import datetime, timezone
from pathlib import Path

spec = importlib.util.spec_from_file_location('cluster_access', Path(__file__).with_name('verify-pbac-components.py'))
cluster = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cluster)


def groups(table, columns):
    # Identifiers are code-owned constants below, never CLI/user input.
    result = cluster.sql('SELECT ' + ','.join(columns) + ',COUNT(*) FROM tiny_platform.' + table
                         + ' GROUP BY ' + ','.join(columns)).decode().splitlines()
    rows = []
    for line in result:
        values = line.split('\t')
        row = dict(zip(columns, values[:-1], strict=True))
        row['count'] = int(values[-1])
        rows.append(row)
    return rows


def main():
    counts = {}
    for table in ('user_unit', 'role_hierarchy', 'role_permission'):
        counts[table] = int(cluster.sql('SELECT COUNT(*) FROM tiny_platform.' + table).decode().strip())
    tables = cluster.sql("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA='tiny_platform' "
                         "AND TABLE_NAME IN ('pbac_policy_head','pbac_policy_release','person','employment','position_assignment') "
                         "ORDER BY TABLE_NAME").decode().splitlines()
    print(json.dumps({'schemaVersion': 1, 'environment': 'standard_cluster', 'database': 'tiny_platform',
        'sampledAt': datetime.now(timezone.utc).isoformat(), 'evidenceLevel': 'AGGREGATE_DATA_INVENTORY_ONLY',
        'consistency': 'NON_ATOMIC_READS_REVALIDATE_AT_CUTOVER',
        'roleAssignments': groups('role_assignment', ['principal_type', 'scope_type', 'status']),
        'dataScopes': groups('role_data_scope', ['scope_type', 'access_type']),
        'counts': counts, 'targetTablesPresent': tables}, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
