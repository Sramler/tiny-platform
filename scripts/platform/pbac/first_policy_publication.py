"""One-time offline operational governance. No runtime actor/grant is fabricated.

The caller supplies a reviewed finite policy document and a pinned maintenance
intent. This module never generates ALLOW policies or relaxes ordinary publishing.
"""
import hashlib,re,uuid
from authority_snapshot import digest
from atomic_conversion import capture,document,strict_json
from condition_projection import validate_native
from mysql_transaction import MysqlTransaction,literal


def capture_workloads(tx):
    import json
    result={}
    tables={'principals':('pbac_workload_principal',('principal_id','enabled','revision','expires_at')),
            'grants':('pbac_workload_grant',('id','principal_id','scope_type','scope_id','action','resource_type','condition_document','starts_at','ends_at','revision'))}
    for key,(table,columns) in tables.items():
        pairs=','.join("'%s',`%s`"%(c,c) for c in columns)
        result[key]=[json.loads(bytes.fromhex(row)) for row in tx.query('SELECT HEX(JSON_OBJECT('+pairs+')) FROM '+table+' ORDER BY '+columns[0]+' FOR UPDATE')]
    return result


def finite_subjects(condition):
    kind=condition['kind']
    if kind=='equal' and condition['attribute']=={'namespace':'SUBJECT','name':'id'}:
        expected=condition['expected']
        if expected['kind']!='text' or not (re.fullmatch('workload:[a-z][a-z0-9-]{0,63}',expected['value']) or (re.fullmatch('[1-9][0-9]{0,18}',expected['value']) and int(expected['value'])<=9223372036854775807)):
            raise ValueError('Canonical finite subject condition required')
        return {expected['value']}
    if kind in ('all','any'):
        bounds=[finite_subjects(c) for c in condition['conditions']]
        if kind=='any':return set().union(*bounds) if all(b is not None for b in bounds) else None
        bounded=[b for b in bounds if b is not None]
        return set.intersection(*bounded) if bounded else None
    return None


