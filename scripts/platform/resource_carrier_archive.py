#!/usr/bin/env python3
"""Generate exact, reviewed retirement archives. Never grant, enable, rename or redirect carriers."""
import json,re
from pathlib import Path
from resource_display_names import literal as lit

REASON='474-reviewed-retired-carriers'
TABLE='resource_carrier_archive'
NAMES=('menu','ui_action','api_endpoint')
ROOT=Path(__file__).resolve().parents[2]
SCHEMA=json.loads(Path(__file__).with_name('resource-carrier-archive-schema.json').read_text())

def js(value): return 'CAST('+lit(json.dumps(value,ensure_ascii=False,separators=(',',':')))+' AS JSON)'
def eq(a,b):return 'CAST('+a+' AS BINARY)=CAST('+b+' AS BINARY)'
def obj(table,alias):
    return 'JSON_OBJECT('+','.join(lit(k)+','+('CAST('+alias+'.`'+k+'` AS UNSIGNED)' if typ.startswith('bit') else alias+'.`'+k+'`') for k,typ in SCHEMA[table].items())+')'
def same_json(left,right):return 'SHA2(CAST('+left+' AS CHAR),256)=SHA2(CAST('+right+' AS CHAR),256)'
def temp(t):return 'tmp_archive474_'+t

def validate(plan):
    if set(plan)!={'schemaVersion','entries','preserved'} or plan['schemaVersion']!=1 or not plan['entries']:raise ValueError('Finite reviewed archive plan required')
    seen=set()
    for r in plan['entries']:
        if set(r) != {'namespace','source','requirements','replacementMode','replacements','reason','evidence','conversion','decision'} | ({'deploymentProof'} if r.get('namespace')=='api_endpoint' else set()):raise ValueError('Unreviewed fields prohibited')
        t=r['namespace'];s=r['source'];key=(t,s['id'])
        if t not in NAMES or set(s)!=set(SCHEMA[t]) or s['enabled']!=0 or key in seen:raise ValueError('Exact disabled source schema and unique namespace required')
        seen.add(key)
        if r['decision']!='ARCHIVE' or r['replacementMode']!='NON_EQUIVALENT_RETIREMENT' or not r['reason'] or not r['evidence']:raise ValueError('Explicit retirement proof required')
        for path in r['evidence']:
            if not (ROOT/path).is_file():raise ValueError('Missing evidence: '+path)
        req=t+'_permission_requirement'
        if any(set(q)!=set(SCHEMA[req]) or q[t+'_id']!=s['id'] for q in r['requirements']):raise ValueError('Complete requirement records required')
        if len({q['id'] for q in r['requirements']})!=len(r['requirements']):raise ValueError('Duplicate requirement')
        for p in r['replacements']:
            if p['namespace'] not in NAMES or not p['definition']['enabled']:raise ValueError('Only live proof counterparts allowed')
        if t=='api_endpoint':
            b=r['deploymentProof']['binding']
            if b and (b['scope']==s['resource_level'] or b['scope']=='PLATFORM_OR_TENANT'):raise ValueError('A valid scoped deployment is not retired')
    return plan['entries']

