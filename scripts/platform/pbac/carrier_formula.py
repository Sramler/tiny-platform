"""Exact OR-of-AND permission formula projection, with bounded De Morgan expansion.

Retired capabilities mean FALSE, never an empty/public carrier. Callers must
explicitly disable FALSE carriers and retain receipts; this module performs no SQL.
"""
from itertools import product


def project(groups, replacements, max_groups=16, max_bindings=64):
    if not isinstance(groups, list) or not groups:
        raise ValueError('Explicit original grouped formula required')
    output=[]
    for group in groups:
        if not isinstance(group,list) or not group:
            raise ValueError('Empty original group is not a permission formula')
        alternatives=[[]]
        for term in group:
            if set(term)!={'permissionId','negated'} or type(term['permissionId']) is not int or term['permissionId']<=0 or type(term['negated']) is not bool:
                raise ValueError('Strict original permission clause required')
            pid=term['permissionId']
            if pid not in replacements:raise ValueError('Unreviewed capability blocks carrier conversion')
            actions=replacements[pid]
            if not isinstance(actions,list) or len(actions)!=len(set(actions)) or any(not isinstance(a,str) or not a.strip() or a!=a.strip() for a in actions):
                raise ValueError('Explicit finite canonical target actions required')
            # A positive composite is AND(targets). Its negation is OR(NOT target).
            # Explicit retirement is FALSE: positive kills this group, negative is TRUE.
            choices=([[{'action':a,'negated':True}] for a in actions] if term['negated'] else [[{'action':a,'negated':False} for a in actions]])
            if not actions:choices=[[]] if term['negated'] else []
            if len(alternatives)*len(choices)>max_groups:raise ValueError('Formula expansion exceeds group budget')
            alternatives=[left+right for left,right in product(alternatives,choices)]
        output.extend(alternatives)
        if len(output)>max_groups:raise ValueError('Formula expansion exceeds group budget')
    canonical=[]
    for group in output:
        terms=sorted({(t['action'],t['negated']) for t in group})
        if any((a,not n) in terms for a,n in terms):continue
        if not terms:return {'disposition':'TRUE_REQUIRES_EXPLICIT_REVIEW','groups':[]}
        if terms not in canonical:canonical.append(terms)
    canonical.sort()
    if sum(map(len,canonical))>max_bindings:raise ValueError('Formula exceeds binding budget')
    return {'disposition':'CONDITIONAL' if canonical else 'FALSE_DISABLE_REQUIRED',
            'groups':[[{'action':a,'negated':n} for a,n in group] for group in canonical]}


def carrier_scope(carrier):
    """Owner key NULL also represents a TENANT template, never infer PLATFORM."""
    level=carrier.get('resource_level')
    if level not in ('TENANT','PLATFORM'):raise ValueError('Explicit carrier resource_level required')
    if level=='PLATFORM' and carrier['tenant_id'] is not None:raise ValueError('Platform carrier cannot own a tenant')
    return level


