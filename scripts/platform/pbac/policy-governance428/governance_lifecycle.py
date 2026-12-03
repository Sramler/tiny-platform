"""Explicit offline operator maintenance. Never creates runtime actor, role or grant."""
import sys,json,uuid,re
from pathlib import Path
from datetime import datetime,timezone
from zoneinfo import ZoneInfo
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac/policy-governance426'))
from human_policy_governance import digest,current_context,eq
from human_self_entitlement import rows,server_now,positive
from mysql_transaction import literal
from atomic_conversion import document,strict_json

def snapshot(tx,provision,role_id):
 role=positive(str(role_id))
 originals=rows(tx,'SELECT HEX(result_document) FROM pbac_human_policy_governance_receipt WHERE command_id='+literal(provision)+' FOR SHARE')
 if len(originals)!=1:raise ValueError('Actual immutable426 provision required')
 entries=[e for e in originals[0]['entries']if e['roleId']==role]
 if len(entries)!=1:raise ValueError('Role is not independently provisioned426')
 e=entries[0];actor=positive(str(e['subjectId']));assignment=positive(str(e['assignmentId']))
 r=rows(tx,f"SELECT HEX(JSON_OBJECT('id',id,'code',code,'enabled',enabled,'builtin',builtin,'tenantId',tenant_id,'level',role_level)) FROM role WHERE id={role} FOR UPDATE")
 a=rows(tx,f"SELECT HEX(JSON_OBJECT('id',id,'roleId',role_id,'principalId',principal_id,'principalType',principal_type,'tenantId',tenant_id,'scopeType',scope_type,'scopeId',scope_id,'status',status,'startsAt',start_time,'endsAt',end_time)) FROM role_assignment WHERE id={assignment} FOR UPDATE")
 if len(r)!=1 or len(a)!=1:raise ValueError('Current original role and assignment required')
 if tx.query(f'SELECT id FROM role_assignment WHERE role_id={role} ORDER BY id FOR UPDATE')!=[str(assignment)]:raise ValueError('No additional subjects may hold this independent role')
 if r[0]['tenantId']is not None or r[0]['level']!='PLATFORM' or r[0]['builtin'] or a[0]['roleId']!=role or a[0]['principalId']!=actor or a[0]['principalType']!='USER' or a[0]['tenantId']is not None or a[0]['scopeType']!='PLATFORM' or a[0]['scopeId']is not None:raise ValueError('Original exact-platform owner drift')
 grants=rows(tx,f"SELECT HEX(JSON_OBJECT('relationId',rp.id,'permissionId',p.id,'action',p.permission_code,'permissionEnabled',p.enabled,'permissionTenantId',p.tenant_id,'relationTenantId',rp.tenant_id,'condition',c.condition_document,'conditionRevision',c.revision)) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE rp.role_id={role} ORDER BY rp.id FOR UPDATE")
 expected={g['relationId']:g for g in e['grants']}
 if len(grants)!=2 or {g['relationId']for g in grants}!=set(expected):raise ValueError('Exactly original two effects required')
 for g in grants:
  if isinstance(g['condition'],str):g['condition']=strict_json(g['condition'])
  o=expected[g['relationId']]
  if g['action']!=o['action'] or g['permissionId']!=o['permissionId'] or not g['permissionEnabled'] or g['permissionTenantId']is not None or g['relationTenantId']is not None or digest(g['condition'])!=o['conditionSha256'] or g['condition']!=eq(actor):raise ValueError('Original action condition changed')
 kinds=[('ROLE',role),('ASSIGNMENT',assignment)]+[(k,g['relationId'])for g in grants for k in('ROLE_PERMISSION','CONDITION')]+[('PERMISSION',g['permissionId'])for g in grants]
 revisions=[]
 for kind,i in sorted(set(kinds)):
  v=rows(tx,f"SELECT HEX(JSON_OBJECT('kind',source_kind,'id',source_id,'generation',generation)) FROM pbac_authorization_source_revision WHERE source_kind={literal(kind)} AND source_id={i} FOR UPDATE")
  if len(v)!=1:raise ValueError('Original source generation required')
  revisions+=v
 return {'provisionCommandId':provision,'entry':e,'role':r[0],'assignment':a[0],'grants':grants,'sourceRevisions':revisions}

