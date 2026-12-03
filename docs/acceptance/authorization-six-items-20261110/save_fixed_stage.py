"""Use the catalog's immutable dataset prerequisite in this approved run only."""
import datetime as dt
import importlib.util
import json
import pathlib
import sys
HERE=pathlib.Path(__file__).resolve().parent
spec=importlib.util.spec_from_file_location('finite_console',HERE/'session_console.py');m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
stage=sys.argv[1];assert stage in ('initial','row','read-only')
state=json.loads((HERE/'restricted-lifecycle-journal.json').read_text())
assert state['approval']=='call_d0332b909762433797271985e1ba38cd' and not state['cleanupOnly'] and not state.get('unresolvedWrite')
assert dt.datetime.now(dt.timezone.utc)<dt.datetime.fromisoformat(state['firstEnd'])
p=HERE/('fixed-stage-'+stage);p.mkdir(exist_ok=False)
c=m.Console(p);c.state=state
c.authenticate('admin','platform_admin',sys.stdin.readline().strip())
c.navigation=json.loads((HERE/'restricted-preflight.json').read_text())['navigation']
original=c.condition
fixed={'kind':'equal','attribute':{'namespace':'RESOURCE','name':'id'},'expected':{'kind':'text','value':'dataset'}}
reqs=c.navigation['nodes']['MENU:306']['requirements']
assert len(reqs)==1 and str(reqs[0]['permissionId'])==state['permissionIds']['platform:demo:usage:list'] and json.loads(reqs[0]['fixedGrantCondition'])==fixed
c.condition=lambda action,billable=None: fixed if action.endswith(':list') else original(action,billable)
draft=c.draft(stage)
(p/'reviewed-draft.json').write_text(json.dumps(draft,ensure_ascii=False,indent=2)+'\n')
r=c.dispatch({'op':'save-draft','stage':stage})
(p/'response.json').write_text(json.dumps(r,ensure_ascii=False,indent=2)+'\n')
print(json.dumps({'stage':stage,'roleId':draft['roleId'],'status':r['status'],'body':r['body'] if r['status']!=200 else {'revision':r['body'].get('revision')}}))
if r['status']!=200:raise SystemExit(1)
