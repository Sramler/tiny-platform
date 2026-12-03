"""Additional reviewed self entitlements, NOT authorization conversion or automatic enrollment.
Call apply inside one existing MysqlTransaction; caller alone commits after final authority fence.
"""
import json,hashlib,uuid,sys
from datetime import datetime,timezone
from zoneinfo import ZoneInfo
from pathlib import Path
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
from mysql_transaction import literal
from atomic_conversion import strict_json,document
from condition_projection import validate_native

def digest(v):return hashlib.sha256(document(v).encode()).hexdigest()
def rows(tx,sql):return [strict_json(bytes.fromhex(r).decode()) for r in tx.query(sql)]
def positive(v):
 if not isinstance(v,str) or not v.isdecimal() or str(int(v))!=v or not 0<int(v)<=9223372036854775807:raise ValueError('Canonical stable ID required')
 return int(v)
def snapshot_context(tx,c):
 actor=positive(c['subjectId']);scope=c['scopeType'];sid=None if scope=='PLATFORM' else positive(c['scopeId'])
 if scope not in ('PLATFORM','TENANT') or (scope=='PLATFORM' and c['scopeId'] is not None):raise ValueError('Exact scope required')
 if tx.query(f"SELECT id FROM `user` WHERE id={actor} AND enabled=1 AND account_non_expired=1 AND account_non_locked=1 AND credentials_non_expired=1 FOR UPDATE")!=[str(actor)]:raise ValueError('Current effective human required')
 if sid is not None:
  if tx.query(f"SELECT id FROM tenant WHERE id={sid} AND enabled=1 AND deleted_at IS NULL AND lifecycle_status='ACTIVE' AND (expires_at IS NULL OR expires_at>CURRENT_TIMESTAMP) FOR UPDATE")!=[str(sid)]:raise ValueError('Current effective tenant required')
  member=rows(tx,f"SELECT HEX(JSON_OBJECT('id',id,'status',status,'revision',revision,'joinedAt',joined_at,'leftAt',left_at)) FROM tenant_user WHERE user_id={actor} AND tenant_id={sid} ORDER BY id FOR UPDATE")
  if len(member)!=1 or member[0]['status']!='ACTIVE' or member[0]['leftAt'] is not None:raise ValueError('Current active scope membership required')
 else:
  member=[]
  if tx.query(f"SELECT user_id FROM platform_user_profile WHERE user_id={actor} AND status='ACTIVE' FOR UPDATE")!=[str(actor)]:raise ValueError('Current active platform eligibility required')
 platform_eligibility=[] if sid is not None else rows(tx,f"SELECT HEX(JSON_OBJECT('userId',user_id,'status',status)) FROM platform_user_profile WHERE user_id={actor} FOR UPDATE")
 profile=rows(tx,f"SELECT HEX(JSON_OBJECT('revision',revision,'scopeKey',scope_key)) FROM user_scope_profile WHERE user_id={actor} AND scope_type={literal(scope)} AND "+('tenant_id IS NULL' if sid is None else f'tenant_id={sid}')+' FOR UPDATE')
 if len(profile)!=1:raise ValueError('Exact native profile required')
 material=rows(tx,f"SELECT HEX(JSON_OBJECT('id',id,'generation',credential_generation,'realm',realm_key,'type',authentication_type,'expiry',expires_at,'hasPasswordMaterial',JSON_TYPE(JSON_EXTRACT(authentication_configuration,'$.password'))='STRING','activated',CASE WHEN JSON_TYPE(JSON_EXTRACT(authentication_configuration,'$.activated'))='BOOLEAN' THEN JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.activated')) ELSE NULL END)) FROM user_auth_credential WHERE user_id={actor} AND BINARY authentication_provider=BINARY 'LOCAL' AND authentication_type IN ('PASSWORD','TOTP') ORDER BY id FOR UPDATE")
 policies=rows(tx,f"SELECT HEX(JSON_OBJECT('credentialId',p.credential_id,'scopeKey',p.scope_key,'enabled',p.is_method_enabled)) FROM user_auth_scope_policy p JOIN user_auth_credential c ON c.id=p.credential_id WHERE c.user_id={actor} ORDER BY p.credential_id,p.scope_key FOR UPDATE")
 strong=rows(tx,f"SELECT HEX(JSON_OBJECT('scopeType',scope_type,'scopeId',scope_id,'version',token_version,'notBefore',token_not_before)) FROM user_token_security_state WHERE user_id={actor} ORDER BY scope_type,normalized_scope_id FOR UPDATE")
 return {'subjectId':c['subjectId'],'scopeType':scope,'scopeId':c['scopeId'],'profile':profile,'membership':member,'platformEligibility':platform_eligibility,'materials':material,'scopePolicies':policies,'strong':strong}

