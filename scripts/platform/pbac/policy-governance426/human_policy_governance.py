"""Independent NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT; no conversion or enrollment.
Caller owns one RR transaction and commits only after the final live authority fence.
"""
import sys,json,uuid,re,hashlib
from pathlib import Path
from datetime import datetime,timezone
from zoneinfo import ZoneInfo
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
sys.path.insert(0,str(ROOT/'scripts/platform/pbac/human-self'))
from human_self_entitlement import snapshot_context,server_now,positive,rows,validate_result
from atomic_conversion import document,strict_json
from mysql_transaction import literal
from condition_projection import validate_native

def digest(v):return hashlib.sha256(document(v).encode()).hexdigest()
def eq(actor):return {'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':str(actor)}}
def checked_plan(plan,schemas):
 if plan.get('kind')!='NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT' or len(plan.get('entries',[]))!=2:raise ValueError('Exactly two explicit governance subjects required')
 actions={'PROPOSER':{'platform:policy:propose','platform:policy:read'},'REVIEWER':{'platform:policy:approve','platform:policy:read'}};seen=set();ids=set();codes=set();by={o['action']:o for o in schemas['operations']}
 for e in plan['entries']:
  actor=positive(e['subjectId']);kind=e['governanceRole']
  if kind not in actions or kind in seen or actor in ids:raise ValueError('Distinct proposer and reviewer required')
  seen.add(kind);ids.add(actor)
  if e['scopeType']!='PLATFORM' or e['scopeId']is not None:raise ValueError('Only exact PLATFORM governance')
  code=e['roleCode']
  if not re.fullmatch('policy-governance-[a-z0-9-]{1,60}',code) or code in codes:raise ValueError('Explicit independent non-default governance role required')
  codes.add(code)
  if {g['action']for g in e['grants']}!=actions[kind] or len(e['grants'])!=2:raise ValueError('Only reviewed propose/read or approve/read')
  for g in e['grants']:
   op=by.get(g['action'])
   if not op or op['resource']!=g['resourceType']:raise ValueError('Registered governance action and resource required')
   if g['conditionDocument']!=eq(actor):raise ValueError('Exact finite subject condition required')
   validate_native(g['conditionDocument'],{a['namespace']+'.'+a['name']:a['type']for a in op['attributes']})
  start=datetime.fromisoformat(e['startsAt'].replace('Z','+00:00'));end=datetime.fromisoformat(e['endsAt'].replace('Z','+00:00'))
  if start.tzinfo is None or end.tzinfo is None or start.microsecond or end.microsecond or not 0<(end-start).total_seconds()<=30*86400:raise ValueError('Explicit finite second-precision governance lifetime')
 return by

def current_context(tx,e,zone):
 proof=snapshot_context(tx,e);now=server_now(tx)
 # Require original current material + explicit target policy; do not mint authentication facts.
 material=[m for m in proof['materials']if m['type']=='PASSWORD' and m['hasPasswordMaterial']and m['generation']>0 and (m['realm']=='PLATFORM' or m['realm']=='GLOBAL' and e.get('globalRealmSharingReviewed')is True)and(m['expiry']is None or datetime.fromisoformat(m['expiry']).replace(tzinfo=zone).astimezone(timezone.utc)>now)]
 if not any(p['enabled']and p['scopeKey']=='PLATFORM'and p['credentialId']in{m['id']for m in material}for p in proof['scopePolicies']):raise ValueError('Current explicit PLATFORM realm/password policy required')
 if not {'GLOBAL','PLATFORM'}<={s['scopeType']for s in proof['strong']} or not all(s['version']>0 and s['notBefore']is not None for s in proof['strong']if s['scopeType']in('GLOBAL','PLATFORM')):raise ValueError('Current original GLOBAL and PLATFORM strong state required')
 return proof

