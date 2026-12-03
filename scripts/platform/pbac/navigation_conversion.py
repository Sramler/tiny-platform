"""Finite captured entry subtree projection; groups and negations remain carrier data.

Only positive roots associated with the original scoped entry are projected. No
future children, platform tree, dependency capability or business write is inferred.
"""
import json
from authority_snapshot import digest

VISIBILITY_SOURCE_CODES=frozenset(('system:entry:view','scheduling:entry:view','dashboard:entry:view','exception:entry:view','exception:page-403:view','exception:page-404:view','exception:page-500:view','profile:entry:view','profile:center:view','profile:setting:view','user:entry:view','resource:view','role:view','menu:view','dict:view','monitor:view','exportTask:view','exportTestData:view','OIDCDebug:view','idempotent:ops:view'))

NAV_COLUMNS={
 'menu':('id','path','type','enabled','parent_id','tenant_id','resource_level','required_permission_id'),
 'menu_permission_requirement':('id','menu_id','negated','tenant_id','sort_order','permission_id','requirement_group'),
 'ui_action':('id','enabled','page_path','tenant_id','action_key','parent_menu_id','resource_level','required_permission_id'),
 'ui_action_permission_requirement':('id','negated','tenant_id','sort_order','ui_action_id','permission_id','requirement_group'),
 'api_endpoint':('id','uri','method','enabled','tenant_id','resource_level','required_permission_id'),
 'api_endpoint_permission_requirement':('id','negated','tenant_id','sort_order','permission_id','api_endpoint_id','requirement_group')}


def capture_navigation(tx):
    result={}
    for table,columns in NAV_COLUMNS.items():
        fields=','.join("'%s',`%s`"%(c,c) for c in columns)
        result[table]=[json.loads(bytes.fromhex(row)) for row in tx.query('SELECT HEX(JSON_OBJECT('+fields+')) FROM `'+table+'` ORDER BY id FOR UPDATE')]
    return result


def finite_ids(navigation,permission_id,tenant_id):
    menus={m['id']:m for m in navigation['menu'] if m['tenant_id']==tenant_id}
    roots={m['id'] for m in menus.values() if m['required_permission_id']==permission_id}
    roots.update(q['menu_id'] for q in navigation['menu_permission_requirement']
                 if q['tenant_id']==tenant_id and q['menu_id'] in menus and q['permission_id']==permission_id and not q['negated'])
    children={}
    for menu in menus.values():children.setdefault(menu['parent_id'],[]).append(menu['id'])
    reached=set()
    def visit(mid,path):
        if mid in path:raise ValueError('Captured menu tree contains cycle')
        reached.add(mid)
        for child in children.get(mid,[]):visit(child,path|{mid})
    for root in sorted(roots):visit(root,set())
    return sorted(reached)


def id_condition(ids):
    if not ids:raise ValueError('No captured entry subtree; no ALLOW projection')
    if len(ids)>480:raise ValueError('Finite entry subtree exceeds reviewed projection budget')
    clauses=[{'kind':'equal','attribute':{'namespace':'RESOURCE','name':'id'},'expected':{'kind':'text','value':str(mid)}} for mid in ids]
    predicate=clauses[0] if len(clauses)==1 else {'kind':'any','conditions':clauses}
    if len(json.dumps(predicate,separators=(',',':')).encode('utf-8'))>60*1024:raise ValueError('Finite entry subtree exceeds native condition byte budget')
    return predicate


def grant_for_source(relations,fences,navigation,source_id,consumer_evidence,semantic_evidence_sha):
    edge=next(e for e in relations['role_permission'] if e['id']==source_id)
    permission=next(p for p in relations['permission'] if p['id']==edge['permission_id'])
    if permission['permission_code'] not in VISIBILITY_SOURCE_CODES|{'system:menu:list'}:
        raise ValueError('Only captured entry sources supported')
    ids = sorted(m['id'] for m in navigation['menu'] if m['tenant_id']==edge['tenant_id']) if permission['permission_code']=='system:menu:list' else finite_ids(navigation,permission['id'],edge['tenant_id'])
    predicate=id_condition(ids)
    # HEAD MenuServiceImpl.menuTree/menuTreeAll do not consume @DataScope.
    # menus() does, but it is a separate native management-list contribution.
    # Applying its missing-tuple SELF to visibility would invent an owner gate.
    binding=dict(module='menu',accessType='NO_DATA_SCOPE_CONSUMER',conditionId=None,consumerEvidence=consumer_evidence)
    current=next((c for c in fences['conditions'] if c['role_permission_id']==source_id),None)
    if current is not None:predicate={'kind':'all','conditions':[json.loads(current['condition_document']),predicate]}
    return dict(sourceRelationId=source_id,targetAction='navigation:menu:read',conditionDocument=json.dumps(predicate,sort_keys=True,separators=(',',':')),
                semanticEvidenceSha256=semantic_evidence_sha,legacyExecutionBinding=binding)


