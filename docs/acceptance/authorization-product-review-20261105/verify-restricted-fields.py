#!/usr/bin/env python3
"""Dedicated test identity/role lifecycle via formal authorization and independent approval only."""
import os,json,uuid,secrets,pathlib,sys
from http_session import Session
admin=Session(os.environ['ACCEPTANCE_USERNAME'],os.environ['ACCEPTANCE_PASSWORD'])
reviewer=Session(os.environ['REVIEWER_USERNAME'],os.environ['REVIEWER_PASSWORD'])
assert str(admin.actor.get('id',admin.actor.get('userId')))=='1481'
assert str(reviewer.actor.get('id',reviewer.actor.get('userId')))=='3289'
evidence=[];role=None;user=None;assigned=False;created=[];pending=[]
product='RV20261031DEMOAUTH';uid=lambda:str(uuid.uuid4())
run=uuid.uuid4().hex[:10];role_code='ROLE_INTEGRATION_FIELD_'+run.upper();user_code='integration-field-'+run;role_name='Integration field '+run;username='integration_field_'+run
journal=pathlib.Path(__file__).with_name('all-actions').joinpath('restricted-fields-'+run+'-journal.json')
cleanup_errors=[];unresolved=[];inflight=None;provision_command=None

def persist():
 journal.parent.mkdir(parents=True,exist_ok=True)
 temporary=journal.with_suffix('.tmp')
 temporary.write_text(json.dumps({'run':run,'role':role,'roleCode':role_code,'user':user,'username':username,'records':created,'pending':pending,'inflight':inflight,'unresolved':unresolved,'cleanupErrors':cleanup_errors,'evidence':evidence},ensure_ascii=False,indent=2)+'\n')
 temporary.replace(journal)

def attempt(label,operation):
 try:return operation()
 except Exception as error:
  cleanup_errors.append({'step':label,'errorType':type(error).__name__});persist();return None

def tracked_call(session,path,body=None,method=None):
 global inflight
 inflight={'path':path,'method':method or ('POST' if body is not None else 'GET'),'commandId':body.get('commandId') if isinstance(body,dict) else None};persist()
 try:status,result=session.call(path,body,method)
 except Exception:
  unresolved.append(dict(inflight));inflight=None;persist();raise
 inflight=None;evidence.append({'path':path,'method':method or ('POST' if body is not None else 'GET'),'status':status});persist()
 return status,result

def check(session,path,body=None,method=None,expected=200):
 status,result=tracked_call(session,path,body,method)
 assert status==expected,(path,status)
 return result
def condition(name,value):return json.dumps({'kind':'equal','attribute':{'namespace':'RESOURCE','name':name},'expected':{'kind':'text','value':value}})
def navchange(additions=[],remove=[],keys=[],removeKeys=[]):
 snap=check(admin,f'/sys/roles/{role}/navigation-grants')
 return check(admin,f'/sys/roles/{role}/navigation-grants',{'commandId':uid(),'expectedRevision':snap['revision'],'catalogRevision':snap['catalogRevision'],'expectedBusinessRevision':snap['businessRevision'],'addKeys':keys,'removeKeys':removeKeys,'businessConditions':additions,'removeBusinessPermissionIds':remove,'explicitBusinessPermissionIds':[a['permissionId'] for a in additions],'sharedScopes':[]},'PUT')
def reviewed(session,path,body,expected):
 status,result=tracked_call(session,path,body)
 if status==409 and isinstance(result,dict) and 'roleAssignmentReview' in result:
  report=result['roleAssignmentReview'];assert report['canConfirm'] and str(report['targetUserId'])==str(user) and {str(x) for x in report['roleIds']}=={str(role)}
  assert all(x['status'] in ['AVAILABLE','CONDITIONAL'] and str(x['targetUserId'])==str(user) and str(x['roleId'])==str(role) for x in report['entries'])
  evidence.append({'review':'explicit scoped source report checked','targetUserId':str(user),'roleId':str(role),'actions':sorted({x['action'] for x in report['entries']})})
  body=dict(body,activationReviewDigest=report['digest']);status,result=tracked_call(session,path,body)
 assert status==expected,(path,status)
 return result