def server_now(tx):return datetime.fromisoformat(tx.query('SELECT UTC_TIMESTAMP(6)')[0]).replace(tzinfo=timezone.utc)
def validate_result(tx,result,stored_time_zone):
 civil=server_now(tx).astimezone(ZoneInfo(stored_time_zone)).strftime('%Y-%m-%d %H:%M:%S.%f')
 for e in result['entries']:
  for kind,key in [('ROLE','roleId'),('ASSIGNMENT','assignmentId')]:
   if tx.query(f'SELECT generation FROM pbac_authorization_source_revision WHERE source_kind={literal(kind)} AND source_id={e[key]} FOR UPDATE')!=['1']:raise ValueError('Original entitlement source generation changed')
  if tx.query(f'SELECT id FROM role_assignment WHERE id={e["assignmentId"]} AND status=\'ACTIVE\' AND start_time<={literal(civil)} AND end_time>{literal(civil)} FOR UPDATE')!=[str(e['assignmentId'])]:raise ValueError('Original entitlement assignment no longer current')
  for g in e['grants']:
   if tx.query(f"SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='PERMISSION' AND source_id={g['permissionId']} FOR UPDATE")!=[str(g['permissionGeneration'])]:raise ValueError('Original permission source generation changed')
   for kind in ('ROLE_PERMISSION','CONDITION'):
    if tx.query(f'SELECT generation FROM pbac_authorization_source_revision WHERE source_kind={literal(kind)} AND source_id={g["relationId"]} FOR UPDATE')!=['1']:raise ValueError('Original action source changed')
   actual=tx.query(f'SELECT HEX(condition_document) FROM pbac_grant_condition WHERE role_permission_id={g["relationId"]} FOR UPDATE')
   if len(actual)!=1 or digest(strict_json(bytes.fromhex(actual[0]).decode()))!=g['conditionSha256']:raise ValueError('Original condition changed')
 return result

