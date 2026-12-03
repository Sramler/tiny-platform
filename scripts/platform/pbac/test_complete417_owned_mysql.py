"""Whole actual417 relation/contribution distribution in an explicitly owned schema.

Uses no production credentials or business bodies. Stable source IDs in the restricted
snapshot are remapped only to avoid fixture key collisions; original predicates remain
unchanged. This is executable conversion evidence, not standard-cluster apply authority.
"""
import copy,json,os,uuid,hashlib
from pathlib import Path
from authority_snapshot import digest
from atomic_conversion import apply,capture,document,compile_changes
from mysql_transaction import MysqlTransaction,literal
from navigation_conversion import capture_navigation

ROOT=Path('deploy/standard_cluster/.local/pbac')
def insert(tx,table,row):
    try:tx.query('INSERT INTO `'+table+'` ('+','.join('`'+c+'`' for c in row)+') VALUES ('+','.join(literal(v) for v in row.values())+')')
    except RuntimeError:
        import re
        error=tx.process.stderr.read().decode(errors='replace')
        safe=re.search(r"Unknown column '[^']+'|Column '[^']+' cannot be null|Field '[^']+' doesn't have a default value|Data too long for column '[^']+'|Check constraint '[^']+' is violated|for key '[^']+'",error) or re.search(r'ERROR [0-9]+',error)
        raise ValueError('Owned fixture '+table+' schema failure: '+(safe.group(0) if safe else 'details suppressed')) from None
