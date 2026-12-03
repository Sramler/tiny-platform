#!/usr/bin/env python3
"""Static bindings are evidence inventory, never scenario PASS."""
import argparse, hashlib, json, pathlib, re, sys
ROOT = pathlib.Path(__file__).resolve().parents[4]
def digest(path): return hashlib.sha256(path.read_bytes()).hexdigest()
def verify(manifest):
    errors=[]
    if [s['id'] for s in manifest['scenarios']] != [f'S{i:02}' for i in range(1,23)]: errors.append('S01–S22 must each occur exactly once in order')
    for scenario in manifest['scenarios']:
        for binding in scenario['bindings']:
            path=ROOT / binding['source']
            if not path.is_file(): errors.append(f"{scenario['id']}: missing {path}"); continue
            if digest(path)!=binding['sha256']: errors.append(f"{scenario['id']}: source drift {binding['source']}")
            if binding.get('method') and not re.search(r'@Test\b[\s\S]{0,500}?\bvoid\s+'+re.escape(binding['method'])+r'\s*\(',path.read_text()): errors.append(f"{scenario['id']}: missing @Test {binding['method']}")
            if not binding.get('command') or not binding.get('environment') or not binding.get('level'): errors.append(f"{scenario['id']}: incomplete execution contract")
        if scenario['status']!='NOT_EXECUTED': errors.append(f"{scenario['id']}: inventory cannot claim execution PASS")
    return errors
if __name__=='__main__':
    p=argparse.ArgumentParser(); p.add_argument('--manifest',default=str(pathlib.Path(__file__).with_name('scenarios.json'))); p.add_argument('--require-complete',action='store_true'); a=p.parse_args()
    data=json.loads(pathlib.Path(a.manifest).read_text()); errors=verify(data)
    print(json.dumps({'inventory':'FAIL' if errors else 'VALID','execution':'NOT_EXECUTED','errors':errors,'gaps':{s['id']:s['gaps'] for s in data['scenarios'] if s['gaps']}},ensure_ascii=False,indent=2))
    sys.exit(1 if errors or (a.require_complete and any(s['gaps'] for s in data['scenarios'])) else 0)
