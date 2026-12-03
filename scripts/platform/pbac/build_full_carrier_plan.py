"""Build finite source-specific carrier review inputs; never applies or grants authority.

All original grouped formulas and primary-only carriers remain digest-bound.
The output is an execution review candidate until the complete locked source,
forward carrier declarations and actual runtime artifacts are rechecked.
"""
import json,hashlib,os,sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent))
from carrier_formula import carrier_scope
if len(sys.argv)!=8:raise ValueError('Capture, actual HTTP, explicit-scope HTTP review, menu review, UI review, extra-menu review, restricted output required')
capture,http,http_review,menu_review,ui_review,extra_menu_review,output=map(Path,sys.argv[1:])
def read(p):return json.loads(Path(p).read_text())
def sha(p):return hashlib.sha256(Path(p).read_bytes()).hexdigest()
review=read(http_review)
if review['capturedCarrierSha256']!=sha(capture) or review['actualRuntimeSha256']!=sha(http):raise ValueError('Actual HTTP/carrier review artifact drift')
if read(ui_review)['captureSha256']!=sha(capture):raise ValueError('UI original capture drift')
s=read(capture)['relations'];preview=review['entries'];menu=read(menu_review)['entries'];ui=read(ui_review)['entries']
plan=[];pending=[]; permission_codes={p['id']:p['permission_code'] for p in s['permission']}
def add(ns,c,reqs,actions,evidence,marker=None):
 for pid in sorted({x['permission_id'] for x in reqs}):
  item=dict(carrierNamespace=ns,carrierId=c['id'],sourcePermissionId=pid,targetActions=actions,semanticEvidenceSha256=evidence)
  if marker:item[marker]=True
  plan.append(item)
for x in ui:add('ui_action',x['originalCarrier'],x['originalRequirements'],[],x['semanticEvidenceSha256'])
extra=read(extra_menu_review)['entries'];menu += [x for x in extra if x['disposition']!='AUTHENTICATION_PAGE_NO_BUSINESS_ALLOW'];bykey={(x['scopeType'],x.get('path',x['originalCarrier']['path'])):x for x in menu}
for c in s['menu']:
 if not c['enabled']:continue
 req=[x for x in s['menu_permission_requirement'] if x['menu_id']==c['id']]
 if not req and c['required_permission_id'] is not None:req=[dict(permission_id=c['required_permission_id'],requirement_group=0,negated=False,sort_order=0)]
 if not req:continue
 m=bykey.get((carrier_scope(c),c.get('path')))
 if m is None:pending.append(dict(namespace='menu',carrierId=c['id'],reason='EXACT_PAGE_DEPENDENCY_REVIEW_REQUIRED'));continue
 marker='structuralDirectory' if m['disposition']=='STRUCTURAL_DIRECTORY' else None
 add('menu',c,req,m['targetActions'],m['semanticEvidenceSha256'],marker)
for x in preview:
 c=x['originalCarrier']; req=x['originalRequirements']
 if not req:continue
 if x['status']=='REQUIRES_EXPLICIT_PROTOCOL_REVIEW' and x['protocolClassification']=='AUTHENTICATED_SESSION_CONTROL' and c['uri']=='/sys/users/current/active-scope' and c['method']=='POST':
  add('api_endpoint',c,req,[],sha(http),'authenticationProtocol');continue
 # Actual pre-DDL misses must be reconciled with the authoritative forward migration.
 if x['status']!='EXACT_NATIVE_BINDING':
  if x['status'] in {'NO_CURRENT_EXACT_HANDLER','NO_NATIVE_BINDING_IN_CARRIER_SCOPE'} and c['uri'].split('/')[1] in {'scheduling','sys','demo','process','export','platform','console'}:
   proof=hashlib.sha256(json.dumps(dict(runtime=sha(http),carrier=c,requirements=req,reason=x['status'],scopeAuthority='EXPLICIT_RESOURCE_LEVEL',protocolExcluded=True),sort_keys=True).encode()).hexdigest()
   add('api_endpoint',c,req,[],proof)
  else:pending.append(dict(namespace='api_endpoint',carrierId=c['id'],reason='EXPLICIT_PROTOCOL_REVIEW_REQUIRED',status=x['status']))
  continue
 if max(len({a['permission_id'] for a in req if a['requirement_group']==g}) for g in {a['requirement_group'] for a in req})>1:
  expected={'/platform/tenants/{tenantId}/users':'platform:tenant:user:list','/platform/tenants/{tenantId}/users/{userId}':'platform:tenant:user:view'}
  replacements={'system:tenant:list':'platform:tenant:list','system:tenant:view':'platform:tenant:view','system:user:list':expected.get(c['uri'])}
  if carrier_scope(c)!='PLATFORM' or c['method']!='GET' or c['uri'] not in expected or any(permission_codes[a['permission_id']] not in replacements for a in req):
   pending.append(dict(namespace='api_endpoint',carrierId=c['id'],reason='DISTINCT_ORIGINAL_CAPABILITIES_REQUIRE_INDEPENDENT_FINITE_FORMULA'));continue
  for pid in sorted({a['permission_id'] for a in req}):
   code=permission_codes[pid]
   proof=hashlib.sha256(json.dumps(dict(runtime=sha(http),carrier=c,originalRequirements=req,sourceCode=code,targetAction=replacements[code],formulaHandling='OR_OF_AND_TERMS_RETAINED_INDEPENDENTLY'),sort_keys=True).encode()).hexdigest()
   add('api_endpoint',c,[a for a in req if a['permission_id']==pid],[replacements[code]],proof)
  continue
 add('api_endpoint',c,req,[x['binding']['action']],hashlib.sha256(json.dumps(dict(runtime=sha(http),carrier=c,requirements=req,binding=x['binding']),sort_keys=True).encode()).hexdigest())
out=dict(schemaVersion=1,applyAllowed=False,captureSha256=sha(capture),runtimeSha256=sha(http),carrierTargets=plan,unresolved=pending,authenticationProtocolRuntime=dict(snapshot=read(http),sha256=None))
from authority_snapshot import digest
out['authenticationProtocolRuntime']['sha256']=digest(out['authenticationProtocolRuntime']['snapshot'])
p=output
p.write_text(json.dumps(out,ensure_ascii=False,indent=2));os.chmod(p,0o600)
from collections import Counter
print('Exact reviewed clause projections:',len(plan),'Unresolved carrier reconciliation:',dict(Counter(x['reason'] for x in pending)))
