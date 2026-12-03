import os,subprocess,json,pathlib,hashlib
p=pathlib.Path('docs/acceptance/retired-carriers-completion-20261025');before=json.load(open(p/'protected-before.json'));after=json.load(open(p/'protected-after.json'))
def q(sql):
 r=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web','-e',sql],env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
 if r.returncode:raise RuntimeError(r.stderr)
 return r.stdout
changed={t for t in before['tables'] if t in ('menu','ui_action','api_endpoint') or t in ('menu_permission_requirement','ui_action_permission_requirement','api_endpoint_permission_requirement')}
unchanged=[t for t in before['tables'] if t not in changed]
assert all(before['tables'][t]==after['tables'][t] for t in unchanged)
assert before['accounts']==after['accounts'] and before['non_menu_versions']==after['non_menu_versions']
result={}
for table in changed:
 isreq=table.endswith('_permission_requirement');ns=table.removesuffix('_permission_requirement');cols=[z.split('\t') for z in q('SHOW COLUMNS FROM '+table).splitlines()];expr=[]
 for c,t,*_ in cols:
  if not isreq and c in ('title','updated_at'):continue
  expr.extend(["'"+c+"'",'CAST(`'+c+'` AS UNSIGNED)' if t.startswith('bit') else '`'+c+'`'])
 if isreq:part="j.value";join=" JOIN JSON_TABLE(original_document,'$.requirements[*]' COLUMNS(value JSON PATH '$')) j"
 else:part="JSON_REMOVE(JSON_EXTRACT(original_document,'$.definition'),'$.title','$.updated_at')";join=''
 vals=q('SELECT SHA2(CAST(JSON_OBJECT('+','.join(expr)+') AS CHAR),256) FROM '+table+' UNION ALL SELECT SHA2(CAST('+part+" AS CHAR),256) FROM resource_carrier_archive"+join+" WHERE carrier_namespace='"+ns+"'")
 hs=sorted(vals.splitlines());actual={'count':len(hs),'sha256':hashlib.sha256(('\n'.join(hs)+'\n').encode()).hexdigest()}
 assert actual==before['tables'][table],(table,actual,before['tables'][table]);result[table]=actual
(p/'post-verification.json').write_text(json.dumps({'status':'passed','unchangedTables':unchanged,'livePlusArchiveMatchesOriginal':result,'accountsUnchanged':True,'nonMenuVersionDomainsUnchanged':True},indent=2)+'\n');print('All six reconstructed tables match originals; ten protected tables, accounts and policy versions unchanged')