def apply(tx,intent,plan,snapshot,schemas,authority,fail_after=None):
 if tx.query("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_source_authorization'")!=['0']:raise ValueError('Legacy source provisioning is retired; use unified source authorization commands')
 checked_plan(plan,schemas)
 if intent.get('kind')!='PBAC_HUMAN_POLICY_GOVERNANCE_CHANGE_TICKET' or intent.get('approved')is not True:raise ValueError('Independent explicit governance review required')
 command=str(uuid.UUID(intent['commandId']))
 if command!=intent['commandId'] or not isinstance(intent.get('operatorIdentity'),str)or not 0<len(intent['operatorIdentity'])<=100:raise ValueError('Canonical UUID and real operator required')
 for key in('semanticReviewSha256','schemaSha256','writerFreezeSha256'):
  if not re.fullmatch('[a-f0-9]{64}',intent.get(key,'')):raise ValueError('Explicit immutable review pins required')
 if intent['schemaSha256']!=digest(schemas) or intent['planSha256']!=digest(plan)or intent['snapshotSha256']!=digest(snapshot):raise ValueError('Reviewed evidence mismatch')
 own=tx.query('SELECT CONNECTION_ID(),@@server_uuid,DATABASE()')[0].split('\t');authority.bind_conversion_connection(int(own[0]),own[1]);authority()
 if own[1]!=intent['serverUuid']or own[2]!=intent['database']:raise ValueError('Wrong target')
 if tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE')!=['0']or tx.query('SELECT COUNT(*) FROM pbac_policy_release')!=['0']:raise ValueError('First-release governance provision head0 only')
 zone=ZoneInfo(intent['storedTimeZone']);current=[current_context(tx,e,zone)for e in plan['entries']]
 if current!=snapshot or any(e['scopeProofSha256']!=digest(c)for e,c in zip(plan['entries'],current)):raise ValueError('Original scope/material/strong evidence drifted')
 previous=rows(tx,'SELECT HEX(result_document) FROM pbac_human_policy_governance_receipt WHERE command_id='+literal(command)+' FOR UPDATE')
 if previous:
  pins=tx.query('SELECT intent_sha256,plan_sha256,snapshot_sha256 FROM pbac_human_policy_governance_receipt WHERE command_id='+literal(command))[0].split('\t')
  if pins!=[digest(intent),digest(plan),digest(snapshot)]:raise ValueError('UUID cannot overwrite or renew governance review')
  result=validate_result(tx,previous[0],intent['storedTimeZone']);authority();return result
 result={'commandId':command,'sourceKind':'NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT','entries':[]};now=server_now(tx)
 for e in plan['entries']:
  actor=positive(e['subjectId']);start=datetime.fromisoformat(e['startsAt'].replace('Z','+00:00'));end=datetime.fromisoformat(e['endsAt'].replace('Z','+00:00'))
  if not start<=now<end:raise ValueError('Current finite governance assignment required')
  if tx.query('SELECT id FROM role WHERE tenant_id IS NULL AND BINARY code=BINARY '+literal(e['roleCode'])+' FOR UPDATE'):raise ValueError('Existing role cannot be claimed')
  tx.query('INSERT INTO role(tenant_id,code,name,description,builtin,enabled,role_level) VALUES(NULL,'+literal(e['roleCode'])+','+literal(e['roleCode'])+",'Explicit independent policy governance',FALSE,TRUE,'PLATFORM')");role=int(tx.query('SELECT LAST_INSERT_ID()')[0]);grants=[]
  for g in e['grants']:
   permissions=tx.query('SELECT id FROM permission WHERE tenant_id IS NULL AND enabled=1 AND BINARY permission_code=BINARY '+literal(g['action'])+' ORDER BY id FOR UPDATE')
   if len(permissions)!=1:raise ValueError('Exactly one existing native permission required')
   permission=int(permissions[0]);generation=tx.query("SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='PERMISSION' AND source_id="+str(permission)+' FOR UPDATE')
   if len(generation)!=1:raise ValueError('Current permission generation required')
   tx.query('INSERT INTO role_permission(tenant_id,role_id,permission_id)VALUES(NULL,'+str(role)+','+str(permission)+')');edge=int(tx.query('SELECT LAST_INSERT_ID()')[0]);tx.query('INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision)VALUES('+str(edge)+','+literal(document(g['conditionDocument']))+',0)')
   grants.append({'action':g['action'],'resourceType':g['resourceType'],'permissionId':permission,'permissionGeneration':int(generation[0]),'relationId':edge,'conditionSha256':digest(g['conditionDocument'])})
  civil=lambda dt:dt.astimezone(zone).strftime('%Y-%m-%d %H:%M:%S')
  tx.query('INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_by,granted_at)VALUES('+','.join(map(literal,('USER',actor,role,None,'PLATFORM',None,'ACTIVE',civil(start),civil(end),None,civil(now))))+')');assignment=int(tx.query('SELECT LAST_INSERT_ID()')[0]);result['entries'].append({'subjectId':actor,'scopeType':'PLATFORM','scopeId':None,'governanceRole':e['governanceRole'],'roleId':role,'assignmentId':assignment,'grants':grants})
  if fail_after=='source':raise RuntimeError('Owned injected source failure')
 detail={'kind':'NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT','operatorIdentity':intent['operatorIdentity'],'runtimeActorFabricated':False,'commandId':command,'intentSha256':digest(intent),'planSha256':digest(plan),'snapshotSha256':digest(snapshot),'result':result}
 tx.query('INSERT INTO authorization_audit_log(event_type,actor_user_id,scope_type,module,resource_permission,event_detail,result)VALUES('+','.join(map(literal,('PBAC_HUMAN_POLICY_GOVERNANCE',None,'PLATFORM','offline-policy-governance','FINITE_GOVERNANCE_BATCH',document(detail),'SUCCESS')))+')')
 if fail_after=='audit':raise RuntimeError('Owned injected audit failure')
 tx.query('INSERT INTO pbac_human_policy_governance_receipt(command_id,intent_sha256,snapshot_sha256,plan_sha256,operator_identity,target_document,result_document,created_at)VALUES('+','.join(map(literal,(command,digest(intent),digest(snapshot),digest(plan),intent['operatorIdentity'],document({k:intent[k]for k in('database','serverUuid','deploymentUid','writerFreezeSha256')}),document(result),now.strftime('%Y-%m-%d %H:%M:%S.%f'))))+')')
 if fail_after=='receipt':raise RuntimeError('Owned injected receipt failure')
 validate_result(tx,result,intent['storedTimeZone']);authority()
 if server_now(tx)>=min(datetime.fromisoformat(e['endsAt'].replace('Z','+00:00'))for e in plan['entries']):raise ValueError('Governance source expired before commit')
 return result