def compile_carriers(relations, scoped_targets, catalog_actions, reviewed_carrier_targets=None, structural_directory_ids=None, authentication_protocol_ids=None):
    """Compile complete captured enabled carriers, keeping namespaces separate.

    scoped_targets is explicitly reviewed permission-id -> finite action list.
    Missing review blocks; no action-name heuristic or wildcard expansion exists.
    """
    reviewed_carrier_targets=reviewed_carrier_targets or {}
    structural_directory_ids=set(structural_directory_ids or [])
    authentication_protocol_ids=set(authentication_protocol_ids or [])
    eligible_protocols={c['id'] for c in relations['api_endpoint'] if c['enabled'] and c.get('method')=='POST' and c.get('uri')=='/sys/users/current/active-scope' and c.get('resource_level')=='TENANT'}
    if not authentication_protocol_ids.issubset(eligible_protocols):raise ValueError('Protocol marker only accepts exact reviewed active-scope carriers')
    directories={c['id'] for c in relations['menu'] if c['enabled'] and c.get('type')==0}
    if not structural_directory_ids.issubset(directories):raise ValueError('Structural marker requires exact enabled directory IDs')
    permissions={p['id']:p for p in relations['permission']}
    if len(permissions)!=len(relations['permission']):raise ValueError('Duplicate permission IDs')
    result=[]
    for table,reqtable,fk in [('menu','menu_permission_requirement','menu_id'),('ui_action','ui_action_permission_requirement','ui_action_id'),('api_endpoint','api_endpoint_permission_requirement','api_endpoint_id')]:
        carriers={c['id']:c for c in relations[table]}
        if len(carriers)!=len(relations[table]):raise ValueError('Duplicate carrier IDs')
        bycarrier={}
        for req in relations[reqtable]:
            c=carriers.get(req[fk]);p=permissions.get(req['permission_id'])
            if c is None or p is None:raise ValueError('Orphan carrier requirement')
            if req['tenant_id']!=c['tenant_id'] or p['tenant_id']!=c['tenant_id']:raise ValueError('Cross-scope carrier requirement')
            bycarrier.setdefault(c['id'],{}).setdefault(req['requirement_group'],[]).append(req)
        for cid,c in carriers.items():
            if not c['enabled']:continue
            scope=carrier_scope(c)
            grouped=bycarrier.get(cid,{})
            primary_only=not grouped and c['required_permission_id'] is not None
            if primary_only:
                primary=permissions.get(c['required_permission_id'])
                if primary is None or not primary['enabled'] or primary['tenant_id']!=c['tenant_id']:raise ValueError('Primary capability missing or cross-scope')
                # One-time offline normalization, never a runtime legacy fallback.
                grouped={0:[dict(id=0,permission_id=primary['id'],negated=False,sort_order=0)]}
            if not grouped:
                result.append({'namespace':table,'carrierId':cid,'tenantId':c['tenant_id'],'disposition':'UNCHANGED_ORIGINAL_PUBLIC','groups':[]});continue
            if table=='api_endpoint' and cid in authentication_protocol_ids:
                if any((table,cid,r['permission_id']) not in reviewed_carrier_targets or reviewed_carrier_targets[(table,cid,r['permission_id'])]!=[] for rows in grouped.values() for r in rows):raise ValueError('Protocol requires complete original formula review without business targets')
                original=[[{'permissionId':r['permission_id'],'negated':bool(r['negated'])} for r in sorted(grouped[g],key=lambda r:(r['sort_order'],r['id']))] for g in sorted(grouped)]
                result.append({'namespace':table,'carrierId':cid,'tenantId':c['tenant_id'],'originalRequirementIds':sorted(r['id'] for rows in grouped.values() for r in rows if r['id']!=0),'originalGroups':original,'disposition':'AUTHENTICATION_PROTOCOL','groups':[]})
                continue
            if table=='menu' and cid in structural_directory_ids:
                if any((table,cid,r['permission_id']) not in reviewed_carrier_targets or reviewed_carrier_targets[(table,cid,r['permission_id'])]!=[] for rows in grouped.values() for r in rows):raise ValueError('Structural directory requires complete exact original capability review')
                original=[[{'permissionId':r['permission_id'],'negated':bool(r['negated'])} for r in sorted(grouped[g],key=lambda r:(r['sort_order'],r['id']))] for g in sorted(grouped)]
                result.append({'namespace':table,'carrierId':cid,'tenantId':c['tenant_id'],'originalRequirementIds':sorted(r['id'] for rows in grouped.values() for r in rows if r['id']!=0),'originalGroups':original,'disposition':'STRUCTURAL_DIRECTORY','groups':original})
                continue
            source_ids={r['permission_id'] for rows in grouped.values() for r in rows}
            mapping={}
            for pid in source_ids:
                key=(table,cid,pid)
                if key not in reviewed_carrier_targets and pid not in scoped_targets:raise ValueError('Enabled carrier has unreviewed original capability')
                actions=reviewed_carrier_targets[key] if key in reviewed_carrier_targets else scoped_targets[pid]
                if any(a not in catalog_actions for a in actions):raise ValueError('Carrier target absent from actual catalog')
                if scope=='TENANT' and any(a.startswith('platform:') for a in actions):raise ValueError('Tenant carrier cannot project platform action')
                mapping[pid]=actions
            original=[[{'permissionId':r['permission_id'],'negated':bool(r['negated'])} for r in sorted(grouped[g],key=lambda r:(r['sort_order'],r['id']))] for g in sorted(grouped)]
            compiled=project(original,mapping)
            definitions={p['id']:p['permission_code'] for p in relations.get('permission',[]) if 'permission_code' in p}
            if all(pid in definitions and mapping[pid]==[definitions[pid]] for pid in source_ids) and any(r['id']!=0 for rows in grouped.values() for r in rows):compiled['preserveOriginalGroupedFormula']=True
            result.append({'namespace':table,'carrierId':cid,'tenantId':c['tenant_id'],'originalRequirementIds':sorted(r['id'] for rows in grouped.values() for r in rows if r['id']!=0),'originalGroups':original,**compiled})
    return result