def validate(intent,candidate_bytes,catalog,schemas,relations,workloads):
    fields={'schemaVersion','commandId','operatorIdentity','environment','database','namespace','deploymentUid','sourceSha256','sourceFenceSha256','workloadSourceSha256','catalogSha256','schemaSha256','writeFreezeSha256','changeTicketSha256','platformConstraintsSha256','candidateSha256','approvalReviewSha256','runtimeValidationSha256','reviewedCapabilities'}
    if set(intent)!=fields or intent['schemaVersion']!=1:raise ValueError('Complete first-publication operational intent required')
    if str(uuid.UUID(intent['commandId']))!=intent['commandId']:raise ValueError('Canonical command UUID required')
    for name in fields:
        if name.endswith('Sha256') and not re.fullmatch('[a-f0-9]{64}',intent[name]):raise ValueError('Pinned reviewed artifact digest required')
    for name in ('operatorIdentity','environment','database','namespace','deploymentUid'):
        value=intent[name]
        if not isinstance(value,str) or not value or value!=value.strip() or len(value)>160:raise ValueError('Explicit operational identity binding required')
    if len(intent['operatorIdentity'])>100:raise ValueError('Operational identity exceeds audit actor budget')
    if hashlib.sha256(candidate_bytes).hexdigest()!=intent['candidateSha256']:raise ValueError('Reviewed candidate document drift')
    if digest(catalog)!=intent['catalogSha256'] or digest(schemas)!=intent['schemaSha256']:raise ValueError('Actual catalog/schema drift')
    candidate=strict_json(candidate_bytes.decode())
    if set(candidate)!={'schemaVersion','release'} or candidate['schemaVersion']!=1:raise ValueError('Official policy document required')
    release=candidate['release']
    if set(release)!={'epoch','policies','platformConstraints'} or release['epoch']!=1:raise ValueError('First release must have epoch1')
    if digest(release['platformConstraints'])!=intent['platformConstraintsSha256']:raise ValueError('Complete reviewed platform constraints changed')
    if schemas.get('evidenceLevel')!='ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS':raise ValueError('Actual typed application schema export required')
    contracts={o['action']:o for o in schemas['operations']}
    actual={o['action']:o['resource'] for o in catalog['operations']}
    if len(contracts)!=len(schemas['operations']) or len(actual)!=len(catalog['operations']):raise ValueError('Duplicate actual action declaration')
    permission={p['id']:p for p in relations['permission']};edges={e['id']:e for e in relations['role_permission']}
    roles={r['id']:r for r in relations['role']}
    reviewed={x['policyId']:x for x in intent['reviewedCapabilities']}
    if len(reviewed)!=len(intent['reviewedCapabilities']):raise ValueError('Duplicate capability review')
    seen=set()
    for policy in release['policies']:
        if set(policy)!={'id','scope','action','resourceType','effect','condition','obligations'} or policy['id'] in seen:raise ValueError('Strict unique native policy required')
        seen.add(policy['id']);action=policy['action']
        if action not in contracts or actual.get(action)!=policy['resourceType'] or contracts[action]['resource']!=policy['resourceType']:raise ValueError('Exact code-owned action/resource required')
        attributes={a['namespace']+'.'+a['name']:a['type'] for a in contracts[action]['attributes']};validate_native(policy['condition'],attributes)
        scope=policy['scope']
        if set(scope)!={'kind','id'} or scope['kind'] not in ('TENANT','PLATFORM') or (scope['kind']=='PLATFORM' and scope['id']!='platform') or (scope['kind']=='TENANT' and not re.fullmatch('[1-9][0-9]{0,18}',scope['id'])):raise ValueError('Exact native tenant/platform scope required')
        if policy['obligations']:raise ValueError('Uninstalled obligation cannot enter first release')
        if policy['effect']=='DENY':continue
        if policy['effect']!='ALLOW' or policy['id'] not in reviewed:raise ValueError('Every ALLOW requires an explicit finite review')
        proof=reviewed[policy['id']]
        if set(proof)!={'policyId','sourceKind','sourceRelationIds','finiteSubjectIds','semanticReviewSha256'} or not re.fullmatch('[a-f0-9]{64}',proof['semanticReviewSha256']):raise ValueError('Strict source capability review required')
        subjects=finite_subjects(policy['condition'])
        if not subjects or subjects!=set(proof['finiteSubjectIds']):raise ValueError('Unbounded/default ALLOW is forbidden')
        if not proof['sourceRelationIds'] or len(set(proof['sourceRelationIds']))!=len(proof['sourceRelationIds']):raise ValueError('Explicit current source grants required')
        if proof['sourceKind']=='WORKLOAD':
            principal={p['principal_id']:p for p in workloads['principals']};service_grants={g['id']:g for g in workloads['grants']}
            for sid in proof['sourceRelationIds']:
                if sid not in service_grants:raise ValueError('Unknown registered workload grant')
                g=service_grants[sid];p=principal.get(g['principal_id']);owner=None if scope['kind']=='PLATFORM' else int(scope['id'])
                if p is None or not p['enabled'] or g['scope_type']!=scope['kind'] or g['scope_id']!=owner or g['action']!=action or g['resource_type']!=policy['resourceType'] or 'workload:'+p['principal_id'] not in subjects:raise ValueError('Exact registered workload policy source required')
            if subjects!={'workload:'+service_grants[sid]['principal_id'] for sid in proof['sourceRelationIds']}:raise ValueError('Unreviewed workload subject')
            continue
        if proof['sourceKind']!='USER' or any(subject.startswith('workload:') for subject in subjects):raise ValueError('Explicit separated USER/WORKLOAD policy source required')
        eligible=set()
        for sid in proof['sourceRelationIds']:
            if sid not in edges:raise ValueError('Unknown current grant source')
            edge=edges[sid];p=permission[edge['permission_id']]
            owner=None if scope['kind']=='PLATFORM' else int(scope['id'])
            if not p['enabled'] or p['permission_code']!=action or edge['tenant_id']!=owner or p['tenant_id']!=owner:raise ValueError('Policy review does not match native grant source/scope')
            source_role=roles[edge['role_id']]
            if not source_role['enabled'] or source_role['tenant_id']!=owner or source_role['role_level']!=scope['kind']:raise ValueError('Disabled or foreign source role')
            reachable={edge['role_id']}
            for _ in range(32):
                additions={h['child_role_id'] for h in relations['role_hierarchy'] if h['parent_role_id'] in reachable and h['tenant_id']==owner and roles[h['child_role_id']]['enabled'] and roles[h['child_role_id']]['tenant_id']==owner and roles[h['child_role_id']]['role_level']==scope['kind']}
                if additions<=reachable:break
                reachable.update(additions)
            else:raise ValueError('Source role inheritance exceeds trusted depth')
            for assignment in relations['role_assignment']:
                if assignment['role_id'] in reachable and assignment['principal_type']=='USER' and assignment['status']=='ACTIVE' and assignment['tenant_id']==owner and assignment['scope_type']==scope['kind']:
                    if owner is None or any(m['user_id']==assignment['principal_id'] and m['tenant_id']==owner and m['status']=='ACTIVE' for m in relations['tenant_user']):eligible.add(str(assignment['principal_id']))
        if not subjects<=eligible:raise ValueError('Finite policy subjects lack exact native source assignment')
    if not release['policies'] or set(reviewed)!={p['id'] for p in release['policies'] if p['effect']=='ALLOW'}:raise ValueError('Empty publication or unconsumed capability review')
    constraint_ids=set()
    for constraint in release['platformConstraints']:
        if constraint.get('id') in constraint_ids:raise ValueError('Duplicate platform constraint id')
        constraint_ids.add(constraint.get('id'))
        if set(constraint)!={'id','action','resourceType','condition'} or constraint['action'] not in contracts or actual.get(constraint['action'])!=constraint['resourceType']:raise ValueError('Code-owned complete platform constraint required')
        validate_native(constraint['condition'],{a['namespace']+'.'+a['name']:a['type'] for a in contracts[constraint['action']]['attributes']})
    return candidate