def main():
    db=os.environ['DB_NAME']
    if not db.startswith('tp_pbac_') or len(db)!=40:raise ValueError('Owned schema only')
    src=json.loads((ROOT/'authority-20261009T031144Z-85b6da22e6c644fb8027482ee47d389e.json').read_text())['relations']
    inp=json.loads((ROOT/'actual417-execution-writer-input-20261009.json').read_text())
    revision=os.environ.get('PBAC_ACTUAL_APP_REVISION','r15')
    if not revision.startswith('r') or not revision[1:].isdigit():raise ValueError('Canonical actual-app revision required')
    cat=json.loads((ROOT/('pbac-operation-catalog-actual-app-20261009-'+revision+'.json')).read_text());schemas=json.loads((ROOT/('pbac-operation-schemas-actual-app-20261009-'+revision+'.json')).read_text())
    keep_forward=os.environ.get('PBAC_KEEP_FORWARD_CARRIERS')=='1'
    offset=10000000;pm={};rm={r['id']:offset+r['id'] for r in src['role']};em={e['id']:offset+e['id'] for e in src['role_permission']}
    with MysqlTransaction(db) as tx:
        forward_navigation=capture_navigation(tx) if keep_forward else None
        # Isolate the exact captured source distribution from migration demonstration grants.
        for table in ('pbac_grant_condition','role_permission','role_assignment','role_hierarchy','role_data_scope_item','role_data_scope'):tx.query('DELETE FROM `'+table+'`')
        owners=sorted({r['tenant_id'] for t in src.values() for r in t if r.get('tenant_id') is not None})
        for tid in owners:
            if tx.query('SELECT id FROM tenant WHERE id='+str(tid)):continue
            insert(tx,'tenant',dict(id=tid,code='OWNED_FULL417_'+str(tid),name='Owned finite conversion scope',lifecycle_status='ACTIVE',enabled=True))
        subjects=sorted({a['principal_id'] for a in src['role_assignment']}|{a['user_id'] for a in src['tenant_user']})
        ownership=json.loads((ROOT/'definition-ownership-6467348f8a0142b092986dd011d2f589.json').read_text())['ownershipFence']['snapshot']
        names={u['id']:u['username'] for u in ownership['subjects']}
        subjects=sorted(set(subjects)|set(names))
        tx.query("UPDATE user SET username=CONCAT('owned-preexisting-',id)")
        for sid in subjects:
            if tx.query('SELECT id FROM user WHERE id='+str(sid)):
                tx.query('UPDATE user SET username='+literal(names.get(sid,'owned-full417-'+str(sid)))+' WHERE id='+str(sid))
            else:insert(tx,'user',dict(id=sid,username=names.get(sid,'owned-full417-'+str(sid)),user_code='owned-full417-'+str(sid),enabled=True,account_non_expired=True,account_non_locked=True,credentials_non_expired=True))
        for p in src['permission']:
            matches=tx.query('SELECT id FROM permission WHERE tenant_id <=> '+literal(p['tenant_id'])+' AND permission_code='+literal(p['permission_code']))
            if len(matches)>1:raise ValueError('Owned duplicate scope definition')
            if matches:
                pm[p['id']]=int(matches[0]);tx.query('UPDATE permission SET enabled='+literal(p['enabled'])+' WHERE id='+matches[0])
            else:
                row={**p,'id':offset+p['id'],'permission_name':'Owned source '+str(p['id'])};insert(tx,'permission',row);pm[p['id']]=row['id']
        for role in src['role']:insert(tx,'role',{**role,'id':rm[role['id']],'code':'OWNED_FULL417_ROLE_'+str(role['id']),'name':'Owned actual source '+str(role['id']),'builtin':False,'risk_level':'NORMAL','approval_mode':'NONE'})
        for edge in src['role_permission']:insert(tx,'role_permission',{**edge,'id':em[edge['id']],'role_id':rm[edge['role_id']],'permission_id':pm[edge['permission_id']]})
        for a in src['role_assignment']:insert(tx,'role_assignment',{**a,'id':offset+a['id'],'role_id':rm[a['role_id']],'granted_at':'2026-10-09 00:00:00','updated_at':'2026-10-09 00:00:00'})
        for h in src['role_hierarchy']:insert(tx,'role_hierarchy',{**h,'id':offset+h['id'],'parent_role_id':rm.get(h['parent_role_id'],offset+h['parent_role_id']),'child_role_id':rm.get(h['child_role_id'],offset+h['child_role_id'])})
        for scope in src['role_data_scope']:insert(tx,'role_data_scope',{**scope,'id':offset+scope['id'],'role_id':rm[scope['role_id']]})
        for member in src['tenant_user']:
            if not tx.query('SELECT id FROM tenant_user WHERE tenant_id='+str(member['tenant_id'])+' AND user_id='+str(member['user_id'])):insert(tx,'tenant_user',{**member,'id':offset+member['id']})
        # Install the finite target definitions only; no native role bindings here.
        original_edges={e['id']:e for e in src['role_permission']}
        for g in inp['grants']:
            owner=original_edges[g['sourceRelationId']]['tenant_id'];action=g['targetAction']
            rows=tx.query('SELECT id FROM permission WHERE tenant_id <=> '+literal(owner)+' AND permission_code='+literal(action))
            if not rows:insert(tx,'permission',dict(tenant_id=owner,permission_code=action,permission_name='Owned target',module_code='owned',action_code='owned',enabled=True))
        # Only ID/scope/original owner facts are copied. Required definition fields
        # are fresh owned placeholders, never original business parameters.
        for table,source_rows in ownership['relations'].items():
            for source_row in source_rows:
                if tx.query('SELECT id FROM `'+table+'` WHERE id='+str(source_row['id'])):
                    tx.query('UPDATE `'+table+'` SET '+','.join('`'+k+'`='+literal(v) for k,v in source_row.items() if k!='id')+' WHERE id='+str(source_row['id']))
                    continue
                columns=tx.query("SELECT COLUMN_NAME,DATA_TYPE,COLUMN_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME="+literal(table)+" AND IS_NULLABLE='NO' AND COLUMN_DEFAULT IS NULL AND EXTRA NOT LIKE '%auto_increment%' AND EXTRA NOT LIKE '%GENERATED%'")
                row={**source_row}
                for column in columns:
                    name,kind,definition=column.split('\t')
                    if name in row:continue
                    if name=='task_type_id':row[name]=ownership['relations']['scheduling_task_type'][0]['id']
                    elif kind=='enum':row[name]=definition.split("'")[1]
                    elif kind=='json':row[name]='{}'
                    elif kind in ('datetime','timestamp','date'):row[name]='2026-10-09 00:00:00'
                    elif kind in ('bigint','int','tinyint','smallint','decimal','double','float'):row[name]=0
                    else:row[name]='owned-'+str(source_row['id'])
                insert(tx,table,row)
        from definition_ownership_fence import capture as capture_ownership
        owned_ownership=capture_ownership(tx,[u['id'] for u in ownership['subjects']])
        # Exact source carrier metadata, without components or business bodies.
        original_navigation=json.loads((ROOT/'carrier-authority-9917899e4a1f4147a015876ff0ec48db.json').read_text())['relations']
        if not keep_forward:
            for table in ('menu_permission_requirement','ui_action_permission_requirement','api_endpoint_permission_requirement','ui_action','api_endpoint','menu'):tx.query('DELETE FROM `'+table+'`')
            for table in ('menu','ui_action','api_endpoint'):
                for source_row in original_navigation[table]:
                    row=copy.deepcopy(source_row)
                    if row.get('required_permission_id') is not None:row['required_permission_id']=pm[row['required_permission_id']]
                    # Snapshot fields intentionally omit descriptive body/configuration.
                    if table=='menu':row.update(name='Owned menu '+str(row['id']),title='Owned captured menu')
                    elif table=='ui_action':row.update(name='Owned UI '+str(row['id']))
                    else:row.update(name='Owned API '+str(row['id']))
                    insert(tx,table,row)
            for table in ('menu_permission_requirement','ui_action_permission_requirement','api_endpoint_permission_requirement'):
                for row in original_navigation[table]:insert(tx,table,{**row,'permission_id':pm[row['permission_id']]})
        if keep_forward:
            # Keep forward native API/UI untouched; original finite menu identities
            # survive requirements normalization rather than aliasing seed IDs.
            for table in ('menu_permission_requirement','menu'):tx.query('DELETE FROM `'+table+'`')
            for source_row in original_navigation['menu']:
                row=copy.deepcopy(source_row)
                if row.get('required_permission_id') is not None:row['required_permission_id']=pm[row['required_permission_id']]
                row.update(name='Owned menu '+str(row['id']),title='Owned captured menu');insert(tx,'menu',row)
            for row in original_navigation['menu_permission_requirement']:insert(tx,'menu_permission_requirement',{**row,'permission_id':pm[row['permission_id']]})
            by_identity={(m['tenant_id'],m['resource_level'],m['path']):m['id'] for m in original_navigation['menu']}
            ids={m['id']:by_identity.get((m['tenant_id'],m['resource_level'],m['path']),20000000+m['id']) for m in forward_navigation['menu']}
            for m in forward_navigation['menu']:
                row=copy.deepcopy(m);row['id']=ids[m['id']];row['parent_id']=ids.get(m['parent_id'],m['parent_id'])
                if row['id'] in by_identity.values():
                    tx.query('UPDATE menu SET '+','.join('`'+k+'`='+literal(v) for k,v in row.items() if k!='id')+' WHERE id='+str(row['id']))
                else:
                    row.update(name='Owned forward menu '+str(row['id']),title='Owned native menu');insert(tx,'menu',row)
                tx.query('DELETE FROM menu_permission_requirement WHERE menu_id='+str(row['id']))
            for q in forward_navigation['menu_permission_requirement']:
                row=copy.deepcopy(q);row['id']=20000000+row['id'];row['menu_id']=ids[row['menu_id']];insert(tx,'menu_permission_requirement',row)
        legacy_navigation={table:copy.deepcopy(original_navigation[table]) for table in ('menu','menu_permission_requirement')}
        for menu in legacy_navigation['menu']:
            if menu.get('required_permission_id') is not None:menu['required_permission_id']=pm[menu['required_permission_id']]
        for requirement in legacy_navigation['menu_permission_requirement']:requirement['permission_id']=pm[requirement['permission_id']]
        # Explicit finite carrier definitions are catalog declarations, never role grants.
        carrier_review=json.loads((ROOT/'actual-all-carrier-execution-plan-20261009.json').read_text())
        if not keep_forward:
            carrier_maps={table:{c['id']:c for c in original_navigation[table]} for table in ('menu','ui_action','api_endpoint')}
            for projection in carrier_review['carrierTargets']:
                owner=carrier_maps[projection['carrierNamespace']][projection['carrierId']]['tenant_id']
                for action in projection['targetActions']:
                    rows=tx.query('SELECT id FROM permission WHERE tenant_id <=> '+literal(owner)+' AND permission_code='+literal(action))
                    if not rows:insert(tx,'permission',dict(tenant_id=owner,permission_code=action,permission_name='Owned finite carrier target',module_code='owned',action_code='owned',enabled=True))
        if keep_forward:
            from rebind_post_ddl_carrier_plan import rebind
            preliminary_relations,_=capture(tx);preliminary_nav=capture_navigation(tx)
            preliminary_review=rebind(dict(relations=original_navigation),carrier_review,dict(relations={**preliminary_nav,'permission':preliminary_relations['permission']}),cat,json.loads((ROOT/('pbac-http-entrypoints-actual-app-20261009-'+revision+'.json')).read_text()))
            if preliminary_review['unresolved']:raise ValueError('Current native declaration review remains incomplete')
            maps={t:{c['id']:c for c in preliminary_nav[t]} for t in ('menu','ui_action','api_endpoint')}
            for item in preliminary_review['carrierTargets']:
                owner=maps[item['carrierNamespace']][item['carrierId']]['tenant_id']
                for action in item['targetActions']:
                    rows=tx.query('SELECT id FROM permission WHERE tenant_id <=> '+literal(owner)+' AND permission_code='+literal(action))
                    if not rows:insert(tx,'permission',dict(tenant_id=owner,permission_code=action,permission_name='Owned reviewed forward carrier declaration',module_code='owned',action_code='owned',enabled=True))
        relations,fences=capture(tx);navigation=capture_navigation(tx);tx.commit()
    grants=copy.deepcopy(inp['grants'])
    for g in grants:
        g['sourceRelationId']=em[g['sourceRelationId']]
        if g['legacyExecutionBinding']['conditionId'] is not None:g['legacyExecutionBinding']['conditionId']+=offset
    retirements=copy.deepcopy(inp['retirements'])
    for r in retirements:r['permissionId']=pm[r['permissionId']];r['sourceRelationIds']=[em[i] for i in r['sourceRelationIds']]
    unions=copy.deepcopy(inp.get('reviewedSourceUnions',[]))
    for u in unions:
        u['roleId']=rm[u['roleId']]
        for c in u['contributions']:c['sourceRelationId']=em[c['sourceRelationId']]
    # Preserve actual source list predicates; the production ownership comparison
    # is separately held through the full live command. Owned fixture supplies exact
    # captured PIP to the compiler and tests SQL before any future live execution.
    _,groups,_=compile_changes(relations,fences,cat,schemas,grants,retirements,navigation,owned_ownership,unions,legacy_navigation if keep_forward else None)
    if len(groups)!=663:raise AssertionError('Complete native distribution changed')
    print('Whole actual417 compiler PASS: 417 sources, 948 contributions, 663 bindings; owned SQL setup complete')
    # The owned snapshot exactness is checked again under the writer transaction.
    plan=dict(schemaVersion=2,commandId=str(uuid.uuid4()),operatorSubjectId=7,environment='owned-mysql',database=db,sourceSha256=digest(relations),preFenceSha256=digest(fences),catalogSha256=digest(cat),schemaSha256=digest(schemas),runtimeValidationSha256='a'*64,writeFreezeSha256='b'*64,navigationSourceSha256=digest(navigation),navigationRewrites=[],carrierTargets=[],grants=grants,retirements=retirements,reviewedSourceUnions=unions,ownershipFence=dict(sourceSha256=digest(owned_ownership),snapshot=owned_ownership))
    if keep_forward:plan['legacyNavigationFence']=dict(sourceSha256=digest(legacy_navigation),semanticEvidenceSha256=digest(inp),snapshot=legacy_navigation)
    # Captured SELF PIP regeneration is compiler-owned above; actual immutable
    # definition data is installed by the strict owned harness before execution.
    carrier_review=json.loads((ROOT/'actual-all-carrier-execution-plan-20261009.json').read_text())
    if carrier_review['unresolved']:raise ValueError('Whole actual carrier review remains incomplete')
    if keep_forward:
        from rebind_post_ddl_carrier_plan import rebind
        original_doc=json.loads((ROOT/'carrier-authority-9917899e4a1f4147a015876ff0ec48db.json').read_text())
        current_doc=dict(schemaVersion=1,relations={**navigation,'permission':relations['permission']})
        carrier_review=rebind(original_doc,carrier_review,current_doc,cat,json.loads((ROOT/('pbac-http-entrypoints-actual-app-20261009-'+revision+'.json')).read_text()))
        if carrier_review['unresolved']:raise ValueError('Post-DDL current carrier review remains incomplete')
    plan['carrierTargets']=copy.deepcopy(carrier_review['carrierTargets'])
    if not keep_forward:
        for target in plan['carrierTargets']:target['sourcePermissionId']=pm[target['sourcePermissionId']]
    plan['authenticationProtocolRuntime']=carrier_review['authenticationProtocolRuntime']
    # Exercise failure at the final same-transaction receipt after all source/carrier writes.
    with MysqlTransaction(db) as tx:
        tx.query("CREATE TRIGGER owned_whole417_receipt_failure BEFORE INSERT ON pbac_conversion_batch_receipt FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned whole batch failure'");tx.commit()
    failed=False
    try:apply(db,plan,cat,schemas)
    except RuntimeError:failed=True
    if not failed:raise AssertionError('Whole receipt failure did not roll back')
    with MysqlTransaction(db) as tx:
        tx.query('DROP TRIGGER owned_whole417_receipt_failure')
        current,current_fences=capture(tx);current_nav=capture_navigation(tx)
        if (digest(current),digest(current_fences),digest(current_nav))!=(plan['sourceSha256'],plan['preFenceSha256'],plan['navigationSourceSha256']):raise AssertionError('Whole batch partial state survived final audit failure')
        tx.commit()
    result=apply(db,plan,cat,schemas)
    if result['nativeGrantCount']!=663:raise AssertionError('Complete applied distribution changed')
    if not apply(db,plan,cat,schemas)['replayed']:raise AssertionError('Whole UUID replay changed')
    print('Whole actual417 SQL final-receipt rollback/apply/replay PASS')
    if keep_forward:
        with MysqlTransaction(db) as tx:
            final_nav=capture_navigation(tx)
            for item in carrier_review['preservedNativeDeclarations']:
                table=item['namespace'];cid=item['id']
                before=next(c for c in navigation[table] if c['id']==cid)
                after=next(c for c in final_nav[table] if c['id']==cid)
                if any(before[k]!=after[k] for k in before if k!='required_permission_id') or after['required_permission_id'] is not None:raise AssertionError('Fresh native carrier identity/state changed')
                req_table=table+'_permission_requirement';fk=table+'_id'
                def formula(rows):
                    return sorted((q['permission_id'],q['requirement_group'],q['negated'],q['sort_order']) for q in rows if q[fk]==cid)
                if formula(navigation[req_table])!=formula(final_nav[req_table]):raise AssertionError('Fresh native full grouped formula changed')
            tx.commit()
        print('Whole current fullmaster native carrier identity/group/negation preservation PASS:',len(carrier_review['preservedNativeDeclarations']))
    # A private compiler candidate is tested explicitly, never silently installed.
    if os.environ.get('PBAC_NAV_SQL_CP'):
        import subprocess
        process=subprocess.run(['java','-cp',os.environ['PBAC_NAV_SQL_CP'],'ActualNavigationSqlBudget',str(ROOT/'actual417-source-aggregation-input-20261009.json')],env=os.environ)
        if process.returncode:raise AssertionError('Whole assigned actor/scope NAV SQL/PDP budget gate')
    # Same native ID/condition regrant must change generation and reject the old receipt.
    with MysqlTransaction(db) as tx:
        row=tx.query('SELECT target_role_permission_id FROM pbac_conversion_grant_lineage WHERE command_id='+literal(plan['commandId'])+' ORDER BY target_role_permission_id LIMIT 1')[0]
        native_id=int(row)
        native=tx.query('SELECT role_id,permission_id,COALESCE(tenant_id,0) FROM role_permission WHERE id='+str(native_id))[0].split('\t')
        condition=tx.query('SELECT condition_document FROM pbac_grant_condition WHERE role_permission_id='+str(native_id))[0]
        tx.query('DELETE FROM role_permission WHERE id='+str(native_id))
        insert(tx,'role_permission',dict(id=native_id,role_id=int(native[0]),permission_id=int(native[1]),tenant_id=None if native[2]=='0' else int(native[2])))
        insert(tx,'pbac_grant_condition',dict(role_permission_id=native_id,condition_document=condition,revision=0));tx.commit()
    try:apply(db,plan,cat,schemas)
    except ValueError as rejected:
        if 'replay cannot recreate grants' not in str(rejected):raise
    else:raise AssertionError('Old committed conversion resurrected after native source ABA')
    print('Whole actual417 SQL same-ID regrant receipt rejection PASS')
if __name__=='__main__':main()