def write_locked_projection(tx, relations, projection):
    """Apply a compiled, already locked projection in the caller's transaction.

    Returns complete before/after receipt material. The caller MUST persist it
    atomically; this helper never opens a connection, commits, or skips errors.
    """
    from mysql_transaction import literal
    tables={'menu':('menu_permission_requirement','menu_id'), 'ui_action':('ui_action_permission_requirement','ui_action_id'), 'api_endpoint':('api_endpoint_permission_requirement','api_endpoint_id')}
    receipts=[];owners=set()
    for item in projection:
        table=item['namespace']
        if table not in tables:raise ValueError('Unknown carrier namespace')
        reqtable,fk=tables[table]
        before=next((c for c in relations[table] if c['id']==item['carrierId']),None)
        if before is None or not before['enabled'] or before['tenant_id']!=item['tenantId']:raise ValueError('Locked carrier identity/scope drift')
        original=[r for r in relations[reqtable] if r[fk]==before['id']]
        if item['disposition']=='UNCHANGED_ORIGINAL_PUBLIC':
            if original or before['required_permission_id'] is not None:raise ValueError('Unproven public carrier')
            continue
        if sorted(r['id'] for r in original)!=item['originalRequirementIds']:raise ValueError('Locked grouped formula drift')
        if item['disposition']=='AUTHENTICATION_PROTOCOL':
            if table!='api_endpoint' or carrier_scope(before)!='TENANT' or before.get('method')!='POST' or before.get('uri')!='/sys/users/current/active-scope':raise ValueError('Protocol receipt identity drift')
            tx.query('DELETE FROM `'+reqtable+'` WHERE `'+fk+'`='+str(before['id']))
            tx.query('UPDATE api_endpoint SET required_permission_id=NULL WHERE id='+str(before['id'])+' AND enabled=1')
            receipts.append({'namespace':table,'before':before,'originalRequirements':original,'afterEnabled':True,'afterGroups':[],'disposition':'AUTHENTICATION_PROTOCOL'});owners.add(before['tenant_id']);continue
        if item['disposition']=='STRUCTURAL_DIRECTORY':
            if table!='menu' or before.get('type')!=0:raise ValueError('Structural receipt requires directory')
            grouped={}
            for row in original:grouped.setdefault(row['requirement_group'],[]).append(row)
            formula=[[{'permissionId':r['permission_id'],'negated':bool(r['negated'])} for r in sorted(grouped[g],key=lambda r:(r['sort_order'],r['id']))] for g in sorted(grouped)]
            if not formula and before['required_permission_id'] is not None:formula=[[dict(permissionId=before['required_permission_id'],negated=False)]]
            if formula!=item['originalGroups'] or formula!=item['groups']:raise ValueError('Structural original formula drift')
            if not original and before['required_permission_id'] is not None:
                tx.query('INSERT INTO `'+reqtable+'` (`'+fk+'`,permission_id,requirement_group,negated,sort_order,tenant_id) VALUES ('+','.join(literal(v) for v in (before['id'],before['required_permission_id'],0,False,0,before['tenant_id']))+')')
            tx.query('UPDATE `'+table+'` SET required_permission_id=NULL WHERE id='+str(before['id']))
            receipts.append({'namespace':table,'before':before,'originalRequirements':original,'afterEnabled':True,'afterGroups':formula,'disposition':'STRUCTURAL_DIRECTORY'});owners.add(before['tenant_id']);continue
        if item['disposition']=='TRUE_REQUIRES_EXPLICIT_REVIEW':raise ValueError('Public formula requires separate explicit disposition')
        if item['disposition']=='FALSE_DISABLE_REQUIRED':
            changed=tx.query('UPDATE `'+table+'` SET enabled=0 WHERE id='+str(before['id'])+' AND enabled=1; SELECT ROW_COUNT()')
            if changed!=['1']:raise ValueError('Carrier disable CAS failed')
            receipts.append({'namespace':table,'before':before,'originalRequirements':original,'afterEnabled':False,'afterGroups':[]});owners.add(before['tenant_id']);continue
        if item['disposition']!='CONDITIONAL' or not item['groups']:raise ValueError('Explicit conditional formula required')
        if item.get('preserveOriginalGroupedFormula'):
            definitions={p['id']:p for p in relations['permission']}
            grouped={}
            for row in original:grouped.setdefault(row['requirement_group'],[]).append(row)
            actual_original=[[dict(permissionId=r['permission_id'],negated=bool(r['negated'])) for r in sorted(grouped[g],key=lambda r:(r['sort_order'],r['id']))] for g in sorted(grouped)]
            if actual_original!=item['originalGroups'] or any(r['permission_id'] not in definitions or not definitions[r['permission_id']]['enabled'] for r in original):raise ValueError('Native grouped declaration drifted')
            expected=project(actual_original,{pid:[definitions[pid]['permission_code']] for pid in {r['permission_id'] for r in original}})
            if expected['disposition']!=item['disposition'] or expected['groups']!=item['groups']:raise ValueError('Native preservation cannot rewrite capabilities')
            tx.query('UPDATE `'+table+'` SET required_permission_id=NULL WHERE id='+str(before['id']))
            receipts.append({'namespace':table,'before':before,'originalRequirements':original,'afterEnabled':True,'afterGroups':item['groups'],'nativeGroupedDeclarationPreserved':True});owners.add(before['tenant_id']);continue
        target_rows=[]
        for group_id,group in enumerate(item['groups'],1):
            for order,term in enumerate(group):
                definitions=[p for p in relations['permission'] if p['tenant_id']==before['tenant_id'] and p['permission_code']==term['action'] and p['enabled']]
                if len(definitions)!=1:raise ValueError('Exact scoped enabled target definition absent')
                target_rows.append((before['id'],definitions[0]['id'],group_id,term['negated'],order,before['tenant_id']))
        tx.query('DELETE FROM `'+reqtable+'` WHERE `'+fk+'`='+str(before['id']))
        for row in target_rows:
            tx.query('INSERT INTO `'+reqtable+'` (`'+fk+'`,permission_id,requirement_group,negated,sort_order,tenant_id) VALUES ('+','.join(literal(v) for v in row)+')')
        tx.query('UPDATE `'+table+'` SET required_permission_id=NULL WHERE id='+str(before['id']))
        receipts.append({'namespace':table,'before':before,'originalRequirements':original,'afterEnabled':True,'afterGroups':item['groups']});owners.add(before['tenant_id'])
    for owner in owners:
        scope='PLATFORM' if owner is None else 'TENANT'
        tx.query("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',"+literal(owner)+','+literal(scope)+','+literal(owner)+",UUID(),1,'pbac-carrier-conversion',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason='pbac-carrier-conversion',updated_at=UTC_TIMESTAMP(6)")
    return receipts


def validate_menu_ancestors(relations, projection):
    """Reject pruning a retained leaf through a retired ancestor; no public fixup."""
    menus={m['id']:m for m in relations['menu']}
    state={p['carrierId']:p['disposition'] for p in projection if p['namespace']=='menu'}
    if any(mid not in menus or not menus[mid]['enabled'] or menus[mid].get('type')!=0 for mid,disposition in state.items() if disposition=='STRUCTURAL_DIRECTORY'):raise ValueError('Invalid structural directory ancestor marker')
    for mid,menu in menus.items():
        if not menu['enabled'] or state.get(mid)=='FALSE_DISABLE_REQUIRED':continue
        seen={mid};parent=menu['parent_id']
        while parent is not None and parent!=0:
            ancestor=menus.get(parent)
            if ancestor is None or ancestor['tenant_id']!=menu['tenant_id']:raise ValueError('Menu parent missing or cross-scope')
            if parent in seen:raise ValueError('Menu parent cycle')
            seen.add(parent)
            if not ancestor['enabled'] or state.get(parent)=='FALSE_DISABLE_REQUIRED':
                raise ValueError('Retired menu ancestor would hide retained descendant; explicit bounded structural disposition required')
            parent=ancestor['parent_id']
