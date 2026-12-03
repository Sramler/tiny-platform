#!/usr/bin/env python3
"""Collect exact Surefire testcases, never infer whole-scenario/cluster acceptance."""
import argparse,hashlib,json,pathlib,xml.etree.ElementTree as ET,os
from verify_scenarios import ROOT,verify
p=argparse.ArgumentParser();p.add_argument('--manifest',default=str(pathlib.Path(__file__).with_name('scenarios.json')));p.add_argument('--output',required=True);args=p.parse_args()
manifest=json.loads(pathlib.Path(args.manifest).read_text());errors=verify(manifest)
if errors:raise SystemExit('Source inventory drift: '+str(errors))
scenarios=[]
for scenario in manifest['scenarios']:
 bindings=[]
 for binding in scenario['bindings']:
  name=binding['selector'].split('#')[0]; directory=ROOT/binding['module']/'target/surefire-reports'; found=[]
  for report in directory.glob('TEST-*'+name+'.xml'):
   tree=ET.parse(report)
   for case in tree.iter('testcase'):
    if case.get('name')==binding['method']:
     state='FAILED' if case.find('failure') is not None or case.find('error') is not None else 'SKIPPED' if case.find('skipped') is not None else 'PASSED'
     found.append({'state':state,'report':str(report.relative_to(ROOT)),'reportSha256':hashlib.sha256(report.read_bytes()).hexdigest(),'elapsedSeconds':case.get('time'),'reportModifiedNs':report.stat().st_mtime_ns})
  bindings.append({'selector':binding['selector'],'sourceSha256':binding['sha256'],'level':binding['level'],'observations':found,'sourceNewerThanReport':any((ROOT/binding['source']).stat().st_mtime_ns>x['reportModifiedNs'] for x in found)})
 scenarios.append({'id':scenario['id'],'status':'INCOMPLETE','bindings':bindings,'gaps':scenario['gaps']})
fd=os.open(args.output,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600)
with os.fdopen(fd,'w') as f:json.dump({'inventory':'VALID','acceptance':'INCOMPLETE','warning':'Report matching does not attest executed source SHA. Root must bind run artifact SHA/log/topology and actual scenario assertions. Component/SQL reports never establish cluster PASS.','scenarios':scenarios},f,ensure_ascii=False,indent=2)
print('Collected evidence inventory; scenario acceptance remains INCOMPLETE.')
