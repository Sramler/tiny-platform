#!/usr/bin/env python3
"""Existing tenant actor only; isolated custom dictionary CRUD, no grants or shared baseline changes."""
import json,pathlib,uuid,os
from http_session import Session
s=Session(os.environ['TENANT_USERNAME'],os.environ['TENANT_PASSWORD'],'default')
assert str(s.actor['id'])=='1' and str(s.actor['activeTenantId'])=='1' and s.actor['activeScopeType']=='TENANT'
run=uuid.uuid4().hex[:12];code='INTEGRATION_TENANT_DICT_'+run.upper();state={'run':run,'actor':'1','tenant':'1','code':code,'typeId':None,'itemId':None,'events':[],'cleanupErrors':[],'unresolved':[]}
journal=pathlib.Path(__file__).with_name('all-actions')/('tenant-dictionary-'+run+'.json')
def persist():journal.write_text(json.dumps(state,ensure_ascii=False,indent=2)+'\n')
def call(path,body=None,method=None,expected=200):
 try:status,result=s.call(path,body,method)
 except Exception as error:state['unresolved'].append({'path':path,'method':method or ('POST' if body is not None else 'GET'),'error':type(error).__name__});persist();raise
 state['events'].append({'path':path,'method':method or ('POST' if body is not None else 'GET'),'status':status});persist();assert status==expected,(path,status);return result
persist()
try:
 assert int(call('/dict/types?dictCode='+code+'&page=0&size=5')['totalElements'])==0
 definition={'dictCode':code,'dictName':'Integration tenant dictionary '+run,'description':run,'categoryId':None,'enabled':True,'sortOrder':0}
 state['typeId']=call('/dict/types',definition,expected=201)['id'];persist()
 definition['dictName']='Integration tenant dictionary edited '+run
 call('/dict/types/'+str(state['typeId']),definition,'PUT',204)
 assert call('/dict/types/'+str(state['typeId']))['dictName']==definition['dictName']
 item={'dictTypeId':int(state['typeId']),'value':run,'label':'BEFORE','description':run,'enabled':True,'sortOrder':0}
 state['itemId']=call('/dict/items',item,expected=201)['id'];persist();item['label']='AFTER'
 call('/dict/items/'+str(state['itemId']),item,'PUT',204)
 row=call('/dict/items/'+str(state['itemId']));assert row['label']=='AFTER' and str(row['recordTenantId'])=='1'
 page=call('/dict/items?dictTypeId='+str(state['typeId'])+'&page=0&size=5');assert int(page['totalElements'])==1 and len(page['content'])==1 and page['content'][0]['label']=='AFTER'
 call('/dict/types/current');call('/dict/items/code/'+code)
 state['outcome']='custom_crud_passed';state['overlay']='NOT_ATTEMPTED_NO_EXISTING_OVERLAY_ACTIONS';persist()
finally:
 for kind,key in [('items','itemId'),('types','typeId')]:
  if state[key] is None:continue
  try:
   row=call('/dict/'+kind+'/'+str(state[key]));assert (row.get('value')==run if kind=='items' else row.get('dictCode')==code)
   call('/dict/'+kind+'/'+str(state[key]),method='DELETE',expected=204);call('/dict/'+kind+'/'+str(state[key]),expected=404)
   state[key+'Deleted']=True;persist()
  except Exception as error:state['cleanupErrors'].append({'kind':kind,'id':state[key],'error':str(error)});persist()
 if state['typeId'] and not state['cleanupErrors']:assert int(call('/dict/types?dictCode='+code+'&page=0&size=5')['totalElements'])==0
 persist()
 if state['cleanupErrors'] or state['unresolved']:raise RuntimeError('Inspect cleanup journal '+str(journal))
print(journal)
