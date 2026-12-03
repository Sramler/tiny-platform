"""Explicit controller-reviewed readonly list/info allowlist; never discovers arbitrary GETs."""
import json,pathlib,uuid
from http_session import Session
paths=['/console/rules?page=0&size=1','/console/records?page=0&size=1','/console/blacklist?page=0&size=1','/process/deployments?page=0&size=1','/process/definitions?page=0&size=1','/process/history/instances?page=0&size=1','/process/engine/info','/sys/numbering/rules?offset=0&limit=1','/sys/numbering/numbers?limit=1&afterId=0']
events=[];output=pathlib.Path(__file__).parent/'all-actions'/('reviewed-read-batch-'+uuid.uuid4().hex[:12]+'.json')
for username,password,tenant in [('platform_admin','admin',None),('admin','admin','default')]:
 s=Session(username,password,tenant)
 for path in paths:
  status,data=s.call(path);event={'scope':s.actor.get('activeScopeType'),'actorId':s.actor.get('id'),'tenantId':s.actor.get('activeTenantId'),'method':'GET','path':path,'status':status}
  if isinstance(data,list):event['returnedCount']=len(data)
  if isinstance(data,dict):
   for key in ['totalElements','total','count','traceId','correlationId','code','errorCode']:
    if key in data and not isinstance(data[key],(dict,list)):event[key]=data[key]
   for key in ['content','items','records','entries']:
    if isinstance(data.get(key),list):event['returnedCount']=len(data[key]);break
  events.append(event);output.write_text(json.dumps({'allowlist':paths,'events':events},indent=2)+'\n');print(event)
print(output)
