import sys,json
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent.parent/'finite-20261117'))
from formal_console import Console
here=Path(__file__).resolve().parent
c=Console.resume_approved_run(here) if (here/'journal.json').exists() else Console.new_approved_run(here,here/'approval.json')
print('{"ready":true}',flush=True)
for line in sys.stdin:
 try:
  q=json.loads(line)
  if q['method']=='preflight_live':
   paths={'workloadPermissions':'/sys/permissions/options?keyword=platform:workload-source:&limit=20','grantPermission':'/sys/permissions/options?keyword=access:grant-condition:write&limit=20','navigation':'/sys/roles/1040/navigation-grants','existingGrantAuthority':'/sys/roles/1040/permission-grants/21340'}
   d={}
   for k,p in paths.items():
    status,body=c.read('admin',p);d[k]={'status':status,'body':body}
   (here/'preflight.json').write_text(json.dumps(d,ensure_ascii=False,indent=2))
   result=c.preflight(here/'preflight.json')
  elif q['method']=='state': result=c.state
  else:
   assert not q['method'].startswith('_')
   result=getattr(c,q['method'])(**q.get('args',{}))
  if isinstance(result,tuple) and isinstance(result[1],dict) and 'nodes' in result[1]:result=(result[0],{k:v for k,v in result[1].items() if k!='nodes'})
  print(json.dumps({'ok':True,'result':result},ensure_ascii=False),flush=True)
 except Exception as e:print(json.dumps({'ok':False,'type':type(e).__name__,'error':str(e)},ensure_ascii=False),flush=True)