def assignment(action):
 body={'targetUserId':user,'roleIds':[role],'actionType':action,'reason':'integration field authorization acceptance; dedicated data only'}
 # Submission and independent approval both re-evaluate the exact finite scope report.
 result=reviewed(admin,'/platform/role-assignment-requests',body,200);assert len(result)==1
 rid=result[0]['id'];pending.append(rid);persist()
 approved=reviewed(reviewer,f'/platform/role-assignment-requests/{rid}/approve',{'comment':'Dedicated field test only; clean up after acceptance'},200)
 assert approved['status']=='APPLIED',approved
 pending.remove(rid);persist();evidence.append({'assignment':action,'requestId':rid,'status':approved['status']})
def prep(session,verb,data,expected=200):
 command=uid();actor=str(session.actor.get('id',session.actor.get('userId')))
 result=check(session,'/demo/export-usage/prepare/'+verb,{'commandId':command,'input':data,'expectedActorId':actor,'expectedScopeType':'PLATFORM','expectedScopeId':None},expected=expected)
 return command,result
def commit(session,verb,prepared,expected=200):
 command,r=prepared;return check(session,'/demo/export-usage/commit/'+verb,{'commandId':command,'previewId':r['previewId']},expected=expected)
try:
 opts=check(admin,'/sys/permissions/options?keyword=platform%3Ademo%3Ausage&limit=50');ids={r['permissionCode'].split(':')[-1]:str(r['id']) for r in opts}
 role=check(admin,'/sys/roles',{'name':role_name,'code':role_code,'description':'Disposable isolated field authorization acceptance','builtin':False,'enabled':True,'riskLevel':'LOW','approvalMode':'ONE_STEP'},expected=201)['id']
 snap=check(admin,f'/sys/roles/{role}/navigation-grants');nodes={n['key']:n for n in snap['nodes']}
 selected=set()
 for action in ['demo-usage-create','demo-usage-update','demo-usage-view']:
  matches=[n for n in nodes.values() if n.get('actionKey')==action];assert len(matches)==1
  node=matches[0]
  while node:
   selected.add(node['key']);node=nodes.get(node.get('parentKey'))
 required=['usageDate','productCode','productName','planTier','unit','usageQty','unitPrice','amount','currency','billable','status']
 readable=['productCode','productName','description']
 additions=[]
 for verb in ['list','read','create','update']:
  view=check(admin,f'/sys/roles/{role}/permission-grants/{ids[verb]}')
  a={'permissionId':ids[verb],'expectedRevision':view['revision'],'conditionDocument':condition('id','dataset') if verb=='list' else condition('productCode',product)}
  if verb!='list':a['fieldRulesDocument']=json.dumps({'readable':[] if verb=='create' else readable,'writable':required if verb=='create' else ['description'] if verb=='update' else []})
  additions.append(a)
 navchange(additions,keys=sorted(selected))
 password=secrets.token_urlsafe(25);provision_command=uid()
 provision=check(admin,'/platform/user-provisions',{'commandId':provision_command,'username':username,'userCode':user_code,'profile':{'displayName':'Integration field acceptance','email':None,'phone':None},'initialPassword':password},expected=201)
 user=provision['userId'];persist();assignment('GRANT');assigned=True
 tester=Session(username,password)
 definition={'usageDate':'2026-11-05','productCode':product,'productName':'integration restricted fields','planTier':'test','unit':'count','usageQty':1,'unitPrice':1,'amount':1,'currency':'CNY','billable':False,'status':'test'}
 prep(tester,'create',{'definition':dict(definition,apiKey=None)},403)
 prep(tester,'create',{'definition':dict(definition,productCode='RV20261105OUTOFSCOPE')},403)
 result=commit(tester,'create',prep(tester,'create',{'definition':definition}));target=result['mutation']['affectedIds'][0];created.append(target);persist()
 row=check(tester,'/demo/export-usage/'+target);assert 'apiKey' not in row['definition'] and set(row['definition'])<=set(readable)
 prep(tester,'update',{'id':target,'expectedRevision':row['revision'],'definition':{'apiKey':'guess'}},403)
 prep(tester,'update',{'id':target,'expectedRevision':row['revision'],'definition':{'productName':'forbidden'}},403)
 result=commit(tester,'update',prep(tester,'update',{'id':target,'expectedRevision':row['revision'],'definition':{'description':'allowed'}}))
 row=check(tester,'/demo/export-usage/'+target);assert row['definition']['description']=='allowed'
 held=prep(tester,'update',{'id':target,'expectedRevision':row['revision'],'definition':{'description':'must not commit'}})
 navchange(remove=[ids['update']],removeKeys=[n['key'] for n in nodes.values() if n.get('actionKey')=='demo-usage-update'])
 commit(tester,'update',held,403)
 prep(tester,'update',{'id':target,'expectedRevision':row['revision'],'definition':{'description':'must not commit'}},403)
 current=check(tester,'/demo/export-usage/'+target);assert current['revision']==row['revision'] and current['definition']['description']=='allowed'
 evidence.append({'test':'old Cookie revoked edit rejected; independent read preserved','user':user,'role':role,'record':target})
