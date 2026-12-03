"""Create/clean one unassigned UI resource through the same formal Session APIs."""
import json,os,sys
from pathlib import Path
here=Path(__file__).resolve().parent
sys.path.insert(0,str(here.parent/'authorization-product-review-20261105'))
from http_session import Session
s=Session('platform_admin',os.environ['ACCEPTANCE_PASSWORD'])
def call(path,body=None,method=None,expected=200):
 code,data=s.call(path,body,method)
 if code!=expected:raise RuntimeError((path,code,data))
 return data
file=here/'ui-fixture.json'
if sys.argv[1]=='create':
 name='rv20261106-action-relation-ui'
 assert not call('/sys/menus?name='+name)
 src=next(r for r in call('/sys/menus?parentId=322&name=export-test-data') if int(r['id'])==306)
 resource=call('/sys/menus',{'definition':{'name':name,'title':'RV20261106 关联页面验收','url':'/'+name,'icon':None,'showIcon':False,'sort':9999,'component':src['component'],'redirect':None,'hidden':True,'keepAlive':False,'type':1,'parentId':None,'enabled':True,'presentation':'PAGE'}},'POST')
 rid=int(resource['id']);file.write_text(json.dumps({'id':rid,'name':name,'cleaned':False},indent=2)+'\n')
 req=call('/sys/api-endpoints/22167/requirements')
 pid=int(next(x['requiredPermissionId'] for x in req['values'] if x['permissionCode']=='platform:demo:usage:update'))
 root=f'/sys/menus/{rid}'
 state=call(root+'/requirements')
 call(root+'/requirements',{'expectedRevision':state['revision'],'values':[{'requiredPermissionId':pid,'group':0,'negated':False}]},'PUT',204)
 state=call(root+'/api-dependencies')
 call(root+'/api-dependencies',{'expectedRevision':state['revision'],'declared':True,'links':[{'apiEndpointId':22167,'purpose':'EXECUTE','authorizationRelation':'CURRENT_ACTION','businessAction':'platform:demo:usage:update'}]},'PUT',204)
 print({'id':rid,'name':name})
elif sys.argv[1]=='cleanup':
 fixture=json.loads(file.read_text());root=f"/sys/menus/{fixture['id']}"
 assert any(int(row['id'])==fixture['id'] for row in call('/sys/menus?name='+fixture['name']))
 for tail,payload in [('/api-dependencies',{'declared':True,'links':[]}),('/requirements',{'values':[]})]:
  state=call(root+tail);call(root+tail,{'expectedRevision':state['revision'],**payload},'PUT',204)
 call(root,method='DELETE',expected=204)
 assert not call('/sys/menus?name='+fixture['name'])
 fixture['cleaned']=True;file.write_text(json.dumps(fixture,indent=2)+'\n');print({'cleaned':True})
else:raise ValueError('create or cleanup required')
