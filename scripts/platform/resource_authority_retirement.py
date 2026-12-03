#!/usr/bin/env python3
"""Archive a finite set of unreferenced retired presentation carriers, never transfer grants."""
import json
from pathlib import Path
from resource_display_names import literal as lit

REASON = '473-unreferenced-authority-carriers'
TEMP = 'tmp_authority_retirement_473'
FIELDS = {'id':'BIGINT','tenant_id':'BIGINT','resource_level':'VARCHAR(16)','name':'VARCHAR(100)','title':'VARCHAR(100)',
'action_key':'VARCHAR(100)','page_path':'VARCHAR(200)','permission':'VARCHAR(100)','required_permission_id':'BIGINT',
'parent_menu_id':'BIGINT','sort':'INT','enabled':'INT','created_at':'DATETIME(6)','created_by':'BIGINT',
'updated_at':'DATETIME(6)','updated_by':'BIGINT','dependency_revision':'BIGINT','dependency_declared':'INT',
'parent_ui_action_id':'BIGINT','presentation_kind':'VARCHAR(16)','requirements_revision':'BIGINT'}

def validate(plan):
    if plan.get('schemaVersion') != 1 or not plan.get('entries'): raise ValueError('Finite reviewed plan required')
    seen=set()
    for r in plan['entries']:
        if set(r) != {'name','level','tenantId','path','retiredPermission','successorPath','successorKeys'}: raise ValueError('Unsupported mutation or missing proof')
        if r['level'] not in ('PLATFORM','TENANT') or (r['level']=='PLATFORM' and r['tenantId'] is not None) or (r['level']=='TENANT' and r['tenantId']!=1): raise ValueError('Explicit reviewed scope required')
        if not r['name'].endswith('-authority') or not r['retiredPermission'].startswith('system:') or not r['successorKeys']: raise ValueError('Retirement and replacement proof required')
        key=(r['level'],r['tenantId'],r['name'])
        if key in seen: raise ValueError('Duplicate source')
        seen.add(key)
    return plan['entries']

def definition(alias='u'):
    return 'JSON_OBJECT('+','.join(lit(k)+','+alias+'.`'+k+'`' for k in FIELDS)+')'

def guard(r):
    owner='NULL' if r['tenantId'] is None else str(r['tenantId'])
    s=f"u.tenant_id <=> {owner} AND BINARY u.resource_level=BINARY {lit(r['level'])} AND BINARY u.name=BINARY {lit(r['name'])} AND BINARY u.action_key=BINARY {lit(r['name'])} AND BINARY u.page_path=BINARY {lit(r['path'])}"
    s+=" AND u.enabled=0 AND u.presentation_kind='UI_ACTION' AND u.parent_ui_action_id IS NULL"
    s+=" AND NOT EXISTS(SELECT 1 FROM role_navigation_grant g WHERE g.carrier_type='UI_ACTION' AND g.carrier_id=u.id) AND NOT EXISTS(SELECT 1 FROM ui_action child WHERE child.parent_ui_action_id=u.id) AND NOT EXISTS(SELECT 1 FROM ui_action_api_dependency d WHERE d.ui_action_id=u.id) AND NOT EXISTS(SELECT 1 FROM pbac_platform_delete_initialization i WHERE i.ui_action_id=u.id)"
    s+=" AND EXISTS(SELECT 1 FROM pbac_conversion_carrier_receipt c WHERE c.carrier_namespace='ui_action' AND c.carrier_id=u.id AND c.scope_owner_id=COALESCE(u.tenant_id,0) AND c.disposition='RETIRE_NO_ALLOW')"
    s+=" AND NOT EXISTS(SELECT 1 FROM resource_lineage_repair_receipt a WHERE a.carrier_type='UI_ACTION' AND a.carrier_id=u.id)"
    s+=f" AND (SELECT COUNT(*) FROM ui_action_permission_requirement q WHERE q.ui_action_id=u.id)=1 AND EXISTS(SELECT 1 FROM ui_action_permission_requirement q JOIN permission p ON p.id=q.permission_id WHERE q.ui_action_id=u.id AND q.tenant_id <=> u.tenant_id AND q.requirement_group=0 AND q.negated=0 AND p.enabled=0 AND p.tenant_id <=> u.tenant_id AND BINARY p.permission_code=BINARY {lit(r['retiredPermission'])})"
    # Every replacement must retain a valid page/tab lineage, active requirement and deployed API mapping.
    for key in r['successorKeys']:
        s+=f" AND (SELECT COUNT(*) FROM ui_action n JOIN menu m ON m.id=n.parent_menu_id AND m.enabled=1 AND m.type=1 AND m.tenant_id <=> n.tenant_id AND BINARY m.resource_level=BINARY n.resource_level AND BINARY m.path=BINARY n.page_path WHERE n.tenant_id <=> u.tenant_id AND n.resource_level=u.resource_level AND n.enabled=1 AND BINARY n.page_path=BINARY {lit(r['successorPath'])} AND BINARY n.action_key=BINARY {lit(key)} AND (n.parent_ui_action_id IS NULL OR EXISTS(SELECT 1 FROM ui_action t WHERE t.id=n.parent_ui_action_id AND t.enabled=1 AND t.presentation_kind='TAB' AND t.parent_menu_id=m.id AND t.tenant_id <=> n.tenant_id AND t.resource_level=n.resource_level)) AND EXISTS(SELECT 1 FROM ui_action_permission_requirement q JOIN permission p ON p.id=q.permission_id WHERE q.ui_action_id=n.id AND p.enabled=1) AND EXISTS(SELECT 1 FROM ui_action_api_dependency d JOIN api_endpoint e ON e.id=d.api_endpoint_id WHERE d.ui_action_id=n.id AND e.enabled=1 AND e.tenant_id <=> n.tenant_id AND BINARY e.resource_level=BINARY n.resource_level))=1"
    return s

