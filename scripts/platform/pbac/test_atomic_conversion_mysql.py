"""Real 415 / complete-master owned schema only; never run against a business database."""
import os, json, uuid, copy
from pathlib import Path
from atomic_conversion import apply, capture
from authority_snapshot import digest
from mysql_transaction import MysqlTransaction, literal
from navigation_conversion import capture_navigation


def require(value, message):
    if not value:raise AssertionError(message)


def rejected(call):
    try:call()
    except (ValueError, RuntimeError):return
    raise AssertionError('Expected fail-closed rejection')


def main():
    db=os.environ['DB_NAME']
    if not db.startswith('tp_pbac_') or len(db)!=40:raise ValueError('Owned random schema required')
    root=Path('deploy/standard_cluster/.local/pbac')
    catalog=json.loads((root/'pbac-operation-catalog-workflow-20261009.json').read_text())
    schemas=json.loads((root/'pbac-operation-schemas-workflow-20261009.json').read_text())
    action='platform:user:read'
    with MysqlTransaction(db) as tx:
        tx.query("INSERT INTO role(role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES('PLATFORM',NULL,'OWNED_CONVERSION_ROLE','Owned conversion role',TRUE,FALSE,'NORMAL','NONE',NOW())")
        role=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query("INSERT INTO permission(permission_name,permission_code,module_code,action_code,enabled,tenant_id) VALUES('Owned legacy read','platform:owned:legacy-read','owned','legacy-read',TRUE,NULL)")
        old=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        targets=tx.query('SELECT id FROM permission WHERE tenant_id IS NULL AND permission_code='+literal(action))
        require(len(targets)==1,'Actual seeded target definition')
        target=int(targets[0])
        tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({role},{old},NULL)')
        edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        payload_review=None
        if os.environ.get('PBAC_ATOMIC_PAYLOAD_GOVERNANCE')=='1':
            from test_legacy_payload_owned_mysql import snapshot
            tx.query('DELETE FROM scheduling_execution_lease');tx.query('DELETE FROM scheduling_task_instance');tx.query('DELETE FROM scheduling_chain_run')
            tx.query("INSERT INTO scheduling_chain_run(id,tenant_id,chain_id,status,lock_version) VALUES(1,NULL,1,'RUNNING',7)")
            tx.query("INSERT INTO scheduling_task_instance(id,tenant_id,task_id,status,attempt_no,scheduled_at,next_retry_at,locked_by,lock_time) VALUES(1,NULL,1,'PENDING',3,NOW(),NOW(),'old-worker',NOW()),(2,NULL,1,'PENDING',3,NOW(),NOW(),'old-worker',NOW()),(3,NULL,1,'PENDING',3,NOW(),NOW(),'old-worker',NOW()),(4,NULL,1,'RUNNING',4,NOW(),NOW(),'old-worker',NOW())")
            tx.query("INSERT INTO scheduling_execution_lease(instance_id,delegation_id,workload_principal,worker_id,epoch,valid_until_micros,input_hash) VALUES(4,'00000000-0000-0000-0000-000000000001','owned-old-service','owned-old-worker',9,1,REPEAT('a',64))")
            payload_review=snapshot(tx)
        from structural_directory_governance import COLUMNS
        tx.query("INSERT INTO menu(name,title,path,type,enabled,hidden,tenant_id,resource_level) VALUES('owned-structural-parent','Owned parent','/monitor',0,TRUE,FALSE,NULL,'PLATFORM')")
        structural_parent=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query("INSERT INTO menu(name,title,path,type,enabled,hidden,parent_id,tenant_id,resource_level) VALUES('owned-workflow-group','Owned workflow','',0,TRUE,FALSE,"+str(structural_parent)+",NULL,'PLATFORM')")
        structural_id=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        expression=','.join("'%s',`%s`"%(c,c) for c in COLUMNS)
        rows=[json.loads(bytes.fromhex(r))for r in tx.query('SELECT HEX(JSON_OBJECT('+expression+')) FROM menu WHERE id IN('+str(structural_id)+','+str(structural_parent)+') ORDER BY id')]
        byid={r['id']:r for r in rows}
        structural_review=dict(kind='WORKFLOW_STRUCTURAL_DIRECTORY_PATH_REPAIR',directory=byid[structural_id],parent=byid[structural_parent],requirements=[],replacementPath='/process',semanticEvidenceSha256='d'*64)
        relations,fence=capture(tx);navigation=capture_navigation(tx);tx.commit()
    plan=dict(schemaVersion=2,commandId=str(uuid.uuid4()),operatorSubjectId=7,environment='owned-mysql',database=db,
        sourceSha256=digest(relations),preFenceSha256=digest(fence),catalogSha256=digest(catalog),schemaSha256=digest(schemas),runtimeValidationSha256='a'*64,writeFreezeSha256='b'*64,
        navigationSourceSha256=digest(navigation),navigationRewrites=[],carrierTargets=[],grants=[dict(sourceRelationId=edge,targetAction=action,conditionDocument='{"kind":"constant","value":true}',semanticEvidenceSha256='c'*64,legacyExecutionBinding=dict(module='owned',accessType='NO_DATA_SCOPE_CONSUMER',conditionId=None,consumerEvidence='Owned legacy no DataScope consumer'))],retirements=[])
    plan['structuralDirectoryGovernance']={'review':structural_review,'reviewSha256':digest(structural_review)}
    if payload_review is not None:plan['legacyPayloadGovernance']=payload_review
    # A disabled source is not a live authority, even when target is enabled.
    with MysqlTransaction(db) as tx:
        tx.query(f'UPDATE permission SET enabled=FALSE WHERE id={old}');disabled_source,disabled_fence=capture(tx);tx.commit()
    disabled_plan=copy.deepcopy(plan);disabled_plan.update(sourceSha256=digest(disabled_source),preFenceSha256=digest(disabled_fence))
    rejected(lambda:apply(db,disabled_plan,catalog,schemas))
    with MysqlTransaction(db) as tx:
        tx.query(f'UPDATE permission SET enabled=TRUE WHERE id={old}');relations,fence=capture(tx);tx.commit()
    plan.update(sourceSha256=digest(relations),preFenceSha256=digest(fence))
    bad=copy.deepcopy(plan);bad['sourceSha256']='0'*64
    rejected(lambda:apply(db,bad,catalog,schemas))
    # An actual receipt failure must roll back the grant DML too.
    with MysqlTransaction(db) as tx:
        tx.query("CREATE TRIGGER owned_receipt_fail BEFORE INSERT ON pbac_conversion_batch_receipt FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned audit rejection'");tx.commit()
    rejected(lambda:apply(db,plan,catalog,schemas))
    with MysqlTransaction(db) as tx:
        actual,actualfence=capture(tx)
        require(digest(actual)==plan['sourceSha256'] and digest(actualfence)==plan['preFenceSha256'],'Audit failure rolled back source and generations')
        if payload_review is not None:
            require(snapshot(tx)==payload_review,'Final 415 audit failure rolls back five lifecycle mutations')
            require(tx.query('SELECT COUNT(*) FROM scheduling_execution_lease')==['1'],'Final 415 audit failure rolls back original lease')
        require(tx.query('SELECT path FROM menu WHERE id='+str(structural_id))==[''],'Final receipt failure rolls back structural path')
        tx.query('DROP TRIGGER owned_receipt_fail');tx.commit()
    result=apply(db,plan,catalog,schemas);require(not result['replayed'],'First atomic conversion')
    # Real post415 lineages must rebind original IDs before first-policy review.
    from prepare_first_policy_intent import capture_sources,rebind_capabilities
    with MysqlTransaction(db) as tx:server_uuid=tx.query('SELECT @@server_uuid')[0];tx.commit()
    post_sources=capture_sources(db,dict(database=db,serverUuid=server_uuid,namespace='owned',deploymentUid='owned'))
    first_candidate={'release':{'policies':[dict(id='owned-post415',effect='ALLOW',action=action,scope={'kind':'PLATFORM','id':'platform'})]}}
    first_review={'capabilities':[dict(policyId='owned-post415',sourceKind='USER_CONVERTED',sourceRelationIds=[edge],finiteSubjectIds=['7'],semanticReviewSha256='a'*64,conversionCommandId=plan['commandId'])]}
    rebound=rebind_capabilities(first_review,first_candidate,post_sources)
    with MysqlTransaction(db) as tx:
        current_native=int(tx.query(f'SELECT id FROM role_permission WHERE role_id={role} AND permission_id={target}')[0]);tx.commit()
    require(rebound[0]['sourceRelationIds']==[current_native],'Real415 original-to-current first-policy binding')
    if payload_review is not None:
        with MysqlTransaction(db) as tx:
            require(tx.query("SELECT COUNT(*) FROM scheduling_task_instance WHERE status='FAILED' AND command_revision=1 AND scheduled_at IS NULL AND locked_by IS NULL")==['4'],'Atomic source+five lifecycle commit')
            audit=json.loads(tx.query('SELECT audit_document FROM pbac_conversion_batch_receipt WHERE command_id='+literal(plan['commandId']))[0])
            require(len(audit['legacyPayloadGovernance'])==5 and all(not r['authorityCreated'] and not r['physicalExitClaimed'] and r['after']['status']=='FAILED' for r in audit['legacyPayloadGovernance']),'Mandatory same-receipt before/after governance audit')
            tx.commit()
    require(apply(db,plan,catalog,schemas)['replayed'],'Exact committed UUID retry')
    with MysqlTransaction(db) as tx:
        require(tx.query('SELECT path FROM menu WHERE id='+str(structural_id))==['/process'],'Exact structural path commit')
        audit=json.loads(tx.query('SELECT audit_document FROM pbac_conversion_batch_receipt WHERE command_id='+literal(plan['commandId']))[0])
        require(len(audit['structuralDirectoryGovernance'])==1 and audit['structuralDirectoryGovernance'][0]['before']['path']=='' and not audit['structuralDirectoryGovernance'][0]['businessAuthorityCreated'],'Mandatory structural full before/after audit')
        tx.commit()
    with MysqlTransaction(db) as tx:
        require(tx.query(f'SELECT enabled FROM permission WHERE id={old}')==['0'],'Legacy permission disabled')
        require(tx.query(f'SELECT id FROM role_permission WHERE id={edge}')==[],'Original source removed')
        native=tx.query(f'SELECT id FROM role_permission WHERE role_id={role} AND permission_id={target}')
        require(len(native)==1,'Finite native grant created')
        require(tx.query('SELECT COUNT(*) FROM pbac_conversion_grant_lineage')==['1'],'Immutable lineage receipt')
        tx.query('DELETE FROM role_permission WHERE id='+native[0]);tx.commit()
    rejected(lambda:apply(db,plan,catalog,schemas))
    plan.pop('legacyPayloadGovernance',None);plan.pop('structuralDirectoryGovernance',None)
    with MysqlTransaction(db) as tx:plan['navigationSourceSha256']=digest(capture_navigation(tx));tx.commit()
    # Subsequent independent commands do not repeat the one-time lifecycle review.
    # Retirement is a separate disposition; it creates no native ALLOW.
    with MysqlTransaction(db) as tx:
        tx.query("INSERT INTO permission(permission_name,permission_code,module_code,action_code,enabled,tenant_id) VALUES('Owned retirement','platform:owned:retired','owned','retired',TRUE,NULL)")
        retired_id=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({role},{retired_id},NULL)')
        retired_edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        before,before_fence=capture(tx);tx.commit()
    retirement=copy.deepcopy(plan);retirement.pop('legacyPayloadGovernance',None)
    retirement.update(commandId=str(uuid.uuid4()),sourceSha256=digest(before),preFenceSha256=digest(before_fence),grants=[],retirements=[dict(permissionId=retired_id,sourceRelationIds=[retired_edge],dispositionSha256='d'*64)])
    require(apply(db,retirement,catalog,schemas)['nativeGrantCount']==0,'Retirement creates no ALLOW')
    require(apply(db,retirement,catalog,schemas)['replayed'],'Retirement UUID replay')
    with MysqlTransaction(db) as tx:
        require(tx.query(f'SELECT enabled FROM permission WHERE id={retired_id}')==['0'],'Retired permission disabled')
        require(tx.query('SELECT COUNT(*) FROM pbac_conversion_retirement_receipt')==['1'],'Retirement immutable receipt')
        # ABA with the same IDs/fields is detectable by tombstone generations.
        tx.query(f'INSERT INTO role_permission(id,role_id,permission_id,tenant_id) VALUES({retired_edge},{role},{retired_id},NULL)')
        tx.query(f'DELETE FROM role_permission WHERE id={retired_edge}');tx.commit()
    rejected(lambda:apply(db,retirement,catalog,schemas))
    # Same-action phase preservation keeps the original permission/RP, but replaces
    # the source-condition revision so prior proof generations cannot be replayed.
    with MysqlTransaction(db) as tx:
        tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({role},{target},NULL)')
        same_edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f"INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES({same_edge},'{{\"kind\":\"constant\",\"value\":true}}',0)")
        same_source,same_fence=capture(tx);tx.commit()
    same=copy.deepcopy(plan);same.pop('legacyPayloadGovernance',None);same.update(commandId=str(uuid.uuid4()),sourceSha256=digest(same_source),preFenceSha256=digest(same_fence))
    same['grants'][0]['sourceRelationId']=same_edge
    require(not apply(db,same,catalog,schemas)['replayed'],'Same action applied')
    with MysqlTransaction(db) as tx:
        require(tx.query(f'SELECT enabled FROM permission WHERE id={target}')==['1'],'Same action target stays enabled')
        require(tx.query(f'SELECT id FROM role_permission WHERE id={same_edge}')==[str(same_edge)],'Same action RP retained')
        _,after_same=capture(tx)
        prior=next(g['generation'] for g in same_fence['generations'] if g['source_kind']=='CONDITION' and g['source_id']==same_edge)
        current=next(g['generation'] for g in after_same['generations'] if g['source_kind']=='CONDITION' and g['source_id']==same_edge)
        require(current>prior,'Same action original condition proof invalidated')
    require(apply(db,same,catalog,schemas)['replayed'],'Same action committed replay')
    # One permission may contain both a valid native same-action contribution and
    # an invalid historical owner edge. Retire the latter without disabling the former.
    with MysqlTransaction(db) as tx:
        tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({role},{target},1)')
        wrong_scope_edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        mixed_source,mixed_fence=capture(tx);tx.commit()
    mixed=copy.deepcopy(same);mixed.update(commandId=str(uuid.uuid4()),sourceSha256=digest(mixed_source),preFenceSha256=digest(mixed_fence))
    mixed['retirements']=[dict(permissionId=target,sourceRelationIds=[wrong_scope_edge],dispositionSha256='b'*64)]
    require(not apply(db,mixed,catalog,schemas)['replayed'],'Mixed same-action and explicit edge retirement applied')
    with MysqlTransaction(db) as tx:
        require(tx.query(f'SELECT enabled FROM permission WHERE id={target}')==['1'],'Mixed permission native capability remains enabled')
        require(tx.query(f'SELECT id FROM role_permission WHERE id={same_edge}')==[str(same_edge)],'Mixed valid same-action lineage retained')
        require(tx.query(f'SELECT COUNT(*) FROM role_permission WHERE id={wrong_scope_edge}')==['0'],'Mixed wrong-owner lineage removed')
        require(tx.query(f"SELECT COUNT(*) FROM pbac_conversion_retirement_receipt WHERE command_id='{mixed['commandId']}' AND source_relation_id={wrong_scope_edge}")==['1'],'Mixed exact retired edge has immutable receipt')
    require(apply(db,mixed,catalog,schemas)['replayed'],'Mixed exact UUID replay')
    from navigation_conversion import grant_for_source
    with MysqlTransaction(db) as tx:
        try:
            tx.query("INSERT INTO tenant(code,name,enabled,lifecycle_status) VALUES('owned-conversion-nav','Owned nav',TRUE,'ACTIVE')")
        except RuntimeError:
            # Only this artificial owned INSERT is diagnosed, never business SQL
            # or credential-bearing commands from the generic transaction tool.
            diagnostic=Path('/tmp/pbac-owned415-tenant-insert-diagnostic.txt')
            diagnostic.write_bytes(tx.process.stderr.read());diagnostic.chmod(0o600)
            raise
        tenant=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f"INSERT INTO role(role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES('TENANT',{tenant},'OWNED_NAV_ROLE','Owned nav role',TRUE,FALSE,'NORMAL','NONE',NOW())")
        navrole=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f"INSERT INTO role_data_scope(tenant_id,role_id,module,scope_type,access_type) VALUES({tenant},{navrole},'menu','ALL','READ')")
        navsources=[];navpermissions=[]
        for code in ('system:entry:view','scheduling:entry:view'):
            tx.query("INSERT INTO permission(permission_name,permission_code,enabled,tenant_id) VALUES('Owned nav source',"+literal(code)+f",TRUE,{tenant})")
            pid=int(tx.query('SELECT LAST_INSERT_ID()')[0]);navpermissions.append(pid)
            tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({navrole},{pid},{tenant})')
            navsources.append(int(tx.query('SELECT LAST_INSERT_ID()')[0]))
        tx.query(f"INSERT INTO permission(permission_name,permission_code,enabled,tenant_id) VALUES('Owned registered nav','navigation:menu:read',TRUE,{tenant})")
        navtarget=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        for mid,parent in ((900001,None),(900002,None),(900003,900001),(900004,None)):
            tx.query(f"INSERT INTO menu(id,tenant_id,resource_level,name,title,path,parent_id,type,enabled) VALUES({mid},{tenant},'TENANT','owned-{mid}','Owned','/owned/{mid}',"+literal(parent)+",0,TRUE)")
        tx.query(f"INSERT INTO menu_permission_requirement(menu_id,permission_id,tenant_id,requirement_group,negated,sort_order) VALUES(900001,{navpermissions[0]},{tenant},3,FALSE,9),(900002,{navpermissions[1]},{tenant},2,FALSE,8),(900003,{navpermissions[0]},{tenant},1,TRUE,7)")
        nav_source,nav_fence=capture(tx);nav_before=capture_navigation(tx);tx.commit()
    navplan=copy.deepcopy(plan);navplan.update(commandId=str(uuid.uuid4()),sourceSha256=digest(nav_source),preFenceSha256=digest(nav_fence),navigationSourceSha256=digest(nav_before))
    navplan['grants']=[grant_for_source(nav_source,nav_fence,nav_before,sid,'Owned exact entry subtree + actual menu READ tuple', 'e'*64) for sid in navsources]
    navplan['navigationRewrites']=[dict(requirementId=row['id'],sourcePermissionId=row['permission_id'],targetAction='navigation:menu:read') for row in nav_before['menu_permission_requirement'] if row['permission_id'] in navpermissions]
    broken=copy.deepcopy(navplan);broken['navigationRewrites']=broken['navigationRewrites'][:-1]
    rejected(lambda:apply(db,broken,catalog,schemas))
    result=apply(db,navplan,catalog,schemas);require(result['nativeGrantCount']==1,'Only proven same-role finite subtree union')
    with MysqlTransaction(db) as tx:
        after=capture_navigation(tx)
        old={row['id']:row for row in nav_before['menu_permission_requirement'] if row['permission_id'] in navpermissions}
        for row in after['menu_permission_requirement']:
            if row['id'] in old:
                require(row['permission_id']==navtarget,'Canonical nav requirement')
                require(all(row[key]==old[row['id']][key] for key in ('menu_id','tenant_id','negated','sort_order','requirement_group')),'Exact formula and ordering preserved')
        require(tx.query("SELECT COUNT(*) FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND tenant_id="+str(tenant))==['1'],'MENU_CONFIG version bumped')
        predicate=json.loads(bytes.fromhex(tx.query(f'SELECT HEX(condition_document) FROM pbac_grant_condition c JOIN role_permission r ON r.id=c.role_permission_id WHERE r.role_id={navrole} AND r.permission_id={navtarget}')[0]))
        require('900004' not in json.dumps(predicate),'Unrelated/future menus not granted')
        require(tx.query('SELECT COUNT(*) FROM pbac_conversion_navigation_receipt')==['3'],'Navigation mutation receipts')
    require(apply(db,navplan,catalog,schemas)['replayed'],'Nav UUID replay')
    # Whole captured carrier formulas: real UI DML distributes NOT(composite)
    # without changing it to AND of negations or clearing it into public access.
    with MysqlTransaction(db) as tx:
        # Isolate this owned formula fixture from unrelated fresh-install seed menus.
        # Their complete semantic conversion is tested by the full reviewed plan.
        for carrier in ('menu','ui_action','api_endpoint'):
            tx.query(f'UPDATE {carrier} SET enabled=0 WHERE id<900000')
        tx.query("INSERT INTO permission(permission_name,permission_code,module_code,action_code,enabled,tenant_id) VALUES('Owned carrier composite','platform:owned:carrier-composite','owned','carrier-composite',TRUE,NULL)")
        carrier_source=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({role},{carrier_source},NULL)')
        carrier_edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f"INSERT INTO ui_action(id,tenant_id,resource_level,name,action_key,page_path,enabled) VALUES(900010,NULL,'PLATFORM','OWNED_FORMULA','owned-formula','/owned',1)")
        tx.query(f'INSERT INTO ui_action_permission_requirement(ui_action_id,permission_id,requirement_group,negated,sort_order,tenant_id) VALUES(900010,{carrier_source},3,1,4,NULL),(900010,{target},3,0,5,NULL)')
        tx.query("INSERT INTO menu(id,tenant_id,resource_level,name,title,path,parent_id,type,enabled) VALUES(900020,NULL,'PLATFORM','owned-structural','Owned structural','/owned-structural',NULL,0,TRUE)")
        tx.query(f'INSERT INTO menu_permission_requirement(menu_id,permission_id,tenant_id,requirement_group,negated,sort_order) VALUES(900020,{carrier_source},NULL,7,FALSE,3),(900020,{target},NULL,9,TRUE,4)')
        cr,cf=capture(tx);cn=capture_navigation(tx);tx.commit()
    cp=copy.deepcopy(plan);cp.update(commandId=str(uuid.uuid4()),sourceSha256=digest(cr),preFenceSha256=digest(cf),navigationSourceSha256=digest(cn))
    cp['grants'][0]['sourceRelationId']=carrier_edge
    registered={o['action'] for o in catalog['operations']}
    referenced={row['permission_id'] for table in ('menu_permission_requirement','ui_action_permission_requirement','api_endpoint_permission_requirement') for row in cn[table]}
    permissions={p['id']:p for p in cr['permission']}
    cp['carrierTargets']=[dict(sourcePermissionId=pid,targetActions=([action,'platform:user:profile:create'] if pid==carrier_source else [permissions[pid]['permission_code']] if permissions[pid]['permission_code'] in registered else []),semanticEvidenceSha256='f'*64) for pid in sorted(referenced)]
    # Exact HTTP/UI closure may differ from the coarse permission's other consumers.
    # The two-action formula belongs only to this owned UI, with the original clause preserved.
    for reviewed in cp['carrierTargets']:
        if reviewed['sourcePermissionId']==carrier_source: reviewed['targetActions']=[action]
    cp['carrierTargets'].append(dict(carrierNamespace='ui_action',carrierId=900010,sourcePermissionId=carrier_source,targetActions=[action,'platform:user:profile:create'],semanticEvidenceSha256='e'*64))
    cp['carrierTargets'].extend(dict(carrierNamespace='menu',carrierId=900020,sourcePermissionId=pid,targetActions=[],structuralDirectory=True,semanticEvidenceSha256='d'*64) for pid in (carrier_source,target))
    # Existing original native target belongs to another committed contribution:
    # choose an independent actor role rather than overwrite an unknown grant.
    with MysqlTransaction(db) as tx:
        tx.query(f'DELETE FROM role_permission WHERE role_id={role} AND permission_id={target}')
        cr,cf=capture(tx);cn=capture_navigation(tx);tx.commit()
    cp.update(sourceSha256=digest(cr),preFenceSha256=digest(cf),navigationSourceSha256=digest(cn))
    with MysqlTransaction(db) as tx:
        tx.query("CREATE TRIGGER owned_carrier_receipt_fail BEFORE INSERT ON pbac_conversion_carrier_receipt FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned carrier audit rejection'");tx.commit()
    rejected(lambda:apply(db,cp,catalog,schemas))
    with MysqlTransaction(db) as tx:
        rolled,rolled_fence=capture(tx);rolled_carriers=capture_navigation(tx)
        require(digest(rolled)==cp['sourceSha256'] and digest(rolled_fence)==cp['preFenceSha256'] and digest(rolled_carriers)==cp['navigationSourceSha256'],'Generic carrier audit failure rolls back every source/condition/formula/version mutation')
        tx.query('DROP TRIGGER owned_carrier_receipt_fail');tx.commit()
    apply(db,cp,catalog,schemas)
    with MysqlTransaction(db) as tx:
        rows=tx.query('SELECT requirement_group,negated,permission_id FROM ui_action_permission_requirement WHERE ui_action_id=900010 ORDER BY requirement_group,sort_order')
        # NOT(read AND create) AND read simplifies one contradictory branch away.
        require(len(rows)==2 and sum(int(r.split('\t')[1]) for r in rows)==1,'Real De Morgan conjunction is exact')
        require(tx.query('SELECT enabled FROM ui_action WHERE id=900010')==['1'],'Conditional carrier retained')
        require(tx.query('SELECT enabled FROM menu WHERE id=900020')==['1'],'Structural directory remains enabled')
        require(tx.query('SELECT requirement_group,negated,permission_id FROM menu_permission_requirement WHERE menu_id=900020 ORDER BY requirement_group')==[f'7\t0\t{carrier_source}',f'9\t1\t{target}'],'Structural original grouped formula remains exact')
        require(tx.query("SELECT disposition FROM pbac_conversion_carrier_receipt WHERE command_id="+literal(cp['commandId'])+" AND carrier_namespace='menu' AND carrier_id=900020")==['STRUCTURAL_DIRECTORY'],'Distinct structural non-ALLOW audit receipt')
        require(tx.query("SELECT COUNT(*) FROM pbac_conversion_carrier_receipt WHERE command_id="+literal(cp['commandId']))!=['0'],'Same transaction generic carrier receipt')
    require(apply(db,cp,catalog,schemas)['replayed'],'Generic carrier UUID retry')
    # Exercise the live-schema SQL path against this explicitly owned test DB.
    # The operational transport callback is an isolated test boundary; it is not
    # evidence of actual standard_cluster maintenance authority.
    with MysqlTransaction(db) as tx:
        tx.query("INSERT INTO role(role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode,created_at) VALUES('PLATFORM',NULL,'OWNED_OFFLINE_ROLE','Owned offline role',TRUE,FALSE,'NORMAL','NONE',NOW())")
        offline_role=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query("INSERT INTO permission(permission_name,permission_code,module_code,action_code,enabled,tenant_id) VALUES('Owned offline source','platform:owned:offline-source','owned','offline-source',TRUE,NULL)")
        offline_permission=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({offline_role},{offline_permission},NULL)')
        offline_edge=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        before,before_fence=capture(tx);nav=capture_navigation(tx);server=tx.query('SELECT @@server_uuid')[0];tx.commit()
    binding=dict(database=db,namespace='owned-diagnostic',deploymentUid='owned-diagnostic',sourceDigest='1'*64,serverUuid=server)
    live=copy.deepcopy(plan);live.pop('operatorSubjectId')
    live.update(schemaVersion=3,environment='standard_cluster',commandId=str(uuid.uuid4()),operatorIdentity='owned-operator',changeTicketSha256='2'*64,approvalReviewSha256='3'*64,businessDeployment=binding,policyFence=dict(epoch=0,documentSha256=None),ownershipFence=None,sourceSha256=digest(before),preFenceSha256=digest(before_fence),navigationSourceSha256=digest(nav))
    live['grants'][0]['sourceRelationId']=offline_edge
    bad_head=copy.deepcopy(live);bad_head['policyFence']=dict(epoch=1,documentSha256='4'*64)
    rejected(lambda:apply(db,bad_head,catalog,schemas,binding,lambda:None))
    bad_server={**binding,'serverUuid':'not-the-actual-server'}
    rejected(lambda:apply(db,live,catalog,schemas,bad_server,lambda:None))
    calls=[]
    def expired():
        calls.append(True)
        if len(calls)>1:raise ValueError('Owned maintenance proof expired before commit')
    rejected(lambda:apply(db,live,catalog,schemas,binding,expired))
    with MysqlTransaction(db) as tx:
        unchanged,unchanged_fence=capture(tx)
        require(digest(unchanged)==live['sourceSha256'] and digest(unchanged_fence)==live['preFenceSha256'],'Live precommit operational expiry rolled back every source and generation')
        require(tx.query('SELECT COUNT(*) FROM pbac_conversion_batch_receipt WHERE command_id='+literal(live['commandId']))==['0'],'Expired operator created no receipt')
    require(not apply(db,live,catalog,schemas,binding,lambda:None)['replayed'],'Offline schema3 conversion applied')
    require(apply(db,live,catalog,schemas,binding,lambda:None)['replayed'],'Offline operator exact UUID replay')
    with MysqlTransaction(db) as tx:
        require(tx.query('SELECT operator_subject_id IS NULL,operator_identity FROM pbac_conversion_batch_receipt WHERE command_id='+literal(live['commandId']))==['1\towned-operator'],'Offline audit does not invent a runtime user')
        tx.query('UPDATE pbac_policy_head SET epoch=2 WHERE id=1');tx.commit()
    rejected(lambda:apply(db,live,catalog,schemas,binding,lambda:None))
    with MysqlTransaction(db) as tx:tx.query('UPDATE pbac_policy_head SET epoch=0 WHERE id=1');tx.commit()
    # Real frozen ownership PIP: original actor and every definition row stay
    # locked and exact; a rename, owner change, addition or deletion is drift.
    from definition_ownership_fence import capture as capture_owners, verify as verify_owners
    with MysqlTransaction(db) as tx:
        tx.query("INSERT INTO user(username,user_code,enabled) VALUES('owned_original_creator','OWNED_CREATOR',TRUE)")
        owner=int(tx.query('SELECT LAST_INSERT_ID()')[0])
        tx.query("INSERT INTO scheduling_task_type(tenant_id,code,name,created_by) VALUES(NULL,'OWNED_PIP_TYPE','Owned PIP type','owned_original_creator')")
        type_id=int(tx.query('SELECT LAST_INSERT_ID()')[0]);tx.commit()
    with MysqlTransaction(db) as tx:
        owners=capture_owners(tx,[owner]);tx.commit()
    owner_fence=dict(sourceSha256=digest(owners),snapshot=owners)
    with MysqlTransaction(db) as tx:
        verify_owners(tx,owner_fence)
        tx.query(f"UPDATE user SET username='owned_renamed_creator' WHERE id={owner}")
        rejected(lambda:verify_owners(tx,owner_fence))
    with MysqlTransaction(db) as tx:
        verify_owners(tx,owner_fence)
        tx.query(f"UPDATE scheduling_task_type SET created_by='another_owner' WHERE id={type_id}")
        rejected(lambda:verify_owners(tx,owner_fence))
    with MysqlTransaction(db) as tx:
        tx.query("INSERT INTO scheduling_task_type(tenant_id,code,name,created_by) VALUES(NULL,'OWNED_PIP_EXTRA','Owned PIP extra',NULL)")
        rejected(lambda:verify_owners(tx,owner_fence))
    with MysqlTransaction(db) as tx:
        tx.query(f'DELETE FROM scheduling_task_type WHERE id={type_id}')
        rejected(lambda:verify_owners(tx,owner_fence))
    with MysqlTransaction(db) as tx:
        verify_owners(tx,owner_fence)
        # The actual DDL must reject SQL NULL/UNKNOWN, not merely application code.
        columns='command_id,environment_name,database_name,source_sha256,pre_fence_sha256,catalog_sha256,plan_sha256,runtime_validation_sha256,write_freeze_sha256,post_source_sha256,post_fence_sha256,post_navigation_sha256,audit_document,created_at'
        values=','.join(literal(v) for v in [str(uuid.uuid4()),'owned-mysql',db]+['0'*64]*9)+",JSON_OBJECT(),NOW(6)"
        rejected(lambda:tx.query('INSERT INTO pbac_conversion_batch_receipt('+columns+') VALUES('+values+')'))
    print('Owned ownership PIP PASS: original actor rename, definition owner mutation, added/deleted definitions rejected; actual415 rejects null operator identities')
    print('Owned offline schema3 PASS: actual server/head pin, no runtime actor, precommit expiry rollback and advanced policy UUID rejection')
    print('Owned atomic conversion PASS: real415, drift, auditrollback, UUID/revoke/ABA, retirement, sameaction, finite nav union, grouped/negated rewrites, generic UI De Morgan/atomic receipt/retry and MENU_CONFIG')



if __name__=='__main__':main()