def publish(database,intent,candidate_bytes,catalog,schemas,binding,authority_recheck=None):
    if database!=intent['database'] or any(intent[k]!=binding[k] for k in ('database','namespace','deploymentUid')):raise ValueError('Actual business deployment/database mismatch')
    owned=intent['environment']=='owned-mysql' and re.fullmatch('tp_pbac_[a-f0-9]{32}',database)
    if not owned and (not callable(authority_recheck) or not callable(getattr(authority_recheck,'bind_conversion_connection',None))):raise ValueError('Live all-writer/session authority fence with exact maintenance connection required')
    if authority_recheck is not None:authority_recheck()
    intent_hash=digest(intent)
    with MysqlTransaction(database) as tx:
        if not owned:
            own=tx.query('SELECT CONNECTION_ID(),@@server_uuid')[0].split('\t')
            authority_recheck.bind_conversion_connection(int(own[0]),own[1])
            authority_recheck()
        if intent['environment']=='owned-mysql' and re.fullmatch('tp_pbac_[a-f0-9]{32}',database):pass
        elif not binding.get('serverUuid') or tx.query('SELECT @@server_uuid')!=[binding['serverUuid']]:raise ValueError('Actual business database server mismatch')
        head=tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE')
        if head!=['0']:
            rows=tx.query('SELECT intent_sha256,candidate_sha256,status FROM pbac_first_policy_intent WHERE command_id='+literal(intent['commandId'])+' FOR UPDATE')
            if head==['1'] and rows==[intent_hash+'\t'+intent['candidateSha256']+'\tCOMMITTED'] and tx.query('SELECT digest FROM pbac_policy_release WHERE epoch=1 FOR SHARE')==[intent['candidateSha256']]:
                if authority_recheck is not None:authority_recheck()
                tx.commit();return {'replayed':True,'epoch':1,'candidateSha256':intent['candidateSha256']}
            raise ValueError('First publication is forbidden after epoch0')
        if tx.query('SELECT COUNT(*) FROM pbac_policy_release')!=['0']:raise ValueError('Head0 has existing history; governed recovery required')
        relations,fences=capture(tx)
        workloads=capture_workloads(tx)
        if digest(workloads)!=intent['workloadSourceSha256']:raise ValueError('Locked registered workload source drift')
        if digest(relations)!=intent['sourceSha256'] or digest(fences)!=intent['sourceFenceSha256']:raise ValueError('Locked reviewed authority drift')
        validate(intent,candidate_bytes,catalog,schemas,relations,workloads)
        audit={'kind':'OFFLINE_OPERATIONAL_FIRST_POLICY_PUBLICATION','operatorIdentity':intent['operatorIdentity'],'changeTicketSha256':intent['changeTicketSha256'],'deploymentBinding':binding,'runtimeActorFabricated':False,'runtimeGrantCreated':False,'reviewedIntent':intent,'headBefore':0,'headAfter':1}
        columns=('command_id','operator_identity','environment_name','database_name','namespace_name','deployment_uid','change_ticket_sha256','intent_sha256','source_sha256','source_fence_sha256','workload_source_sha256','catalog_sha256','schema_sha256','write_freeze_sha256','platform_constraints_sha256','candidate_sha256','approval_review_sha256','runtime_validation_sha256','status','published_epoch','audit_document','created_at')
        values=(intent['commandId'],intent['operatorIdentity'],intent['environment'],database,intent['namespace'],intent['deploymentUid'],intent['changeTicketSha256'],intent_hash,intent['sourceSha256'],intent['sourceFenceSha256'],intent['workloadSourceSha256'],intent['catalogSha256'],intent['schemaSha256'],intent['writeFreezeSha256'],intent['platformConstraintsSha256'],intent['candidateSha256'],intent['approvalReviewSha256'],intent['runtimeValidationSha256'],'APPROVED',1,document(audit))
        tx.query('INSERT INTO pbac_first_policy_intent('+','.join(columns)+') VALUES('+','.join(literal(v) for v in values)+',UTC_TIMESTAMP(6))')
        tx.query('INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(1,UNHEX('+literal(candidate_bytes.hex())+'),'+literal(intent['candidateSha256'])+','+literal('offline:'+intent['operatorIdentity'])+')')
        if tx.query('UPDATE pbac_policy_head SET epoch=1 WHERE id=1 AND epoch=0; SELECT ROW_COUNT()')!=['1']:raise ValueError('First release head CAS failed')
        tx.query('UPDATE pbac_first_policy_intent SET status=\'COMMITTED\' WHERE command_id='+literal(intent['commandId']))
        if authority_recheck is not None:authority_recheck()
        tx.commit()
    return {'replayed':False,'epoch':1,'candidateSha256':intent['candidateSha256']}
