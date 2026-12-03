#!/usr/bin/env python3
"""Read-only fingerprints; no passwords, account content or authorization documents are emitted."""
import hashlib,json,os,subprocess,sys,pathlib
E=os.environ.copy();E['MYSQL_PWD']=E.get('DB_PASSWORD') or E.get('E2E_DB_PASSWORD','')
queries={t:f'SELECT * FROM `{t}`' for t in ['role','role_permission','role_navigation_grant','pbac_grant_condition','pbac_source_authorization','pbac_source_authorization_receipt','permission','role_assignment']}
queries['user']='SELECT id,username,enabled,builtin,account_non_expired,account_non_locked,credentials_non_expired,deleted_at,identity_revision,user_code,nickname,email,phone FROM `user`'
results={}
for table,query in queries.items():
 p=subprocess.run(['mysql','-h127.0.0.1','-u',E.get('DB_USER','root'),'-N','-B','--raw','tiny_web','-e',query],env=E,text=True,capture_output=True)
 if p.returncode:raise RuntimeError(p.stderr)
 rows=sorted(p.stdout.splitlines());results[table]={'rows':len(rows),'sha256':hashlib.sha256(('\n'.join(rows)+'\n').encode()).hexdigest()}
pathlib.Path(sys.argv[1]).write_text(json.dumps(results,indent=2)+'\n')
print(json.dumps({k:v['rows'] for k,v in results.items()}))