def rewrite_requirements(tx, relations, navigation, rewrites, selected, groups):
    from mysql_transaction import literal
    if not isinstance(rewrites,list):raise ValueError('Explicit navigation rewrites required')
    source_permissions={p['id']:p for p in relations['permission']}
    entry_permissions={pid for pid in selected if source_permissions[pid]['permission_code'] in ('system:entry:view','scheduling:entry:view')}
    expected={r['id']:r for r in navigation['menu_permission_requirement'] if r['permission_id'] in entry_permissions}
    if {r.get('requirementId') for r in rewrites}!=set(expected) or len(rewrites)!=len(expected):
        raise ValueError('Every selected entry requirement must be explicitly rebound; no partial carrier conversion')
    mutations=[];owners=set()
    for rewrite in rewrites:
        if set(rewrite)!={'requirementId','sourcePermissionId','targetAction'} or rewrite['targetAction']!='navigation:menu:read':
            raise ValueError('Only exact reviewed entry requirement rewrite supported')
        row=expected[rewrite['requirementId']]
        if row['permission_id']!=rewrite['sourcePermissionId']:raise ValueError('Original navigation permission drift')
        targets=[p for p in source_permissions.values() if p['tenant_id']==row['tenant_id'] and p['permission_code']==rewrite['targetAction'] and p['enabled']]
        if len(targets)!=1:raise ValueError('Exact scoped registered navigation definition absent')
        target=targets[0]['id']
        if not any(g['target']['id']==target and row['permission_id'] in {relations_edge['permission_id'] for relations_edge in relations['role_permission'] if relations_edge['id'] in g['sources']} for g in groups.values()):
            raise ValueError('Carrier rewrite lacks matching finite original source contribution')
        changed = tx.query('UPDATE menu_permission_requirement SET permission_id='+str(target)+' WHERE id='+str(row['id'])+' AND permission_id='+str(row['permission_id'])+'; SELECT ROW_COUNT()')
        if changed!=['1']:raise ValueError('Concurrent navigation requirement drift')
        mutations.append({**row,'target_permission_id':target});owners.add(row['tenant_id'])
    # Denormalized primary fields are not a fallback. Existing entry primary IDs
    # must be explicitly eliminated once the grouped rows are correctly rebound.
    for menu in navigation['menu']:
        if menu['required_permission_id'] in entry_permissions:
            if not any(row['menu_id']==menu['id'] for row in mutations):raise ValueError('Entry primary lacks explicit grouped requirement')
            tx.query('UPDATE menu SET required_permission_id=NULL WHERE id='+str(menu['id'])+' AND required_permission_id='+str(menu['required_permission_id']))
    for owner in owners:
        scope='PLATFORM' if owner is None else 'TENANT'
        tx.query("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',"+literal(owner)+','+literal(scope)+','+literal(owner)+",UUID(),1,'pbac-forward-conversion',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason='pbac-forward-conversion',updated_at=UTC_TIMESTAMP(6)")
    return mutations


def grant_for_read_dependency_source(relations,fences,navigation,source_id,consumer_evidence,semantic_evidence_sha):
    """Finite menu-label projection of an existing effective READ capability.

    No business data tuple becomes a menu-owner predicate. Full original native
    subject/environment conditions remain conjunctive; final schema validation
    rejects conditions which cannot be expressed against menu metadata.
    """
    edge=next(e for e in relations['role_permission'] if e['id']==source_id)
    permission=next(p for p in relations['permission'] if p['id']==edge['permission_id'])
    code=permission['permission_code']
    if not (code.endswith((':list',':view',':read')) or code in ('scheduling:*','dict:platform:manage')):
        raise ValueError('WRITE source cannot derive navigation labels')
    ids=finite_ids(navigation,permission['id'],edge['tenant_id'])
    predicate=id_condition(ids)
    current=next((c for c in fences['conditions'] if c['role_permission_id']==source_id),None)
    if current is not None:predicate={'kind':'all','conditions':[json.loads(current['condition_document']),predicate]}
    return dict(sourceRelationId=source_id,targetAction='navigation:menu:read',conditionDocument=json.dumps(predicate,sort_keys=True,separators=(',',':')),
        semanticEvidenceSha256=semantic_evidence_sha,legacyExecutionBinding=dict(module='menu',accessType='NO_DATA_SCOPE_CONSUMER',conditionId=None,
        consumerEvidence=consumer_evidence))