def guard(r):
    t=r['namespace'];s=r['source'];req=t+'_permission_requirement'
    checks=[same_json(obj(t,'o'),js(s)),f'o.enabled=0',f"NOT EXISTS(SELECT 1 FROM {TABLE} a WHERE a.carrier_namespace='{t}' AND a.carrier_id=o.id)",f"NOT EXISTS(SELECT 1 FROM role_navigation_grant g WHERE g.carrier_type='{t.upper()}' AND g.carrier_id=o.id)",f'(SELECT COUNT(*) FROM {req} q WHERE q.{t}_id=o.id)={len(r["requirements"])}']
    for q in r['requirements']:checks.append(f'EXISTS(SELECT 1 FROM {req} q WHERE q.{t}_id=o.id AND '+same_json(obj(req,'q'),js(q))+')')
    if t=='ui_action':checks += ['NOT EXISTS(SELECT 1 FROM ui_action c WHERE c.parent_ui_action_id=o.id)','NOT EXISTS(SELECT 1 FROM ui_action_api_dependency d WHERE d.ui_action_id=o.id)','NOT EXISTS(SELECT 1 FROM pbac_platform_delete_initialization i WHERE i.ui_action_id=o.id)']
    elif t=='menu':checks += ['NOT EXISTS(SELECT 1 FROM menu_api_dependency d WHERE d.menu_id=o.id)']
    else:
        checks += ['NOT EXISTS(SELECT 1 FROM menu_api_dependency d WHERE d.api_endpoint_id=o.id)','NOT EXISTS(SELECT 1 FROM ui_action_api_dependency d WHERE d.api_endpoint_id=o.id)']
        proof=r['deploymentProof'];condition=eq('b.http_method',lit(s['method']))+' AND '+eq("REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}')",lit(proof['normalizedPath']))
        b=proof['binding']
        if b:checks.append('EXISTS(SELECT 1 FROM api_resource_binding b WHERE '+condition+' AND '+eq('b.scope',lit(b['scope']))+')')
        else:checks.append('NOT EXISTS(SELECT 1 FROM api_resource_binding b WHERE '+condition+')')
        # Even a newly registered compatible binding blocks archive.
        checks.append('NOT EXISTS(SELECT 1 FROM api_resource_binding b WHERE '+condition+" AND b.scope IN('PLATFORM_OR_TENANT',"+lit(s['resource_level'])+'))')
    c=r.get('conversion')
    if c:checks.append("EXISTS(SELECT 1 FROM pbac_conversion_carrier_receipt c WHERE c.carrier_namespace='"+t+"' AND c.carrier_id=o.id AND c.scope_owner_id=COALESCE(o.tenant_id,0) AND c.disposition='"+c['disposition']+"')")
    for p in r['replacements']:
        checks.append('EXISTS(SELECT 1 FROM '+p['namespace']+' n WHERE '+same_json(obj(p['namespace'],'n'),js(p['definition']))+' AND n.enabled=1)')
    return ' AND '.join(checks)

def structure():
    return [f"CREATE TABLE {TABLE}(carrier_namespace VARCHAR(16) NOT NULL,carrier_id BIGINT NOT NULL,tenant_id BIGINT NULL,resource_level VARCHAR(16) NOT NULL,original_document JSON NOT NULL,proof_document JSON NOT NULL,reason VARCHAR(100) NOT NULL,created_at DATETIME(6) NOT NULL,PRIMARY KEY(carrier_namespace,carrier_id),CONSTRAINT ck_carrier_archive_namespace CHECK(carrier_namespace IN('menu','ui_action','api_endpoint'))) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;",
    f"CREATE TRIGGER resource_carrier_archive_no_update BEFORE UPDATE ON {TABLE} FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Resource carrier archive is immutable';",
    f"CREATE TRIGGER resource_carrier_archive_no_delete BEFORE DELETE ON {TABLE} FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Resource carrier archive is immutable';"]

def sql(plan):
    rows=validate(plan);out=[]
    for t in NAMES:out.append(f'CREATE TEMPORARY TABLE {temp(t)}(id BIGINT PRIMARY KEY,proof JSON NOT NULL);')
    for r in rows:
        t=r['namespace'];proof={k:r[k] for k in ('reason','evidence','conversion','replacementMode','replacements')}
        if t=='api_endpoint':proof['deploymentProof']=r['deploymentProof']
        out.append(f'INSERT INTO {temp(t)}(id,proof) SELECT o.id,{js(proof)} FROM {t} o WHERE '+guard(r)+';')
    # A skipped child blocks its parent as well; never leave an enabled or otherwise preserved orphan.
    out.append(f'DELETE p FROM {temp("menu")} p WHERE EXISTS(SELECT 1 FROM ui_action u LEFT JOIN {temp("ui_action")} c ON c.id=u.id WHERE u.parent_menu_id=p.id AND c.id IS NULL) OR EXISTS(SELECT 1 FROM menu m WHERE m.parent_id=p.id);')
    for t in NAMES:
        req=t+'_permission_requirement'
        out.append(f"INSERT INTO {TABLE}(carrier_namespace,carrier_id,tenant_id,resource_level,original_document,proof_document,reason,created_at) SELECT '{t}',o.id,o.tenant_id,o.resource_level,JSON_OBJECT('definition',"+obj(t,'o')+",'requirements',COALESCE((SELECT JSON_ARRAYAGG("+obj(req,'q')+f") FROM {req} q WHERE q.{t}_id=o.id),JSON_ARRAY()),'apiDependencies',JSON_ARRAY()),c.proof,'{REASON}',NOW(6) FROM {t} o JOIN {temp(t)} c ON c.id=o.id;")
    for t in ('ui_action','menu','api_endpoint'):
        req=t+'_permission_requirement'
        out.extend([f'DELETE q FROM {req} q JOIN {temp(t)} c ON c.id=q.{t}_id;',f'DELETE o FROM {t} o JOIN {temp(t)} c ON c.id=o.id;'])
    # Signal only affected navigation scopes. No permission or account version is changed.
    scopes=f"SELECT o.tenant_id,o.resource_level FROM {TABLE} o WHERE (o.carrier_namespace='menu' AND o.carrier_id IN(SELECT id FROM {temp('menu')})) OR (o.carrier_namespace='ui_action' AND o.carrier_id IN(SELECT id FROM {temp('ui_action')}))"
    out.append("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) SELECT 'MENU_CONFIG',tenant_id,resource_level,tenant_id,UUID(),1,'"+REASON+"',NOW(),NOW() FROM ("+scopes+") s GROUP BY tenant_id,resource_level ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason='"+REASON+"',updated_at=NOW();")
    for t in NAMES:out.append('DROP TEMPORARY TABLE '+temp(t)+';')
    return '\n'.join(out)+'\n'