def apply(tx,intent,plan,snapshot,schemas,authority,fail_after=None):
 if tx.query("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_source_authorization'")!=['0']:raise ValueError('Legacy source provisioning is retired; use unified source authorization commands')
 if intent.get('kind')!='PBAC_HUMAN_SELF_ENTITLEMENT_CHANGE_TICKET' or intent.get('approved') is not True:raise ValueError('Independent additional-entitlement ticket required')
 command=str(uuid.UUID(intent['commandId']));
 if command!=intent['commandId'] or not isinstance(intent['operatorIdentity'],str) or not intent['operatorIdentity'] or len(intent['operatorIdentity'])>100:raise ValueError('Canonical command and real bounded operator required')
 own=tx.query('SELECT CONNECTION_ID(),@@server_uuid,DATABASE()')[0].split('\t');authority.bind_conversion_connection(int(own[0]),own[1]);authority()
 if own[1]!=intent['serverUuid'] or own[2]!=intent['database']:raise ValueError('Wrong reviewed target')
 if tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE')!=['0'] or tx.query('SELECT COUNT(*) FROM pbac_policy_release')!=['0']:raise ValueError('Reviewed head0 bootstrap only')
 if plan['kind']!='NEW_HUMAN_SELF_ENTITLEMENT_NATIVE_CANDIDATE' or digest(plan)!=intent['planSha256'] or digest(snapshot)!=intent['snapshotSha256']:raise ValueError('Exact reviewed additional plan and scope snapshot required')
 if len(plan['entries'])!=intent['reviewedContextCount'] or len(plan['entries'])>32:raise ValueError('Exact finite context count required')
 current=[snapshot_context(tx,c) for c in plan['entries']]
 if any(c['reviewedScopeProofSha256']!=digest(e) for c,e in zip(plan['entries'],current)):raise ValueError('Per-context original evidence digest changed')
 if current!=snapshot:raise ValueError('Current original human/scope/material evidence drifted')
 previous=rows(tx,'SELECT HEX(result_document) FROM pbac_human_self_entitlement_receipt WHERE command_id='+literal(command)+' FOR UPDATE')
 if previous:
  pinned=tx.query('SELECT intent_sha256,plan_sha256,snapshot_sha256 FROM pbac_human_self_entitlement_receipt WHERE command_id='+literal(command))[0].split('\t')
  if pinned!=[digest(intent),digest(plan),digest(snapshot)]:raise ValueError('UUID cannot overwrite or renew original approval')
  result=validate_result(tx,previous[0],intent['storedTimeZone']);authority();return result
 schema={o['action']:o for o in schemas['operations']};result={'commandId':command,'entries':[]};zone=ZoneInfo(intent['storedTimeZone']);now=server_now(tx)
 for c,evidence in zip(plan['entries'],current):
  actor=positive(c['subjectId']);tenant=None if c['scopeType']=='PLATFORM' else positive(c['scopeId'])
  start=datetime.fromisoformat(c['startsAt'].replace('Z','+00:00'));end=datetime.fromisoformat(c['endsAt'].replace('Z','+00:00'))
  if not(start<=now<end) or (end-now).total_seconds()>30*86400:raise ValueError('Explicit finite already-effective entitlement <=30days required')
  civil=lambda i:i.astimezone(zone).strftime('%Y-%m-%d %H:%M:%S')
  code=c['roleCode']
  if tx.query('SELECT id FROM role WHERE BINARY code=BINARY '+literal(code)+' AND tenant_id<=>'+literal(tenant)+' FOR UPDATE'):raise ValueError('Existing role cannot be claimed')
  tx.query('INSERT INTO role(tenant_id,code,name,description,builtin,enabled,role_level) VALUES('+','.join(map(literal,(tenant,code,code,'Reviewed human self entitlement',False,True,c['scopeType'])))+')');role=int(tx.query('SELECT LAST_INSERT_ID()')[0]);grants=[]
  for g in c['grants']:
   if g['action'] not in schema or schema[g['action']]['resource']!=g['resourceType']:raise ValueError('Registered exact SELF action required')
   validate_native(g['conditionDocument'],{a['namespace']+'.'+a['name']:a['type'] for a in schema[g['action']]['attributes']});action=g['action']
   permitted=('platform' if tenant is None else 'system')+':self:'
   if action not in {permitted+a for a in ('profile:read','credential:read','totp:read','totp:setup','totp:activate','totp:revoke')}|{('platform' if tenant is None else 'system')+':user:avatar:read',permitted+'avatar:write',permitted+'avatar:delete','account:login-history:read'}:raise ValueError('No administrative or service action permitted')
   from build_self_entitlement_plan import eq
   expected=[eq('SUBJECT','id','text',str(actor)),{'kind':'same','left':{'namespace':'SUBJECT','name':'id'},'right':{'namespace':'RESOURCE','name':'userId'}},eq('RESOURCE','ownedBySubject','flag',True),eq('RESOURCE','scopeType','text',c['scopeType']),eq('RESOURCE','tenantId','text',str(tenant) if tenant is not None else 'PLATFORM')]
   if action=='account:login-history:read':expected=expected[:2]
   import re
   if not re.fullmatch('[a-f0-9]{64}',c.get('actionEvidenceSha256',{}).get(action,'')):raise ValueError('Per-action affirmative original owner semantic evidence required')
   condition=g['conditionDocument']
   if condition.get('kind')!='all' or condition.get('conditions',[])[:len(expected)]!=expected:raise ValueError('Exact actor/owner/scope self condition required')
   rest=condition['conditions'][len(expected):]
   if ':credential:' not in action and ':totp:' not in action:
    if rest:raise ValueError('Profile has no credential realm fact')
   else:
    if len(rest)!=1 or rest[0].get('kind')!='any' or not rest[0].get('conditions'):raise ValueError('Explicit reviewed realm predicate required')
    reviewed=c['reviewedCredentialRealms']
    if rest[0]['conditions']!=[eq('RESOURCE','credentialRealm','text',r) for r in sorted(set(reviewed))]:raise ValueError('Realm condition differs from review')
    if 'GLOBAL' in reviewed and not(c.get('sharedAcrossScopesConfirmed') is True and c.get('globalMaterialAndTargetScopePolicyProven') is True):raise ValueError('No implicit GLOBAL rights')
    for realm in reviewed:
     if realm not in ('GLOBAL','TENANT:'+str(tenant) if tenant is not None else 'PLATFORM'):raise ValueError('Wrong scope realm')
     material=[m for m in evidence['materials'] if m['realm']==realm and (m['expiry'] is None or datetime.fromisoformat(m['expiry']).replace(tzinfo=zone).astimezone(timezone.utc)>now)]
     valid_password=[m for m in material if m['type']=='PASSWORD' and m['hasPasswordMaterial']]
     valid_totp=[m for m in material if m['type']=='TOTP' and m['activated']=='true']
     material=valid_password if ':credential:' in action else valid_password+valid_totp
     if not material:raise ValueError('No current enabled nonrevoked unexpired original realm authority')
     if not any(p['credentialId'] in {m['id'] for m in material} and p['scopeKey']==('TENANT:'+str(tenant) if tenant is not None else 'PLATFORM') and p['enabled'] for p in evidence['scopePolicies']):raise ValueError('Current target scope credential policy required')
   permissions=tx.query('SELECT id FROM permission WHERE BINARY permission_code=BINARY '+literal(action)+' AND tenant_id<=>'+literal(tenant)+' AND enabled=1 ORDER BY id FOR UPDATE')
   if len(permissions)!=1:raise ValueError('Exact already registered scope permission required; no definition inference')
   permission=int(permissions[0]);tx.query('INSERT INTO role_permission(tenant_id,role_id,permission_id) VALUES('+','.join(map(literal,(tenant,role,permission)))+')');relation=int(tx.query('SELECT LAST_INSERT_ID()')[0])
   tx.query('INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES('+str(relation)+','+literal(document(g['conditionDocument']))+',0)')
   permission_generation=tx.query(f"SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='PERMISSION' AND source_id={permission} FOR UPDATE")
   if len(permission_generation)!=1:raise ValueError('Explicit native permission generation required')
   grants.append({'action':action,'permissionGeneration':int(permission_generation[0]),'permissionId':permission,'relationId':relation,'conditionSha256':digest(g['conditionDocument'])})
  tx.query('INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_by,granted_at) VALUES('+','.join(map(literal,('USER',actor,role,tenant,c['scopeType'],tenant,'ACTIVE',civil(start),civil(end),None,civil(now))))+')');assignment=int(tx.query('SELECT LAST_INSERT_ID()')[0]);result['entries'].append({'subjectId':actor,'scopeType':c['scopeType'],'scopeId':tenant,'roleId':role,'assignmentId':assignment,'grants':grants})
  if fail_after=='source':raise RuntimeError('Owned injected source failure')
 detail={'kind':'NEW_HUMAN_SELF_ENTITLEMENT','operatorIdentity':intent['operatorIdentity'],'runtimeActorFabricated':False,'commandId':command,'intentSha256':digest(intent),'planSha256':digest(plan),'snapshotSha256':digest(snapshot),'result':result}
 tx.query('INSERT INTO authorization_audit_log(event_type,actor_user_id,scope_type,module,resource_permission,event_detail,result) VALUES('+','.join(map(literal,('PBAC_HUMAN_SELF_ENTITLEMENT',None,'PLATFORM','offline-self-entitlement','FINITE_SELF_BATCH',document(detail),'SUCCESS')))+')')
 if fail_after=='audit':raise RuntimeError('Owned injected audit failure')
 tx.query('INSERT INTO pbac_human_self_entitlement_receipt(command_id,intent_sha256,snapshot_sha256,plan_sha256,operator_identity,target_document,result_document,created_at) VALUES('+','.join(map(literal,(command,digest(intent),digest(snapshot),digest(plan),intent['operatorIdentity'],document({k:intent[k] for k in ('database','serverUuid','deploymentUid','writerFreezeSha256')}),document(result),now.strftime('%Y-%m-%d %H:%M:%S.%f'))))+')')
 if fail_after=='receipt':raise RuntimeError('Owned injected receipt failure')
 validate_result(tx,result,intent['storedTimeZone']);authority()
 if server_now(tx)>=min(datetime.fromisoformat(c['endsAt'].replace('Z','+00:00')) for c in plan['entries']):raise ValueError('Entitlement expired before commit')
 # permissionsVersion is computed from assignments/definitions/conditions+source generations,
 # so these atomic writes change its canonical source fingerprint; never mutate token versions.
 return result
