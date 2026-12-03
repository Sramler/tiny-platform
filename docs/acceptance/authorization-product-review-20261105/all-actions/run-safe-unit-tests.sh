#!/usr/bin/env bash
set -euo pipefail
if [[ $# -ne 0 ]]; then echo 'This runner accepts no arguments or test overrides.' >&2; exit 2; fi
cd "$(dirname "$0")/../../../.."
python3 - <<'PYTHON'
import hashlib,json,pathlib,subprocess,sys
root=pathlib.Path.cwd()
manifest=root/'docs/acceptance/authorization-product-review-20261105/all-actions/safe-unit-test-allowlist.json'
data=json.loads(manifest.read_text())
selected=[row for row in data['tests'] if row['allowed']]
for row in selected:
    path=root/row['file']
    if hashlib.sha256(path.read_bytes()).hexdigest()!=row['sha256']:
        raise SystemExit('Source changed; review allowlist before execution: '+row['file'])
names=sorted({row['class'] for row in selected})
command=['mvn','-o','-pl','tiny-platform-boot','-am','-Dtest='+','.join(names),'-Dsurefire.failIfNoSpecifiedTests=false','-DforkCount=1','test']
if command!=data['command']:raise SystemExit('Allowlist command mismatch')
raise SystemExit(subprocess.run(command,cwd=root).returncode)
PYTHON