def sql(plan):
    rows=validate(plan)
    select='\nUNION ALL\n'.join('SELECT u.id FROM ui_action u WHERE '+guard(r) for r in rows)
    return f"""CREATE TEMPORARY TABLE {TEMP}(id BIGINT PRIMARY KEY);
INSERT INTO {TEMP}(id) {select};
INSERT INTO resource_lineage_repair_receipt(carrier_type,carrier_id,tenant_id,resource_level,original_document,reason,created_at)
SELECT 'UI_ACTION',u.id,u.tenant_id,u.resource_level,JSON_OBJECT('definition',{definition()},'requirements',(SELECT JSON_ARRAYAGG(JSON_OBJECT('id',q.id,'created_by',q.created_by,'updated_by',q.updated_by,'tenant_id',q.tenant_id,'ui_action_id',q.ui_action_id,'requirement_group',q.requirement_group,'sort_order',q.sort_order,'permission_id',q.permission_id,'negated',q.negated,'created_at',q.created_at,'updated_at',q.updated_at)) FROM ui_action_permission_requirement q WHERE q.ui_action_id=u.id),'apiDependencies',JSON_ARRAY()),{lit(REASON)},NOW(6) FROM ui_action u JOIN {TEMP} c ON c.id=u.id;
DELETE q FROM ui_action_permission_requirement q JOIN {TEMP} c ON c.id=q.ui_action_id;
DELETE u FROM ui_action u JOIN {TEMP} c ON c.id=u.id;
INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at)
SELECT 'MENU_CONFIG',r.tenant_id,r.resource_level,r.tenant_id,UUID(),1,{lit(REASON)},NOW(),NOW() FROM resource_lineage_repair_receipt r JOIN {TEMP} c ON c.id=r.carrier_id WHERE r.carrier_type='UI_ACTION' AND BINARY r.reason=BINARY {lit(REASON)} GROUP BY r.tenant_id,r.resource_level
ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason={lit(REASON)},updated_at=NOW();
DROP TEMPORARY TABLE {TEMP};
"""

def rollback():
    cols=','.join('`'+k+'`' for k in FIELDS)
    typed=','.join('`'+k+'` '+typ+" PATH '$."+k+"' NULL ON EMPTY NULL ON ERROR" for k,typ in FIELDS.items())
    req={'id':'BIGINT','created_by':'BIGINT','updated_by':'BIGINT','tenant_id':'BIGINT','ui_action_id':'BIGINT','requirement_group':'INT','sort_order':'INT','permission_id':'BIGINT','negated':'INT','created_at':'DATETIME(6)','updated_at':'DATETIME(6)'}
    return f"""INSERT INTO ui_action({cols}) SELECT {','.join('j.`'+k+'`' for k in FIELDS)} FROM resource_lineage_repair_receipt r JOIN JSON_TABLE(r.original_document,'$.definition' COLUMNS({typed})) j WHERE BINARY r.reason=BINARY {lit(REASON)} AND r.carrier_type='UI_ACTION' AND NOT EXISTS(SELECT 1 FROM ui_action u WHERE u.id=j.id OR (u.tenant_id <=> j.tenant_id AND BINARY u.resource_level=BINARY j.resource_level AND (BINARY u.name=BINARY j.name OR (BINARY u.page_path=BINARY j.page_path AND BINARY u.action_key=BINARY j.action_key))));
INSERT INTO ui_action_permission_requirement({','.join('`'+k+'`' for k in req)}) SELECT {','.join('j.`'+k+'`' for k in req)} FROM resource_lineage_repair_receipt r JOIN ui_action u ON u.id=r.carrier_id JOIN JSON_TABLE(r.original_document,'$.requirements[*]' COLUMNS({','.join('`'+k+'` '+typ+" PATH '$."+k+"' NULL ON EMPTY NULL ON ERROR" for k,typ in req.items())})) j WHERE BINARY r.reason=BINARY {lit(REASON)} AND r.carrier_type='UI_ACTION' AND {definition()}=JSON_EXTRACT(r.original_document,'$.definition') AND NOT EXISTS(SELECT 1 FROM ui_action_permission_requirement q WHERE q.ui_action_id=u.id);
UPDATE runtime_version_signal v JOIN (SELECT DISTINCT tenant_id,resource_level FROM resource_lineage_repair_receipt WHERE BINARY reason=BINARY {lit(REASON)}) r ON v.tenant_id <=> r.tenant_id AND BINARY v.scope_type=BINARY r.resource_level SET v.version_value=UUID(),v.version_seq=v.version_seq+1,v.reason='rollback-473-unreferenced-authority-carriers',v.updated_at=NOW() WHERE v.version_domain='MENU_CONFIG';
"""

def migration(plan):
    return {'databaseChangeLog':[{'changeSet':{'id':REASON,'author':'tiny-platform','runInTransaction':True,'preConditions':[{'onFail':'HALT'},{'onError':'HALT'},{'dbms':{'type':'mysql'}}],'changes':[{'sql':{'splitStatements':True,'sql':sql(plan)}}],'rollback':[{'sql':{'splitStatements':True,'sql':rollback()}}]}}]}

if __name__=='__main__':
    root=Path(__file__).resolve().parents[2]
    plan=json.loads(Path(__file__).with_name('resource-authority-retirement-reviewed.json').read_text())
    (root/'tiny-platform-boot/src/main/resources/db/changelog/473-unreferenced-authority-carriers.json').write_text(json.dumps(migration(plan),ensure_ascii=False,indent=2)+'\n')
