"""Read-only protected-state evidence. Never emits account or credential material."""
import os, subprocess, json, hashlib, sys, datetime
from pathlib import Path
phase=sys.argv[1]
if phase not in ('before','after'): raise ValueError('Invalid phase')
env=os.environ.copy();env['MYSQL_PWD']=env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD','')
def read(sql):
 p=subprocess.run(['/Users/bliu/software/mysql/3306/bin/mysql','--connect-timeout=5','-h127.0.0.1','-P3306','-u',env.get('DB_USER') or env.get('E2E_DB_USER','root'),'-N','-B','--raw','tiny_web','-e',sql],env=env,capture_output=True)
 if p.returncode: raise RuntimeError(p.stderr.decode()[:300])
 return p.stdout
identity=read('SELECT DATABASE(),@@server_uuid').decode().strip().split('\t')
assert identity==['tiny_web','dc67ad14-9914-11f0-8286-9863279b9310'], 'Unexpected database'
tables={}
for table,key in [('user','id'),('role','id'),('role_permission','id'),('role_assignment','id'),('role_navigation_grant','role_id,carrier_type,carrier_id'),('pbac_grant_condition','role_permission_id'),('pbac_source_authorization','role_permission_id'),('pbac_workload_principal','principal_id'),('pbac_workload_grant','id')]:
 data=read(f'START TRANSACTION READ ONLY; SELECT * FROM `{table}` ORDER BY {key}; COMMIT;')
 tables[table]={'sha256':hashlib.sha256(data).hexdigest(),'rows':len(data.splitlines())}
result={'capturedAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'database':identity[0],'serverUuid':identity[1],'readOnly':True,'tables':tables}
p=Path(__file__).with_name(phase+'.json')
if p.exists(): raise ValueError('Do not overwrite evidence')
p.write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result))