finally:
 # Cleanup steps are independent. A single HTTP/validation failure must not skip later revocation.
 failure=sys.exc_info()[0] is not None
 def clean_row(target):
  row=check(admin,'/demo/export-usage/'+str(target))
  commit(admin,'delete',prep(admin,'delete',{'targets':[{'id':str(target),'revision':row['revision']}]}))
  status,_=admin.call('/demo/export-usage/'+str(target));assert status in (403,404,410)
 for target in list(created):attempt('delete-record-'+str(target),lambda target=target:clean_row(target))
 def cancel_pending():
  if not user:return
  result=check(admin,f'/platform/role-assignment-requests?targetUserId={user}&size=100')
  items=result.get('content',result.get('records',[])) if isinstance(result,dict) else result
  assert isinstance(items,list)
  if isinstance(result,dict):assert int(result.get('totalElements',len(items)))<=len(items),'Approval cleanup page incomplete'
  for request in items:
   if str(request.get('roleId'))==str(role) and request['status']=='PENDING':
    check(admin,f"/platform/role-assignment-requests/{request['id']}/cancel",{},expected=204)
 attempt('cancel-pending-requests',cancel_pending)
 def revoke_actual():
  if not user or not role:return
  roles=check(admin,f'/platform/users/{user}/roles')
  if any(str(item.get('roleId',item.get('id')))==str(role) for item in roles):assignment('REVOKE')
  roles=check(admin,f'/platform/users/{user}/roles')
  assert not any(str(item.get('roleId',item.get('id')))==str(role) for item in roles)
 attempt('revoke-actual-assignment',revoke_actual)
 def clear_role():
  if not role:return
  snap=check(admin,f'/sys/roles/{role}/navigation-grants')
  if snap['businessPermissionIds'] or snap['selectedKeys']:navchange(remove=snap['businessPermissionIds'],removeKeys=snap['selectedKeys'])
  snap=check(admin,f'/sys/roles/{role}/navigation-grants');assert not snap['selectedKeys'] and not snap['businessPermissionIds']
  status,_=admin.call(f'/sys/roles/{role}',method='DELETE')
  if status not in (200,204):
   # Only the same dedicated role may be disabled when immutable approval history retains it.
   current=check(admin,f'/sys/roles/{role}');assert current['code']==role_code
   check(admin,f'/sys/roles/{role}',{'name':role_name,'code':role_code,'description':'Acceptance finished; authorization cleared; audit history retained','builtin':False,'enabled':False,'riskLevel':'LOW','approvalMode':'ONE_STEP'},'PUT',expected=204)
   assert check(admin,f'/sys/roles/{role}')['enabled'] is False
 attempt('clear-and-retire-role',clear_role)
 def delete_user():
  if not user:return
  identity=check(admin,f'/platform/identities/{user}')
  assert identity['definition']['username']==username and not identity['builtin']
  if not identity['deleted']:
   result=check(admin,f'/platform/identities/{user}/deletion',{'commandId':uid(),'expectedRevision':identity['revision']})
   assert result['deleted'] is True
  if 'tester' in globals():assert tester.call('/sys/users/current')[0]==401
 attempt('soft-delete-dedicated-user',delete_user)
 # Unknown HTTP outcome remains explicit; never report cleanup complete solely from local flags.
 if unresolved:cleanup_errors.append({'step':'unresolved-http-outcomes','requests':unresolved})
 evidence.append({'cleanup':'incomplete' if cleanup_errors else 'complete-for-known-resources','user':user,'role':role,'records':created,'acceptanceFailed':failure})
 persist()
 pathlib.Path(__file__).with_name('all-actions').joinpath('restricted-fields-evidence.json').write_text(json.dumps(evidence,ensure_ascii=False,indent=2)+'\n')
 if cleanup_errors and not failure:raise RuntimeError('Cleanup incomplete; inspect sanitized journal '+str(journal))
print('Restricted field and revocation acceptance complete; known test sources and data cleaned')