def rollback():
    out=[]
    for t in ('menu','api_endpoint','ui_action'):
        columns=SCHEMA[t]
        typed=','.join('`'+k+'` '+('INT' if typ.startswith('bit') else typ)+" PATH '$."+k+"' NULL ON EMPTY ERROR ON ERROR" for k,typ in columns.items())
        names=','.join('`'+k+'`' for k in columns)
        out.append(f"INSERT INTO {t}({names}) SELECT "+','.join('j.`'+k+'`' for k in columns)+f" FROM {TABLE} a JOIN JSON_TABLE(a.original_document,'$.definition' COLUMNS({typed})) j WHERE a.carrier_namespace='{t}' AND a.reason='{REASON}' AND NOT EXISTS(SELECT 1 FROM {t} o WHERE o.id=j.id OR (o.tenant_id <=> j.tenant_id AND "+eq('o.resource_level','j.resource_level')+' AND '+eq('o.name','j.name')+'));')
        req=t+'_permission_requirement';columns=SCHEMA[req]
        typed=','.join('`'+k+'` '+typ+" PATH '$."+k+"' NULL ON EMPTY ERROR ON ERROR" for k,typ in columns.items())
        out.append(f"INSERT INTO {req}("+','.join('`'+k+'`' for k in columns)+") SELECT "+','.join('j.`'+k+'`' for k in columns)+f" FROM {TABLE} a JOIN {t} o ON o.id=a.carrier_id JOIN JSON_TABLE(a.original_document,'$.requirements[*]' COLUMNS({typed})) j WHERE a.carrier_namespace='{t}' AND a.reason='{REASON}' AND "+obj(t,'o')+"=JSON_EXTRACT(a.original_document,'$.definition') AND NOT EXISTS(SELECT 1 FROM "+req+f' q WHERE q.{t}_id=o.id);')
    out.append(f"UPDATE runtime_version_signal v JOIN (SELECT DISTINCT tenant_id,resource_level FROM {TABLE} WHERE carrier_namespace IN('menu','ui_action') AND reason='{REASON}') a ON v.tenant_id <=> a.tenant_id AND "+eq('v.scope_type','a.resource_level')+f" SET v.version_seq=v.version_seq+1,v.version_value=UUID(),v.reason='rollback-{REASON}',v.updated_at=NOW() WHERE v.version_domain='MENU_CONFIG';")
    return '\n'.join(out)+'\n'

def migration(plan):
    return {'databaseChangeLog':[{'changeSet':{'id':REASON+'-archive','author':'tiny-platform','changes':[{'sql':{'dbms':'mysql','splitStatements':False,'sql':s}} for s in structure()],'rollback':[{'sql':{'sql':'SELECT 1; -- Immutable archive deliberately survives maintenance rollback.'}}]}},{'changeSet':{'id':REASON,'author':'tiny-platform','runInTransaction':True,'preConditions':[{'onFail':'HALT'},{'onError':'HALT'},{'dbms':{'type':'mysql'}}],'changes':[{'sql':{'splitStatements':True,'sql':sql(plan)}}],'rollback':[{'sql':{'splitStatements':True,'sql':rollback()}}]}}]}

if __name__=='__main__':
    plan=json.loads(Path(__file__).with_name('resource-retired-carriers-reviewed.json').read_text())
    (ROOT/'tiny-platform-boot/src/main/resources/db/changelog/474-reviewed-retired-carriers.json').write_text(json.dumps(migration(plan),ensure_ascii=False,indent=2)+'\n')
