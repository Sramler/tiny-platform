#!/usr/bin/env python3
"""Formal HTTP-only, dedicated platform dictionary concurrent-read acceptance. No grants or SQL writes.
Run with ACCEPTANCE_USERNAME/ACCEPTANCE_PASSWORD set; login MFA is never bypassed.
This exercises natural races, not deterministic lock interleaving or fault injection.
"""
import concurrent.futures,json,os,pathlib,threading,time,uuid
from http_session import Session
run=uuid.uuid4().hex[:12]
code='INTEGRATION_DICT_'+run.upper()
journal=pathlib.Path(__file__).with_name('all-actions')/('dictionary-current-'+run+'.json')
state={'run':run,'code':code,'typeId':None,'itemId':None,'events':[],'cleanupErrors':[],'unresolved':[]}
mutex=threading.Lock()
def persist():
 journal.parent.mkdir(parents=True,exist_ok=True)
 temp=journal.with_suffix('.tmp');temp.write_text(json.dumps(state,ensure_ascii=False,indent=2)+'\n');temp.replace(journal)
def call(session,path,body=None,method=None):
 started=time.monotonic()
 try:status,result=session.call(path,body,method)
 except Exception as error:
  with mutex:state['unresolved'].append({'path':path,'method':method or ('POST' if body is not None else 'GET'),'error':type(error).__name__});persist()
  raise
 with mutex:state['events'].append({'path':path,'method':method or ('POST' if body is not None else 'GET'),'status':status,'durationMs':round((time.monotonic()-started)*1000)});persist()
 return status,result
def require(session,path,body=None,method=None,expected=200):
 status,result=call(session,path,body,method)
 assert status==expected,(path,status)
 return result
def connect():
 result=Session(os.environ['ACCEPTANCE_USERNAME'],os.environ['ACCEPTANCE_PASSWORD'])
 assert str(result.actor.get('id',result.actor.get('userId')))=='1481','Expected existing platform administrator; no scope or account changes permitted'
 return result
def item(version):
 return {'dictTypeId':int(state['typeId']),'value':run,'label':version,'description':version,'enabled':True,'sortOrder':0}
def assert_item(row):
 assert str(row['id'])==str(state['itemId']) and str(row['dictTypeId'])==str(state['typeId'])
 assert row['value']==run and row['label']==row['description'] and row['label'] in ('VERSION_A','VERSION_B')
def cleanup_step(label,action):
 try:action()
 except Exception as error:state['cleanupErrors'].append({'step':label,'error':type(error).__name__});persist()
admin=connect();writer=connect();reader=connect();persist()
try:
 baseline=require(admin,'/platform/dict/types?dictCode='+code+'&page=0&size=10');assert int(baseline['totalElements'])==0
 created=require(admin,'/platform/dict/types',{'dictCode':code,'dictName':'Integration dictionary '+run,'description':'Dedicated concurrent acceptance '+run,'categoryId':None,'enabled':True,'sortOrder':0},expected=201)
 state['typeId']=created['id'];persist()
 state['itemId']=require(admin,'/platform/dict/items',item('VERSION_A'),expected=201)['id'];persist()
 ready=threading.Barrier(2)
 def writes():
  ready.wait()
  for index in range(12):require(writer,'/platform/dict/items/'+str(state['itemId']),item('VERSION_A' if index%2 else 'VERSION_B'),'PUT',204)
 def reads():
  ready.wait();accepted=0;denied=0
  for index in range(12):
   status,page=call(reader,'/platform/dict/items?dictTypeId='+str(state['typeId'])+'&page=0&size=10')
   if status==403:denied+=1;continue # safe rejection under a race; subsequent stable read must succeed
   assert status==200,status
   assert int(page['totalElements'])==1 and len(page['content'])==1;assert_item(page['content'][0]);accepted+=1
  return {'accepted':accepted,'deniedRequiresAudit':denied}
 with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
  future_write=pool.submit(writes);future_read=pool.submit(reads);future_write.result();state['concurrency']=future_read.result();persist()
 stable=require(admin,'/platform/dict/items?dictTypeId='+str(state['typeId'])+'&page=0&size=10');assert int(stable['totalElements'])==1;assert_item(stable['content'][0])
 empty=require(admin,'/platform/dict/items?dictTypeId='+str(state['typeId'])+'&page=2&size=10');assert int(empty['totalElements'])==1 and empty['content']==[]
 # Unfiltered page and own type detail exercise the final projection without mutating shared records.
 require(admin,'/platform/dict/types?page=0&size=10');require(admin,'/platform/dict/items?page=0&size=10')
 assert require(admin,'/platform/dict/types/'+str(state['typeId']))['dictCode']==code
 state['outcome']='passed' if state['concurrency']['deniedRequiresAudit']==0 else 'completed_rejections_require_audit';persist()
finally:
 if state['itemId']:
  def remove_item():
   row=require(admin,'/platform/dict/items/'+str(state['itemId']));assert_item(row)
   require(admin,'/platform/dict/items/'+str(state['itemId']),method='DELETE',expected=204)
   require(admin,'/platform/dict/items/'+str(state['itemId']),expected=404)
   state['itemDeleted']=True;persist()
  cleanup_step('delete dedicated item',remove_item)
 if state['typeId']:
  def remove_type():
   row=require(admin,'/platform/dict/types/'+str(state['typeId']));assert row['dictCode']==code
   require(admin,'/platform/dict/types/'+str(state['typeId']),method='DELETE',expected=204)
   require(admin,'/platform/dict/types/'+str(state['typeId']),expected=404)
   remaining=require(admin,'/platform/dict/types?dictCode='+code+'&page=0&size=10');assert int(remaining['totalElements'])==0
   state['typeDeleted']=True;persist()
  cleanup_step('delete dedicated type',remove_type)
 persist()
 if state['cleanupErrors'] or state['unresolved']:raise RuntimeError('Acceptance cleanup or ambiguous request requires journal review: '+str(journal))
print(journal)
