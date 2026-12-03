#!/usr/bin/env python3
"""Explicit disposable demo CRUD acceptance via normal Session/CSRF API; no grants or account changes."""
import urllib.request as u,urllib.parse as p,urllib.error as e,http.cookiejar,json,os,uuid,pathlib
class NoRedirect(u.HTTPRedirectHandler):
 def redirect_request(self,*a,**k):return None
op=u.build_opener(u.ProxyHandler({}),u.HTTPCookieProcessor(http.cookiejar.CookieJar()),NoRedirect())
base='http://localhost:9000';proof=[]
def request(path,body=None,method=None):
 headers={'Accept':'application/json'}
 if body is not None:
  csrf=json.load(op.open(base+'/csrf'));headers[csrf['headerName']]=csrf['token'];headers['Content-Type']='application/json'
 try:
  r=op.open(u.Request(base+path,data=None if body is None else json.dumps(body).encode(),headers=headers,method=method),timeout=45)
  content=r.read();return r.status,json.loads(content) if content else None
 except e.HTTPError as err:
  raw=err.read()
  try:detail=json.loads(raw)
  except Exception:detail={}
  return err.code,detail
csrf=json.load(op.open(base+'/csrf'))
form={'username':os.environ['ACCEPTANCE_USERNAME'],'password':os.environ['ACCEPTANCE_PASSWORD'],'authenticationProvider':'LOCAL','authenticationType':'PASSWORD','redirect':'/',csrf['parameterName']:csrf['token']}
try:op.open(u.Request(base+'/auth/login',data=p.urlencode(form).encode()))
except e.HTTPError as err:
 if err.code!=302 or p.urlsplit(err.headers.get('Location','')).path!='/':raise RuntimeError('Normal login did not complete; no MFA bypass')
status,actor=request('/sys/users/current');assert status==200 and actor['activeScopeType']=='PLATFORM'
actorid=str(actor.get('userId',actor.get('id')));assert actorid=='1481'
def prepare(verb,data):
 command=str(uuid.uuid4());status,result=request('/demo/export-usage/prepare/'+verb,{'commandId':command,'input':data,'expectedActorId':actorid,'expectedScopeType':'PLATFORM','expectedScopeId':None})
 proof.append({'stage':'prepare-'+verb,'status':status})
 return command,status,result
def write(verb,data):
 command,status,result=prepare(verb,data);assert status==200, (verb,status,result.get('detail'))
 status,committed=request('/demo/export-usage/commit/'+verb,{'commandId':command,'previewId':result['previewId']})
 proof.append({'stage':'commit-'+verb,'status':status});assert status==200,(verb,status,committed.get('detail'));return committed['mutation']
product='RV20261031DEMOAUTH';query='/demo/export-usage?page=0&size=100&productCode='+product
status,before=request(query);assert status==200
original={r['id'] for r in before['rows']};target=None
try:
 definition={'usageDate':'2026-11-05','productCode':product,'productName':'integration-field-496','planTier':'test','unit':'count','usageQty':1,'unitPrice':1,'amount':1,'currency':'CNY','billable':False,'status':'test'}
 bad=dict(definition,productCode='RV20261105OUTOFSCOPE');_,status,_=prepare('create',{'definition':bad});assert status==403
 receipt=write('create',{'definition':definition});target=receipt['affectedIds'][0];assert target not in original
 status,row=request('/demo/export-usage/'+target);assert status==200 and row['definition']['productName']==definition['productName'];assert row['definition'].get('apiKey') is None
 proof.append({'stage':'read-created','status':status,'id':target,'revision':row['revision']})
 receipt=write('update',{'id':target,'expectedRevision':row['revision'],'definition':{'description':'integration-field-496-updated'}})
 status,row=request('/demo/export-usage/'+target);assert status==200 and row['definition']['description']=='integration-field-496-updated'
 _,status,_=prepare('update',{'id':target,'expectedRevision':row['revision'],'definition':{'productCode':'RV20261105OUTOFSCOPE'}});assert status==403
 status,unchanged=request('/demo/export-usage/'+target);assert status==200 and unchanged['revision']==row['revision'] and unchanged['definition']['productCode']==product
 proof.append({'stage':'denial-readback-unchanged','status':status,'revision':row['revision']})
finally:
 if target:
  status,row=request('/demo/export-usage/'+target);assert status==200,'Cleanup read failed'
  write('delete',{'targets':[{'id':target,'revision':row['revision']}]})
 status,after=request(query);assert status==200 and {r['id'] for r in after['rows']}==original
 proof.append({'stage':'cleanup','status':status,'remainingOriginalIdsUnchanged':True})
 pathlib.Path(__file__).with_name('all-actions').joinpath('demo-http-evidence.json').write_text(json.dumps(proof,indent=2)+'\n')
print(json.dumps(proof))
