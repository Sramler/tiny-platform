"""Authorized disabled, unscheduled dedicated chain-root CRUD; never dispatches."""
import json,pathlib,uuid,traceback
from http_session import Session
run=uuid.uuid4().hex[:12];code='RV20261105CHAIN'+run;path='/sys/scheduling/chains';out=pathlib.Path(__file__).parent/'all-actions'/('safe-chain-root-'+run+'.json');events=[];root_id=None;s=None

def save():out.write_text(json.dumps({'code':code,'events':events},ensure_ascii=False,indent=2)+'\n')
def call(p,b=None,m=None):
 status,data=s.call(p,b,m);events.append({'method':m or ('POST' if b is not None else 'GET'),'path':p,'status':status,'body':data});save();return status,data
try:
 s=Session('admin','admin','default');assert str(s.actor.get('id'))=='1' and s.actor.get('activeScopeType')=='TENANT'
 status,data=call(path+'?code='+code+'&page=0&size=10');assert status==200 and int(data['totalElements'])==0
 definition=dict(code=code,name='Dedicated chain '+run,description=None,enabled=False,cronExpression=None,cronTimezone='UTC',fixedRateSeconds=None,executionStrategy='NEW',misfireStrategy='DO_NOTHING',failureScheduleStrategy='CONTINUE',chainParams='{}',parameterStrategy='MERGE',batchDateOffset=0,executionAuthorityUntil=None)
 status,data=call(path,{'commandId':str(uuid.uuid4()),'definition':definition},'POST');assert status in (200,201),('create',status,data)
 root_id=str(data['id']);status,detail=call(path+'/'+root_id);assert status==200 and detail['record']['code']==code
 definition['name']+=' updated';status,data=call(path+'/'+root_id,{'commandId':str(uuid.uuid4()),'expectedRevision':str(detail['record']['revision']),'definition':definition},'PUT');assert status in (200,204),('update',status,data)
 status,detail=call(path+'/'+root_id);assert status==200 and detail['record']['name']==definition['name']
 events.append({'assertion':'create/detail/update/readback passed'});save()
except Exception as exc:
 events.append({'failure':str(exc),'trace':traceback.format_exc()});save()
finally:
 if s:
  try:
   status,rows=call(path+'?code='+code+'&page=0&size=10');assert status==200
   for row in rows['content']:
    assert row['code']==code
    rid=str(row['id']);status,detail=call(path+'/'+rid);assert status==200 and detail['record']['code']==code
    status,result=call(path+'/'+rid,{'commandId':str(uuid.uuid4()),'expectedRevision':str(detail['record']['revision'])},'DELETE');assert status in (200,204),('cleanup',status,result)
    status,result=call(path+'/'+rid);assert status in (403,404,410),('deleted-read',status,result)
   status,rows=call(path+'?code='+code+'&page=0&size=10');assert status==200 and int(rows['totalElements'])==0
   events.append({'cleanup':'dedicated code count zero'});save()
  except Exception as exc:events.append({'cleanupFailure':str(exc),'trace':traceback.format_exc()});save()
 print(str(out));print(json.dumps([x for x in events if any(k in x for k in ['assertion','failure','cleanup','cleanupFailure'])],ensure_ascii=False))
