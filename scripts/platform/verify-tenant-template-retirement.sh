#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
python3 - "${1:-}" <<'PY'
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

compiled = sys.argv[1] == '--compiled'
if sys.argv[1] not in ('', '--compiled'):
    raise SystemExit('Usage: verify-tenant-template-retirement.sh [--compiled]')
failures = []
names = []
for line in Path('scripts/platform/retired-tenant-template-types.txt').read_text().splitlines():
    if not line or line.startswith('#'):
        continue
    source = Path(line)
    if "/src/main/" in line:
        names.append(source.stem)
    if source.exists():
        failures.append(f'Retired source returned: {source}')
    module, kind, relative = line.split('/src/')[0], line.split('/src/')[1].split('/')[0], line.split('/java/')[1][:-5]
    output = 'classes' if kind == 'main' else 'test-classes'
    parent = Path(module) / 'target' / output / Path(relative).parent
    if compiled:
        for binary in parent.glob(Path(relative).name + '*.class'):
            if binary.name == source.stem + '.class' or binary.name.startswith(source.stem + '$'):
                failures.append(f'Retired compiled class remains: {binary}')
    pom = ET.parse(Path(module) / 'pom.xml')
    ns = {'m': 'http://maven.apache.org/POM/4.0.0'}
    clean = pom.find(".//m:execution[m:id='remove-retired-tenant-template-classes']", ns)
    includes = [] if clean is None else [item.text for item in clean.findall('.//m:include', ns)]
    if relative + '.class' not in includes or relative + '$*.class' not in includes:
        failures.append(f'Missing incremental cleanup: {source}')

retired = re.compile(r'\b(?:' + '|'.join(re.escape(n) for n in names) + r')\b')
inference = re.compile(r'\b(?:findGrantedRoleCarrierPairsByTenantId|findGrantedRoleCarrierPairsForPlatformTemplate|addRolePermissionRelationByPermissionId|clonePermissionRequirements|backfillPermissionCatalogFromResources|bindRequiredPermissionIdsForResources)\b')
for module in Path('.').glob('tiny-*'):
    for source in module.glob('src/**/*.java'):
        text = source.read_text()
        if retired.search(text) or inference.search(text):
            failures.append(f'Retired template dependency remains: {source}')
if failures:
    raise SystemExit('\n'.join(failures))
print(f'PASS: {len(names)} implicit-template types retired; incremental cleanup verified' + ('; compiled outputs clean' if compiled else ''))
PY