def apply(tx,intent,before,authority,fail_after=None):
 if intent.get('kind')!='PBAC_HUMAN_POLICY_GOVERNANCE_LIFECYCLE_CHANGE_TICKET' or intent.get('approved')is not True:raise ValueError('Explicit offline lifecycle review required')
 command=str(uuid.UUID(intent['commandId']))
 if command!=intent['commandId'] or not 0<len(intent.get('operatorIdentity',''))<=100:raise ValueError('Exact command/operator required')
 for k in('writerFreezeSha256','semanticReviewSha256'):
  if not re.fullmatch('[a-f0-9]{64}',intent.get(k,'')):raise ValueError('Explicit reviewed freeze and semantics required')
 if intent['sourceBeforeSha256']!=digest(before):raise ValueError('Original source review changed')
 op=intent['operation']
 if op not in('RENEW','REVOKE'):raise ValueError('Only finite renewal or permanent revoke')
 authority();own=tx.query('SELECT CONNECTION_ID(),@@server_uuid,DATABASE()')[0].split('\t');authority.bind_conversion_connection(int(own[0]),own[1]);authority()
 if own[1]!=intent['serverUuid']or own[2]!=intent['database']:raise ValueError('Wrong target')
 if op=='REVOKE'and 'newEndsAt'in intent:raise ValueError('Revoke cannot carry renewal lifetime')
 head=tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE')
 if len(head)!=1 or int(head[0])<1:raise ValueError('Runtime policy head >=1 required')
 if op=='RENEW':
  qualification=current_context(tx,{'subjectId':str(before['assignment']['principalId']),'scopeType':'PLATFORM','scopeId':None,'globalRealmSharingReviewed':intent.get('globalRealmSharingReviewed')is True},ZoneInfo(intent['storedTimeZone']))
  if intent.get('scopeProofSha256')!=digest(qualification):raise ValueError('Reviewed current identity/realm/strong snapshot drift')
 previous=rows(tx,'SELECT HEX(result_document) FROM pbac_human_policy_governance_lifecycle_receipt WHERE command_id='+literal(command)+' FOR UPDATE')
 if previous:
  pins=tx.query('SELECT intent_sha256,source_before_sha256 FROM pbac_human_policy_governance_lifecycle_receipt WHERE command_id='+literal(command))[0].split('\t')
  if pins!=[digest(intent),digest(before)]:raise ValueError('UUID cannot replace review')
  current=snapshot(tx,before['provisionCommandId'],before['role']['id'])
  if current!=previous[0]['after']:raise ValueError('Replay source changed; ABA or later command')
  authority();return previous[0]
 role=before['role']['id'];assignment=before['assignment']['id']
 if tx.query(f"SELECT command_id FROM pbac_human_policy_governance_lifecycle_receipt WHERE role_id={role} AND operation='REVOKE' FOR UPDATE"):raise ValueError('Permanent revoke cannot be renewed or restored')
 current=snapshot(tx,before['provisionCommandId'],role)
 if current!=before:raise ValueError('Current source CAS drift or ABA')
 latest=rows(tx,f"SELECT HEX(result_document) FROM pbac_human_policy_governance_lifecycle_receipt WHERE role_id={role} ORDER BY command_id LIMIT 1001 FOR UPDATE")
 if latest:
  if len(latest)>1000 or sum(current==v['after']for v in latest)!=1:raise ValueError('Original lifecycle source lineage changed or budget exceeded')
 else:
  permissions={g['permissionId']:g['permissionGeneration']for g in current['entry']['grants']}
  if any(v['generation']!=(permissions[v['id']]if v['kind']=='PERMISSION'else 1)for v in current['sourceRevisions']):raise ValueError('Original426 source ABA or revision drift')
 now=server_now(tx);zone=ZoneInfo(intent['storedTimeZone']);a=before['assignment']
 parse=lambda v:datetime.fromisoformat(v).replace(tzinfo=zone).astimezone(timezone.utc)
 if op=='RENEW':
  if not before['role']['enabled']or a['status']!='ACTIVE' or a['endsAt']is None or not parse(a['startsAt'])<=now<parse(a['endsAt']):raise ValueError('Only current ACTIVE unexpired finite assignment may renew')
  until=datetime.fromisoformat(intent['newEndsAt'].replace('Z','+00:00'))
  if until.tzinfo is None or until.microsecond or not parse(a['endsAt'])<until or not 0<(until-now).total_seconds()<=30*86400:raise ValueError('Strict bounded renewal <=30days required')
  civil=until.astimezone(zone).strftime('%Y-%m-%d %H:%M:%S')
  count=tx.query(f"UPDATE role_assignment SET end_time={literal(civil)} WHERE id={assignment} AND status='ACTIVE' AND end_time={literal(a['endsAt'])};SELECT ROW_COUNT()")
  if count!=['1']:raise ValueError('Assignment renewal CAS failed')
 else:
  if not before['role']['enabled']or a['status']!='ACTIVE':raise ValueError('Original active governance source required for revoke')
  if tx.query(f"UPDATE role_assignment SET status='REVOKED' WHERE id={assignment} AND status='ACTIVE';SELECT ROW_COUNT()")!=['1']:raise ValueError('Assignment revocation CAS failed')
  if tx.query(f"UPDATE role SET enabled=FALSE WHERE id={role} AND enabled=TRUE;SELECT ROW_COUNT()")!=['1']:raise ValueError('Role revocation CAS failed')
 if fail_after=='source':raise RuntimeError('Owned source failure')
 after=snapshot(tx,before['provisionCommandId'],role)
 result={'operation':op,'before':before,'after':after,'operatorIdentity':intent['operatorIdentity'],'runtimeActorFabricated':False,'newSubjectsOrActionsCreated':False,'originalProofOrDelegationExtended':False}
 tx.query('INSERT INTO authorization_audit_log(event_type,actor_user_id,scope_type,module,resource_permission,event_detail,result)VALUES('+','.join(map(literal,('PBAC_HUMAN_POLICY_GOVERNANCE_LIFECYCLE',None,'PLATFORM','offline-policy-governance','FINITE_'+op,document(result),'SUCCESS')))+')')
 if fail_after=='audit':raise RuntimeError('Owned audit failure')
 tx.query('INSERT INTO pbac_human_policy_governance_lifecycle_receipt(command_id,provision_command_id,role_id,assignment_id,role_code,operation,intent_sha256,source_before_sha256,operator_identity,result_document,created_at)VALUES('+','.join(map(literal,(command,before['provisionCommandId'],role,assignment,before['role']['code'],op,digest(intent),digest(before),intent['operatorIdentity'],document(result),now.strftime('%Y-%m-%d %H:%M:%S.%f'))))+')')
 if fail_after=='receipt':raise RuntimeError('Owned receipt failure')
 authority()
 if op=='RENEW'and server_now(tx)>=until:raise ValueError('Renewal expired before commit')
 return result
