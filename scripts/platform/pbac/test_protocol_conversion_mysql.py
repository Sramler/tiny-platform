"""421 owned SQL protocol metadata conversion, distinct from HTTP authn evidence."""
import json,os,uuid,copy
from pathlib import Path
from atomic_conversion import apply,capture
from authority_snapshot import digest
from navigation_conversion import capture_navigation
from mysql_transaction import MysqlTransaction,literal

def main():
    db=os.environ['DB_NAME']
    if not db.startswith('tp_pbac_') or len(db)!=40:raise ValueError('Owned random schema required')
    root=Path('deploy/standard_cluster/.local/pbac')
    catalog=json.loads((root/'pbac-operation-catalog-actual-app-20261009-r9.json').read_text())
    schemas=json.loads((root/'pbac-operation-schemas-actual-app-20261009-r9.json').read_text())
    runtime=json.loads((root/'pbac-http-entrypoints-actual-app-20261009-r9.json').read_text())
    with MysqlTransaction(db) as tx:
        # Isolated owned metadata fixture; no production schema can reach this branch.
        for table in ('menu_permission_requirement','ui_action_permission_requirement','api_endpoint_permission_requirement','menu','ui_action','api_endpoint'):tx.query('DELETE FROM `'+table+'`')
        first_tenant=int(tx.query('SELECT id FROM tenant ORDER BY id LIMIT 1')[0])
        tx.query("INSERT INTO tenant(code,name,enabled,lifecycle_status) VALUES('OWNED_PROTOCOL_SECOND','Owned second protocol scope',TRUE,'ACTIVE')")
        second_tenant=int(tx.query('SELECT LAST_INSERT_ID()')[0]);ids=[];retirements=[];reviews=[]
        for index,tenant in enumerate((first_tenant,second_tenant)):
            tx.query("INSERT INTO role(tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode) VALUES("+str(tenant)+",'TENANT','OWNED_PROTOCOL_ROLE_"+str(index)+"','Owned protocol role',TRUE,FALSE,'NORMAL','NONE')")
            role=int(tx.query('SELECT LAST_INSERT_ID()')[0])
            tx.query("INSERT INTO permission(tenant_id,permission_code,permission_name,module_code,action_code,enabled) VALUES("+str(tenant)+",'owned:protocol:legacy','Owned protocol source','owned','legacy',TRUE)")
            permission=int(tx.query('SELECT LAST_INSERT_ID()')[0])
            tx.query(f'INSERT INTO role_permission(tenant_id,role_id,permission_id) VALUES({tenant},{role},{permission})');edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
            tx.query(f"INSERT INTO api_endpoint(tenant_id,resource_level,name,uri,method,enabled,required_permission_id) VALUES({tenant},'TENANT','Owned protocol','/sys/users/current/active-scope','POST',TRUE,{permission})")
            carrier=int(tx.query('SELECT LAST_INSERT_ID()')[0]);ids.append(carrier)
            for group,negative in ((2,False),(9,True)):
                tx.query(f'INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,permission_id,requirement_group,negated,sort_order) VALUES({tenant},{carrier},{permission},{group},{literal(negative)},4)')
            reviews.append(dict(sourcePermissionId=permission,targetActions=[],semanticEvidenceSha256='c'*64,carrierNamespace='api_endpoint',carrierId=carrier,authenticationProtocol=True))
            retirements.append(dict(permissionId=permission,sourceRelationIds=[edge],dispositionSha256='d'*64))
        before,fence=capture(tx);navigation=capture_navigation(tx);tx.commit()
    plan=dict(schemaVersion=2,commandId=str(uuid.uuid4()),operatorSubjectId=7,environment='owned-mysql',database=db,sourceSha256=digest(before),preFenceSha256=digest(fence),catalogSha256=digest(catalog),schemaSha256=digest(schemas),runtimeValidationSha256=digest(runtime),writeFreezeSha256='b'*64,navigationSourceSha256=digest(navigation),navigationRewrites=[],carrierTargets=reviews,grants=[],retirements=retirements,authenticationProtocolRuntime=dict(snapshot=runtime,sha256=digest(runtime)))
    def rejected(command):
        try:apply(db,command,catalog,schemas)
        except (ValueError,RuntimeError):return
        raise AssertionError('Protocol command should fail closed')
    bad=copy.deepcopy(plan);bad['authenticationProtocolRuntime']['sha256']='0'*64;rejected(bad)
    with MysqlTransaction(db) as tx:
        tx.query("CREATE TRIGGER owned_protocol_receipt_fail BEFORE INSERT ON pbac_conversion_carrier_receipt FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned protocol audit failure'");tx.commit()
    rejected(plan)
    with MysqlTransaction(db) as tx:
        actual,current=capture(tx);nav=capture_navigation(tx)
        assert digest(actual)==plan['sourceSha256'] and digest(current)==plan['preFenceSha256'] and digest(nav)==plan['navigationSourceSha256']
        tx.query('DROP TRIGGER owned_protocol_receipt_fail');tx.commit()
    result=apply(db,plan,catalog,schemas);assert result['nativeGrantCount']==0
    assert apply(db,plan,catalog,schemas)['replayed']
    with MysqlTransaction(db) as tx:
        for cid in ids:
            assert tx.query(f'SELECT enabled,required_permission_id IS NULL FROM api_endpoint WHERE id={cid}')==['1\t1']
            assert tx.query(f'SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE api_endpoint_id={cid}')==['0']
            receipt=tx.query('SELECT original_source_document FROM pbac_conversion_carrier_receipt WHERE command_id='+literal(plan['commandId'])+f' AND carrier_id={cid}')
            original=json.loads(receipt[0]);assert original['disposition']=='AUTHENTICATION_PROTOCOL' and len(original['originalRequirements'])==2
            assert {r['requirement_group'] for r in original['originalRequirements']}=={2,9} and any(r['negated'] for r in original['originalRequirements'])
    print('Owned421 protocol metadata PASS: no business grant, complete original grouped/negative receipt, enabled preserved, requirements removed, audit rollback, exact UUID retry; HTTP authn evidence remains separate')

if __name__=='__main__':main()
