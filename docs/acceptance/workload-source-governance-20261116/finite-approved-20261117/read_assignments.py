"""Read-only exact new-run assignments. Does not issue or mutate authority."""
import os,subprocess,json,datetime
from pathlib import Path
e=os.environ.copy();e['MYSQL_PWD']=e.get('DB_PASSWORD') or e.get('E2E_DB_PASSWORD','')
def read(sql):
 p=subprocess.run(['/Users/bliu/software/mysql/3306/bin/mysql','--connect-timeout=5','-h127.0.0.1','-P3306','-u',e.get('DB_USER') or e.get('E2E_DB_USER','root'),'-N','-B','--raw','tiny_web','-e','START TRANSACTION READ ONLY;'+sql+';ROLLBACK;'],env=e,capture_output=True,text=True)
 if p.returncode:raise RuntimeError(p.stderr[:200])
 return [line.split('\t') for line in p.stdout.strip().splitlines()]
def main():
 identity=read('SELECT DATABASE(),@@server_uuid')[0];assert identity==['tiny_web','dc67ad14-9914-11f0-8286-9863279b9310']
 rows=read("SELECT a.id,a.role_id,a.principal_id,a.status,a.scope_type,a.start_time,a.end_time,r.generation FROM role_assignment a JOIN pbac_authorization_source_revision r ON r.source_kind='ASSIGNMENT' AND r.source_id=a.id WHERE (a.role_id=4256 AND a.principal_id=1481) OR (a.role_id=4257 AND a.principal_id=3289) ORDER BY a.role_id,a.id")
 output={'capturedAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'origin':'READ_ONLY_DATABASE','database':identity[0],'serverUuid':identity[1],'columns':['assignmentId','roleId','principalId','status','scopeType','startsAt','endsAt','expectedRevision'],'rows':rows}
 destination=Path(__file__).parent/('assignment-readback-'+datetime.datetime.now(datetime.timezone.utc).strftime('%H%M%S%f')+'.json');destination.write_text(json.dumps(output,indent=2)+'\n');print(json.dumps({'path':str(destination),'evidence':output}))
if __name__=='__main__':main()
