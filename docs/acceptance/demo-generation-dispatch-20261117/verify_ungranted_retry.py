"""Normal authenticated negative request; exact historical test job, no grants or cleanup writes."""
import datetime,json,os,sys,uuid
from pathlib import Path
root=Path(__file__).resolve().parents[3]
sys.path.insert(0,str(root/'docs/acceptance/authorization-product-review-20261105'))
sys.path.insert(0,str(root/'docs/acceptance/workload-source-governance-20261116/finite-approved-20261117'))
from http_session import Session
from read_assignments import read
identity=read('SELECT DATABASE(),@@server_uuid')[0]
assert identity==['tiny_web','dc67ad14-9914-11f0-8286-9863279b9310']
job='ef26f7e7-b2ce-4f5d-9c9d-b8f7f99f819e'
def snapshot():
 return {
  'job':read("SELECT id,status,revision,delegation_id,lease_owner,lease_token,dispatch_state,dispatch_revision,dispatch_attempts FROM native_demo_usage_generation WHERE id='"+job+"'"),
  'receipts':read("SELECT COUNT(*) FROM native_demo_generation_retry_receipt WHERE generation_id='"+job+"'"),
  'grants':read("SELECT rp.role_id,rp.permission_id FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code IN ('platform:demo:generation:retry','demo:generation:retry') ORDER BY rp.role_id,rp.permission_id")}
before=snapshot()
assert before['job'] and not before['grants']
session=Session('platform_admin',os.environ['ACCEPTANCE_ADMIN_PASSWORD'])
assert str(session.actor.get('id'))=='1481'
status,body=session.call('/demo/export-usage/generate/'+job+'/retry',{'commandId':str(uuid.uuid4()),'expectedGenerationRevision':before['job'][0][2],'expectedDispatchRevision':before['job'][0][7]},'POST')
after=snapshot()
result={'capturedAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'identity':identity,'actor':'1481','status':status,'response':body,'before':before,'after':after,'unchanged':before==after}
Path(__file__).with_name('ungranted-retry-http.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print(json.dumps({'status':status,'unchanged':before==after}))
assert status==403 and before==after
