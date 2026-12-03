"""Reviewed additional human entitlement candidate only. Never writes DB or invents subjects."""
import json,hashlib,sys,stat
from pathlib import Path

def eq(ns,name,kind,value):return {'kind':'equal','attribute':{'namespace':ns,'name':name},'expected':{'kind':kind,'value':value}}
def require(condition,reason):
 if not condition:raise ValueError(reason)
def build(review):
 if review.get('kind')!='NEW_HUMAN_SELF_ENTITLEMENT' or review.get('approved') is not True:raise ValueError('Separate reviewed human entitlement approval required')
 entries=[];seen=set()
 for c in review['contexts']:
  actor=c['subjectId'];scope=c['scopeType'];sid=c['scopeId'];require(isinstance(actor,str) and actor.isdecimal() and int(actor)>0,'Exact reviewed SELF candidate contract required')
  require(scope in ('TENANT','PLATFORM') and ((scope=='TENANT' and isinstance(sid,str) and sid.isdecimal() and int(sid)>0)or(scope=='PLATFORM' and sid is None)),'Exact reviewed SELF candidate contract required')
  identity=(actor,scope,sid);require(identity not in seen,'Exact reviewed SELF candidate contract required');seen.add(identity)
  require(c['currentHumanEnabled'] is True and c['currentScopeEffective'] is True and c['profileExists'] is True,'Exact reviewed SELF candidate contract required')
  require(c['startsAt']<c['endsAt'],'Exact reviewed SELF candidate contract required');prefix='platform' if scope=='PLATFORM' else 'system'
  allowed={prefix+':self:'+a for a in ('profile:read','credential:read','totp:read','totp:setup','totp:activate','totp:revoke')}
  allowed|={prefix+':user:avatar:read',prefix+':self:avatar:write',prefix+':self:avatar:delete','account:login-history:read'}
  require(c['actions'] and len(set(c['actions']))==len(c['actions']) and set(c['actions'])<=allowed,'Exact reviewed SELF candidate contract required')
  grants=[]
  for action in c['actions']:
   conditions=[eq('SUBJECT','id','text',actor),{'kind':'same','left':{'namespace':'SUBJECT','name':'id'},'right':{'namespace':'RESOURCE','name':'userId'}},eq('RESOURCE','ownedBySubject','flag',True),eq('RESOURCE','scopeType','text',scope),eq('RESOURCE','tenantId','text',sid if sid is not None else 'PLATFORM')]
   resource='scoped-user-avatar' if ':avatar:' in action else 'self-login-event' if action=='account:login-history:read' else 'native-identity'
   if action=='account:login-history:read':conditions=conditions[:2]
   if ':credential:' in action or ':totp:' in action:
    realms=c['reviewedCredentialRealms'];require(realms,'Exact reviewed SELF candidate contract required')
    exact='PLATFORM' if scope=='PLATFORM' else 'TENANT:'+sid
    require(set(realms)<= {'GLOBAL',exact},'Exact reviewed SELF candidate contract required')
    if 'GLOBAL' in realms:require(c.get('sharedAcrossScopesConfirmed') is True and c.get('globalMaterialAndTargetScopePolicyProven') is True,'Exact reviewed SELF candidate contract required')
    conditions.append({'kind':'any','conditions':[eq('RESOURCE','credentialRealm','text',r) for r in sorted(set(realms))]})
   grants.append({'action':action,'resourceType':resource,'conditionDocument':{'kind':'all','conditions':conditions}})
  code='SELF_'+hashlib.sha256(json.dumps(identity,separators=(',',':')).encode()).hexdigest()[:24].upper()
  entries.append({'subjectId':actor,'scopeType':scope,'scopeId':sid,'roleCode':code,'defaultRole':False,'startsAt':c['startsAt'],'endsAt':c['endsAt'],'grants':grants,'reviewedScopeProofSha256':c['scopeProofSha256'],'reviewedCredentialRealms':c.get('reviewedCredentialRealms',[]),'sharedAcrossScopesConfirmed':c.get('sharedAcrossScopesConfirmed',False),'globalMaterialAndTargetScopePolicyProven':c.get('globalMaterialAndTargetScopePolicyProven',False),'actionEvidenceSha256':c.get('actionEvidenceSha256',{})})
 return {'kind':'NEW_HUMAN_SELF_ENTITLEMENT_NATIVE_CANDIDATE','not417Conversion':True,'futureSubjectsIncluded':False,'applyAllowed':False,'requiresOfficialRegistryCodecValidation':True,'requiresSameEmfMandatoryAuditAndAuthorityFence':True,'entries':entries,'reviewSha256':hashlib.sha256(json.dumps(review,sort_keys=True,separators=(',',':')).encode()).hexdigest()}
if __name__=='__main__':
 p=Path(sys.argv[1]);require(not p.is_symlink() and stat.S_ISREG(p.stat().st_mode) and not p.stat().st_mode&0o077,'Exact reviewed SELF candidate contract required')
 result=build(json.loads(p.read_text()));o=Path(sys.argv[2]);require(not o.exists(),'Exact reviewed SELF candidate contract required');o.write_text(json.dumps(result,indent=2)+'\n');o.chmod(0o600)
