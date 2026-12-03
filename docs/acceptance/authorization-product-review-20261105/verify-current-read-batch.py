#!/usr/bin/env python3
"""Explicit read-only route allowlist. Existing actor/objects; no grant, account or business writes."""
import json,os,pathlib,re,urllib.parse,datetime
from http_session import Session
base=pathlib.Path(__file__).resolve().parent/'all-actions'
matrix=json.loads((base/'current-after-500/matrix.json').read_text())
allowed=[(re.compile('^'+re.escape(binding[2]).replace(r'\{\}',r'[^/]+')+'$'),row['action']) for row in matrix for binding in row['httpBindings'] if binding[:2]==['PLATFORM','GET']]
# IDs confirmed by read-only tiny_web snapshot current-dedicated-assets.tsv.
paths=['/sys/roles?page=0&size=5','/sys/roles/1040','/sys/roles/1040/permissions','/sys/roles/1040/navigation-grants',
 '/sys/menus?page=0&size=5','/sys/menus/295/api-dependencies','/sys/menus/295/usage-references','/sys/menus/295/requirements',
 '/sys/ui-actions?page=0&size=5','/sys/ui-actions/330','/sys/ui-actions/330/api-dependencies','/sys/ui-actions/330/requirements',
 '/sys/api-endpoints?page=0&size=5','/sys/api-endpoints/11','/sys/api-endpoints/11/dependents','/sys/api-endpoints/11/requirements','/sys/api-endpoints/11/operation-verification',
 '/platform/scheduling/chains?page=0&size=5','/platform/scheduling/tasks?page=0&size=5','/platform/scheduling/executors',
 '/platform/dict/types?page=0&size=5','/platform/dict/items?page=0&size=5']
session=Session(os.environ['ACCEPTANCE_USERNAME'],os.environ['ACCEPTANCE_PASSWORD'])
assert str(session.actor.get('id',session.actor.get('userId')))=='1481'
rows=[]
journal=base/('current-read-batch-'+datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')+'.json')
verification_action=None
for path in paths:
 if path=='/sys/api-endpoints/11/operation-verification':
  assert verification_action, 'API 11 must expose one registered platform action before reading its security configuration'
  path+='?'+urllib.parse.urlencode({'action':verification_action})
 route=urllib.parse.urlsplit(path).path;matches=sorted({action for pattern,action in allowed if pattern.fullmatch(route)})
 assert matches,('Route not registered',route)
 status,body=session.call(path,method='GET')
 if path=='/sys/api-endpoints/11' and status==200:
  actions={v['platformOperation']['action'] for v in body.get('httpResource',{}).get('variants',[]) if v.get('platformOperation',{}).get('status')=='REGISTERED'}
  assert len(actions)==1, ('API 11 platform action ambiguous',sorted(actions))
  verification_action=next(iter(actions))
 rows.append({'path':path,'method':'GET','status':status,'actions':matches,'outcome':'READ_RESPONSE_OBSERVED' if status==200 else 'GAP_REQUIRES_INVESTIGATION','responseKind':type(body).__name__,'count':len(body.get('content',body.get('items',[]))) if isinstance(body,dict) else (len(body) if isinstance(body,list) else None),'errorCode':body.get('code') if status!=200 and isinstance(body,dict) else None})
 evidence=json.dumps(rows,ensure_ascii=False,indent=2)+'\n'
 journal.write_text(evidence)
 (base/'current-read-batch.json').write_text(evidence)
print(json.dumps({'requests':len(rows),'success':sum(row['status']==200 for row in rows),'gaps':[{'path':row['path'],'status':row['status']} for row in rows if row['status']!=200]},ensure_ascii=False))
