"""Actual fullmaster+418 owned schema; operational publication creates no runtime grant."""
import os,json,uuid,copy,hashlib,tempfile,subprocess
from pathlib import Path
from atomic_conversion import capture
from authority_snapshot import digest
from first_policy_publication import publish,validate,capture_workloads
from mysql_transaction import MysqlTransaction,literal

def require(value,label):
    if not value:raise AssertionError(label)
def reject(call):
    try:call()
    except (ValueError,RuntimeError):return
    raise AssertionError('Expected failclosed rejection')
def main():
    db=os.environ['DB_NAME']
    if not db.startswith('tp_pbac_') or len(db)!=40:raise ValueError('Owned random schema required')
    root=Path('deploy/standard_cluster/.local/pbac');catalog=json.loads((root/'pbac-operation-catalog-workflow-20261009.json').read_text());schemas=json.loads((root/'pbac-operation-schemas-workflow-20261009.json').read_text())
    action='platform:user:read'
    with MysqlTransaction(db) as tx:
        tx.query("INSERT INTO `user`(username,user_code,enabled) VALUES('OWNED_FIRST_POLICY_USER','OWNED_FIRST_POLICY_USER',TRUE)");actor=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query("INSERT INTO role(role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES('PLATFORM',NULL,'OWNED_FIRST_POLICY_ROLE','Owned first policy',TRUE,FALSE,'NORMAL','NONE',NOW())");role=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        target=int(tx.query('SELECT id FROM permission WHERE tenant_id IS NULL AND permission_code='+literal(action))[0])
        tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({role},{target},NULL)');edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f"INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES({edge},'{{\"kind\":\"constant\",\"value\":true}}',1)")
        tx.query(f"INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',{actor},{role},NULL,'PLATFORM',NULL,'ACTIVE','2000-01-01',NULL,UTC_TIMESTAMP(),UTC_TIMESTAMP())")
        tx.query("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('owned-first-worker',SHA2('owned-first-workload-secret-at-least-32',256),TRUE,1,UTC_TIMESTAMP(6)+INTERVAL 1 HOUR)")
        tx.query("INSERT INTO pbac_workload_grant(principal_id,scope_type,scope_id,action,resource_type,condition_document,starts_at,ends_at,revision) VALUES('owned-first-worker','PLATFORM',NULL,'platform:scheduling:task:execute','scheduling-execution','{\"kind\":\"constant\",\"value\":true}',UTC_TIMESTAMP(6)-INTERVAL 1 MINUTE,UTC_TIMESTAMP(6)+INTERVAL 1 HOUR,1)")
        service_edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        relations,fences=capture(tx);workloads=capture_workloads(tx);tx.commit()
    equal={'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':str(actor)}}
    candidate={'schemaVersion':1,'release':{'epoch':1,'policies':[{'id':'owned-first-read','scope':{'kind':'PLATFORM','id':'platform'},'action':action,'resourceType':'platform-user','effect':'ALLOW','condition':equal,'obligations':[]}],'platformConstraints':[{'id':'owned-platform-prohibition','action':action,'resourceType':'platform-user','condition':{'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':'999999'}}}]}}
    candidate['release']['policies'].append({'id':'owned-first-worker-execute','scope':{'kind':'PLATFORM','id':'platform'},'action':'platform:scheduling:task:execute','resourceType':'scheduling-execution','effect':'ALLOW','condition':{'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':'workload:owned-first-worker'}},'obligations':[]})
    payload=json.dumps(candidate,separators=(',',':')).encode()
    from prepare_first_policy_intent import capture_sources,rebind_capabilities
    with MysqlTransaction(db) as tx:server_uuid=tx.query('SELECT @@server_uuid')[0];tx.commit()
    post_sources=capture_sources(db,dict(database=db,serverUuid=server_uuid,namespace='owned',deploymentUid='owned'))
    current_review={'capabilities':[dict(policyId='owned-first-read',sourceKind='USER_CURRENT',sourceRelationIds=[edge],finiteSubjectIds=[str(actor)],semanticReviewSha256='c'*64),dict(policyId='owned-first-worker-execute',sourceKind='WORKLOAD_CURRENT',sourceRelationIds=[service_edge],finiteSubjectIds=['workload:owned-first-worker'],semanticReviewSha256='c'*64)]}
    prepared_capabilities=rebind_capabilities(current_review,candidate,post_sources)
    intent={'schemaVersion':1,'commandId':str(uuid.uuid4()),'operatorIdentity':'owned-offline-operator','environment':'owned-mysql','database':db,'namespace':'owned-fixture','deploymentUid':'owned-fixture-uid','sourceSha256':digest(relations),'sourceFenceSha256':digest(fences),'workloadSourceSha256':digest(workloads),'catalogSha256':digest(catalog),'schemaSha256':digest(schemas),'writeFreezeSha256':'a'*64,'changeTicketSha256':'b'*64,'platformConstraintsSha256':digest(candidate['release']['platformConstraints']),'candidateSha256':hashlib.sha256(payload).hexdigest(),'approvalReviewSha256':'c'*64,'runtimeValidationSha256':'d'*64,'reviewedCapabilities':[{'policyId':'owned-first-read','sourceKind':'USER','sourceRelationIds':[edge],'finiteSubjectIds':[str(actor)],'semanticReviewSha256':'e'*64}]}
    intent['reviewedCapabilities'].append({'policyId':'owned-first-worker-execute','sourceKind':'WORKLOAD','sourceRelationIds':[service_edge],'finiteSubjectIds':['workload:owned-first-worker'],'semanticReviewSha256':'f'*64})
    binding={'database':db,'namespace':'owned-fixture','deploymentUid':'owned-fixture-uid'}
    intent['reviewedCapabilities']=prepared_capabilities
    validate(intent,payload,catalog,schemas,post_sources['relations'],post_sources['workloads'])
    bad=copy.deepcopy(candidate);bad['release']['policies'][0]['condition']={'kind':'constant','value':True};raw=json.dumps(bad,separators=(',',':')).encode();badintent={**intent,'candidateSha256':hashlib.sha256(raw).hexdigest()}
    reject(lambda:validate(badintent,raw,catalog,schemas,relations,workloads))
    reject(lambda:publish(db,intent,payload,catalog,schemas,{**binding,'database':'wrong_database'}))
    reject(lambda:publish(db,{**intent,'sourceSha256':'f'*64},payload,catalog,schemas,binding))
    with MysqlTransaction(db) as tx:
        tx.query("CREATE TRIGGER owned_first_audit_failure BEFORE INSERT ON pbac_first_policy_intent FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned first policy audit failure'");tx.commit()
    reject(lambda:publish(db,intent,payload,catalog,schemas,binding))
    with MysqlTransaction(db) as tx:
        require(tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1')==['0'],'Audit failure preserves head0');require(tx.query('SELECT COUNT(*) FROM pbac_policy_release')==['0'],'Audit failure rolls back release');r,f=capture(tx);require(digest(r)==intent['sourceSha256'] and digest(f)==intent['sourceFenceSha256'],'First publish never changes native grants');tx.query('DROP TRIGGER owned_first_audit_failure');tx.commit()
    calls=[0]
    def expires_at_commit():
        calls[0]+=1
        if calls[0]>1:raise ValueError('Owned operational freeze expired before commit')
    reject(lambda:publish(db,intent,payload,catalog,schemas,binding,expires_at_commit))
    with MysqlTransaction(db) as tx:
        require(tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1')==['0'],'Authority expiry rolls back head');require(tx.query('SELECT COUNT(*) FROM pbac_first_policy_intent')==['0'],'Authority expiry rolls back governance intent')
    reject(lambda:publish(db,{**intent,'platformConstraintsSha256':'f'*64},payload,catalog,schemas,binding))
    require(not publish(db,intent,payload,catalog,schemas,binding)['replayed'],'Explicit approved publication')
    require(publish(db,intent,payload,catalog,schemas,binding)['replayed'],'Stable exact UUID repeat')
    reject(lambda:publish(db,{**intent,'commandId':str(uuid.uuid4())},payload,catalog,schemas,binding))
    reject(lambda:publish(db,{**intent,'changeTicketSha256':'f'*64},payload,catalog,schemas,binding))
    with MysqlTransaction(db) as tx:
        require(tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1')==['1'],'Head0 to1 once');require(tx.query('SELECT COUNT(*) FROM pbac_first_policy_intent WHERE status=\'COMMITTED\'')==['1'],'One mandatory governance receipt');r,f=capture(tx);require(digest(r)==intent['sourceSha256'] and digest(f)==intent['sourceFenceSha256'],'Operational publisher creates no runtime grants')
    print('Owned first release418 PASS: finite explicit policies, exact source/scope, wrong DB/source/defaultALLOW deny, auditrollback, unchanged grants, once-only epoch and UUID receipt')
if __name__=='__main__':main()
