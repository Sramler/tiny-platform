"""Final read-only reconciliation of exact approved roles and journal-bound job/source."""
import sys
sys.path.insert(0,str(__import__('pathlib').Path(__file__).resolve().parent.parent/'finite-approved-20261117'))
from read_assignments import read
import json,datetime,uuid
from pathlib import Path
root=Path(__file__).parent
journal=json.loads((root/'journal.json').read_text())
assert journal['roles']=={'admin':'4258','reviewer':'4259'}
identity=read('SELECT DATABASE(),@@server_uuid')[0];assert identity==['tiny_web','dc67ad14-9914-11f0-8286-9863279b9310']
queries={'roles':'SELECT id,enabled FROM role WHERE id IN(4258,4259) ORDER BY id','permissions':'SELECT role_id,COUNT(*) FROM role_permission WHERE role_id IN(4258,4259) GROUP BY role_id','navigation':'SELECT role_id,COUNT(*) FROM role_navigation_grant WHERE role_id IN(4258,4259) GROUP BY role_id','assignments':'SELECT id,role_id FROM role_assignment WHERE role_id IN(4258,4259)','requests':'SELECT id,role_id,action_type,status,target_assignment_id FROM platform_role_assignment_request WHERE role_id IN(4258,4259) ORDER BY id','policyEpoch':'SELECT MAX(epoch) FROM pbac_policy_release'}
command=journal.get('generationCommandId')
if command:
 assert str(uuid.UUID(command))==command
 queries['prepared']=f"SELECT id,command_id,status,expires_at,expires_at<CURRENT_TIMESTAMP(6) FROM native_demo_usage_prepared_command WHERE command_id='{command}'"
 queries['generation']=f"SELECT id,status,staged_rows,delegation_id FROM native_demo_usage_generation WHERE command_id='{command}'"
p=journal.get('prepared')
if p:
 job=p['jobId'];assert str(uuid.UUID(job))==job;first=int(p['firstRowId']);last=int(p['lastRowId']);assert 0<first<=last<=first+1
 queries['businessRows']=f"SELECT COUNT(*) FROM demo_export_usage WHERE id BETWEEN {first} AND {last} OR generation_id='{job}'"
s=journal.get('source')
if s:
 source=s['sourceId'];assert str(uuid.UUID(source))==source
 queries['serviceSource']=f"SELECT source_id,principal_id,generation,status,revision,ends_at FROM pbac_workload_source WHERE source_id='{source}'"
else:queries['serviceSourcesCount']='SELECT COUNT(*) FROM pbac_workload_source'
r={'capturedAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'database':identity[0],'serverUuid':identity[1],'origin':'READ_ONLY_DATABASE','results':{k:read(v) for k,v in queries.items()}}
path=root/('final-readback-'+datetime.datetime.now(datetime.timezone.utc).strftime('%H%M%S%f')+'.json');path.write_text(json.dumps(r,indent=2)+'\n');print(json.dumps({'path':str(path),'evidence':r}))
