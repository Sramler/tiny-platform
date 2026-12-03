import os,subprocess,json,pathlib
sql="SELECT condition_document FROM pbac_grant_condition; SELECT CAST(document AS CHAR) FROM pbac_policy_release WHERE epoch=13;"
p=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web','-e',sql],env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
if p.returncode:raise RuntimeError(p.stderr)
counts={'resourceNameAttributes':0,'actionKeyAttributes':0,'oldAuthorityValues':0}
def walk(v):
 if isinstance(v,dict):
  if v.get('namespace')=='RESOURCE':
   if v.get('name')=='name':counts['resourceNameAttributes']+=1
   if v.get('name') in ('actionKey','action_key'):counts['actionKeyAttributes']+=1
  for z in v.values():walk(z)
 elif isinstance(v,list):
  for z in v:walk(z)
 elif isinstance(v,str) and '-authority' in v:counts['oldAuthorityValues']+=1
for line in p.stdout.splitlines():walk(json.loads(line))
assert all(v==0 for v in counts.values()),counts
pathlib.Path('docs/acceptance/resource-identifier-standard-20261025/policy-reference-check.json').write_text(json.dumps(counts,indent=2)+'\n');print(counts)
