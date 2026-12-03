#!/usr/bin/env python3
"""Prepare reviewed task command files only. Never log in, submit, grant or delete data."""
import argparse
import copy
import json
import pathlib
import re
import uuid

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--run-id', required=True)
parser.add_argument('--output', required=True, type=pathlib.Path)
args = parser.parse_args()
if not re.fullmatch(r'[a-z0-9]{1,24}', args.run_id):
    parser.error('run-id must contain 1–24 lowercase letters or digits')
source = pathlib.Path(__file__).parent / 'src/main/resources/scheduling-demo/authorization-cases.json'
template = json.loads(source.read_text())
args.output.mkdir(parents=True, exist_ok=False)
inventory = []
for group in ('a', 'b'):
    for case in template['cases']:
        definition = copy.deepcopy(case['definition'])
        definition['code'] = f"e2e_sched_auth_{args.run_id}_{group}_{case['key'].replace('-', '_')}"
        definition['name'] = f"{definition['name']} / {group.upper()} / {args.run_id}"
        command = {'commandId': str(uuid.uuid4()), 'definition': definition}
        filename = f"{group}-{case['key']}.json"
        (args.output / filename).write_text(json.dumps(command, ensure_ascii=False, indent=2) + '\n')
        inventory.append({'group': group, 'code': definition['code'], 'file': filename,
                          'mode': case['mode'], 'resultMode': case['resultMode'],
                          'taskId': None, 'expectedSum': case['expectedSum']})
(args.output / 'inventory.json').write_text(json.dumps({
    'runId': args.run_id, 'scope': 'PLATFORM', 'submitted': False,
    'grantCreated': False, 'cases': inventory,
}, ensure_ascii=False, indent=2) + '\n')
print(f'Prepared {len(inventory)} disabled task commands; no requests or grants submitted.')
