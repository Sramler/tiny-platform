import os,subprocess,json,pathlib,hashlib
p=pathlib.Path('docs/acceptance/authority-carrier-consolidation-20261025')
before=json.load(open(p/'protected-before.json'));after=json.load(open(p/'protected-after.json'))
unchanged=[t for t in before['tables'] if t not in ('ui_action','ui_action_permission_requirement')]
assert all(before['tables'][t]==after['tables'][t] for t in unchanged)
assert before['accounts']==after['accounts'] and before['non_menu_versions']==after['non_menu_versions']
def query(sql):
 r=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web','-e',sql],env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
 if r.returncode:raise RuntimeError(r.stderr)
 return r.stdout
result={}
for table,path,remove in [('ui_action','$.definition',True),('ui_action_permission_requirement','$.requirements[0]',False)]:
 cols=[r.split('\t') for r in query('SHOW COLUMNS FROM '+table).splitlines()];expr=[]
 for row in cols:
  col,typ=row[:2]
  if remove and col in ('title','updated_at'):continue
  expr.extend(["'"+col+"'",'`'+col+'`'])
 archived="JSON_EXTRACT(original_document,'"+path+"')"
 if remove:archived="JSON_REMOVE("+archived+",'$.title','$.updated_at')"
 vals=query('SELECT SHA2(CAST(JSON_OBJECT('+','.join(expr)+') AS CHAR),256) FROM '+table+" UNION ALL SELECT SHA2(CAST("+archived+" AS CHAR),256) FROM resource_lineage_repair_receipt WHERE reason='473-unreferenced-authority-carriers'")
 hs=sorted(vals.splitlines());actual={'count':len(hs),'sha256':hashlib.sha256(('\n'.join(hs)+'\n').encode()).hexdigest()}
 assert actual==before['tables'][table],(table,actual,before['tables'][table])
 result[table]=actual
(p/'post-verification.json').write_text(json.dumps({'unchangedTables':unchanged,'livePlusArchiveMatchesOriginal':result,'accountsUnchanged':True,'policyVersionsUnchanged':True,'status':'passed'},indent=2)+'\n')
print('14 tables unchanged; live + archived 20 definitions/requirements exactly match originals; accounts and policy versions unchanged')
