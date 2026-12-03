"""Locked, fail-closed forward grant conversion. Cluster execution belongs to cutover owner.

Inputs are reviewed finite per-edge native predicates, never wildcards. This writer
creates no permission definitions, identities, credentials, memberships or roles.
"""
import json
import re
import uuid
from authority_snapshot import COLUMNS, digest, validate_relations
from condition_projection import validate_native, read_action
from mysql_transaction import MysqlTransaction, literal


def strict_json(value):
    def unique(pairs):
        result = {}
        for key, item in pairs:
            if key in result:
                raise ValueError('Duplicate native JSON field')
            result[key] = item
        return result
    return json.loads(value, object_pairs_hook=unique)


def document(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'))


def capture(tx):
    relations = {}
    for table, columns in COLUMNS.items():
        engine = tx.query("SELECT ENGINE FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=" + literal(table))
        if engine != ['InnoDB']:
            raise ValueError('Missing transactional authority source')
        fields = ','.join("'%s',`%s`" % (c, c) for c in columns)
        relations[table] = [json.loads(bytes.fromhex(row)) for row in tx.query(
            'SELECT HEX(JSON_OBJECT(' + fields + ')) FROM `' + table + '` ORDER BY id FOR UPDATE')]
    validate_relations(relations)
    conditions = [json.loads(bytes.fromhex(row)) for row in tx.query(
        "SELECT HEX(JSON_OBJECT('role_permission_id',role_permission_id,'condition_document',condition_document,'revision',revision)) FROM pbac_grant_condition ORDER BY role_permission_id FOR UPDATE")]
    generations = [json.loads(bytes.fromhex(row)) for row in tx.query(
        "SELECT HEX(JSON_OBJECT('source_kind',source_kind,'source_id',source_id,'generation',generation)) FROM pbac_authorization_source_revision ORDER BY source_kind,source_id FOR UPDATE")]
    return relations, {'conditions': conditions, 'generations': generations}


def compile_changes(relations, fences, catalog, schemas, grants, retirements, navigation=None, ownership=None, reviewed_source_unions=None, legacy_navigation=None):
    operations = {o['action']: o['resource'] for o in catalog['operations']}
    actual = {o['action']: o for o in schemas['operations']}
    if schemas.get('evidenceLevel') != 'ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS' or set(actual) != set(operations):
        raise ValueError('Actual registered schema required')
    edges = {e['id']: e for e in relations['role_permission']}
    permissions = {p['id']: p for p in relations['permission']}
    roles = {r['id']: r for r in relations['role']}
    original_conditions = {c['role_permission_id']: strict_json(c['condition_document']) for c in fences['conditions']}
    generations = {(g['source_kind'], g['source_id']): g['generation'] for g in fences['generations']}
    if any(('ROLE_PERMISSION', edge['id']) not in generations for edge in edges.values()):
        raise ValueError('Missing original source generation')
    union_reviews={}
    for review in reviewed_source_unions or []:
        if set(review)!={'roleId','tenantId','targetAction','contributions','semanticEvidenceSha256'} or not re.fullmatch('[a-f0-9]{64}',review['semanticEvidenceSha256']):raise ValueError('Explicit finite source union review required')
        key=(review['roleId'],review['tenantId'],review['targetAction'])
        if key in union_reviews:raise ValueError('Duplicate source union review')
        relevant=[g for g in grants if g['targetAction']==key[2] and g['sourceRelationId'] in edges and (edges[g['sourceRelationId']]['role_id'],edges[g['sourceRelationId']]['tenant_id'])==key[:2]]
        expected=sorted([{'sourceRelationId':g['sourceRelationId'],'conditionSha256':digest(strict_json(g['conditionDocument']))} for g in relevant],key=lambda c:c['sourceRelationId'])
        if len(expected)<2 or review['contributions']!=expected or len({c['conditionSha256'] for c in expected})<2:raise ValueError('Complete differing original contribution union must be pinned')
        union_reviews[key]=review
    selected, grouped, retired = {}, {}, {}
    for grant in grants:
        required = {'sourceRelationId', 'targetAction', 'conditionDocument', 'semanticEvidenceSha256', 'legacyExecutionBinding'}
        if set(grant) != required:
            raise ValueError('Explicit reviewed source grant required')
        edge = edges.get(grant['sourceRelationId'])
        if edge is None or not re.fullmatch('[a-f0-9]{64}', grant['semanticEvidenceSha256']):
            raise ValueError('Unknown source or semantic evidence')
        role, source = roles[edge['role_id']], permissions[edge['permission_id']]
        if role['tenant_id'] != edge['tenant_id'] or source['tenant_id'] != edge['tenant_id']:
            raise ValueError('Source scope mismatch')
        if not source['enabled']:
            raise ValueError('Disabled original permission cannot produce a native ALLOW')
        action = grant['targetAction']
        if action not in operations or actual[action]['resource'] != operations[action]:
            raise ValueError('Unregistered target action')
        if edge['tenant_id'] is not None and action.startswith('platform:'):
            raise ValueError('Cross-scope action conversion forbidden')
        matches = [p for p in permissions.values() if p['tenant_id'] == edge['tenant_id'] and p['permission_code'] == action]
        if len(matches) != 1 or not matches[0]['enabled']:
            raise ValueError('Target definition absent, ambiguous or disabled')
        target = matches[0]
        predicate = strict_json(grant['conditionDocument'])
        binding = grant['legacyExecutionBinding']
        if not isinstance(binding, dict) or set(binding) != {'module','accessType','conditionId','consumerEvidence'}:
            raise ValueError('Original execution/range binding required')
        if not isinstance(binding['consumerEvidence'], str) or not binding['consumerEvidence'].strip():
            raise ValueError('Original consumer evidence required')
        if binding['accessType'] not in ('READ','WRITE','NO_DATA_SCOPE_CONSUMER'):
            raise ValueError('Unknown original access tuple')
        if binding['accessType']=='READ' and not read_action(action):
            raise ValueError('Original READ range cannot authorize target WRITE')
        if binding['conditionId'] is not None:
            original_range = next((r for r in relations['role_data_scope'] if r['id']==binding['conditionId']),None)
            if (original_range is None or original_range['role_id']!=edge['role_id'] or original_range['tenant_id']!=edge['tenant_id']
                    or original_range['module']!=binding['module'] or original_range['access_type']!=binding['accessType']):
                raise ValueError('Original range belongs to another source/module/access')
            range_type=original_range['scope_type']
        else:
            range_type='NONE' if binding['accessType']=='NO_DATA_SCOPE_CONSUMER' else 'SELF'
        if range_type not in ('ALL','TENANT','NONE','SELF'):
            raise ValueError('Legacy organization/CUSTOM projection not proven by this writer')
        if range_type=='SELF':
            def has_self(condition):
                if condition.get('kind')=='constant' and condition.get('value') is False:return True
                if condition.get('kind')=='same':
                    left,right=condition.get('left'),condition.get('right')
                    subject={'namespace':'SUBJECT','name':'id'}
                    return (left==subject and isinstance(right,dict) and right.get('namespace')=='RESOURCE') or (right==subject and isinstance(left,dict) and left.get('namespace')=='RESOURCE')
                return condition.get('kind')=='all' and any(has_self(c) for c in condition.get('conditions',[]))
            if not has_self(predicate):
                proven=False
                if binding['module']=='scheduling' and binding['accessType']=='READ' and ownership is not None:
                    from scheduling_self_projection import self_condition
                    attributes={a['namespace']+'.'+a['name']:a['type'] for a in actual[action]['attributes']}
                    kind=actual[action]['resource'].removeprefix('scheduling-')
                    expected=self_condition(ownership,edge['tenant_id'],actual[action]['resource'],attributes,action,'tenant.scheduling.'+kind+'.list')
                    constrained=original_conditions.get(edge['id'])
                    if constrained is not None and constrained!={'kind':'constant','value':True}:expected={'kind':'all','conditions':[constrained,expected]}
                    proven=predicate==expected
                if not proven:raise ValueError('Missing legacy tuple requires explicit proven SELF condition')
        if len(document(predicate).encode()) > 65536:
            raise ValueError('Native predicate budget exceeded')
        validate_native(predicate, {a['namespace'] + '.' + a['name']: a['type'] for a in actual[action]['attributes']})
        original = original_conditions.get(edge['id'])
        if original is not None and original != {'kind': 'constant', 'value': True}:
            if predicate != original and not (predicate.get('kind') == 'all' and original in predicate.get('conditions', [])):
                raise ValueError('Original native constraint lost')
        if not source['enabled']:
            predicate = {'kind': 'constant', 'value': False}
        key = edge['role_id'], edge['tenant_id'], target['id']
        group = grouped.setdefault(key, {'target': target, 'condition': predicate, 'sources': [], 'originalPredicates': []})
        if group['condition'] != predicate:
            if (edge['role_id'],edge['tenant_id'],action) in union_reviews:
                group.setdefault('explicitUnionPredicates',[group['condition']])
                if predicate not in group['explicitUnionPredicates']:group['explicitUnionPredicates'].append(predicate)
                group['condition']={'kind':'any','conditions':group['explicitUnionPredicates']}
            elif action != 'navigation:menu:read' or navigation is None:
                raise ValueError('Differing source predicates require separately proven union; no automatic OR')
            else:
                from navigation_conversion import grant_for_source,grant_for_read_dependency_source,VISIBILITY_SOURCE_CODES
                for source_grant in [g for g in grants if g['sourceRelationId'] in group['sources'] and g['targetAction'] == action] + [grant]:
                    source_edge=edges[source_grant['sourceRelationId']]
                    source_code=permissions[source_edge['permission_id']]['permission_code']
                    factory=grant_for_source if source_code in VISIBILITY_SOURCE_CODES|{'system:menu:list'} else grant_for_read_dependency_source
                    expected = factory(relations, fences, legacy_navigation if legacy_navigation is not None else navigation, source_grant['sourceRelationId'], source_grant['legacyExecutionBinding']['consumerEvidence'], source_grant['semanticEvidenceSha256'])
                    if strict_json(expected['conditionDocument']) != strict_json(source_grant['conditionDocument']):
                        raise ValueError('Navigation union is not exact captured per-source subtree/condition')
                group.setdefault('reviewedContributions', [group['condition']]).append(predicate)
                group['condition'] = {'kind':'any','conditions':group['reviewedContributions']}
        if edge['id'] in group['sources']:
            raise ValueError('Duplicate source/target')
        group['sources'].append(edge['id'])
        group['originalPredicates'].append(predicate)
        selected.setdefault(edge['permission_id'], set()).add(edge['id'])
    for retirement in retirements:
        if set(retirement) != {'permissionId', 'sourceRelationIds', 'dispositionSha256'} or not re.fullmatch('[a-f0-9]{64}', retirement['dispositionSha256']):
            raise ValueError('Reviewed retirement receipt required')
        pid = retirement['permissionId']
        if pid in retired or pid not in permissions:
            raise ValueError('Conflicting retirement')
        expected = {e['id'] for e in edges.values() if e['permission_id'] == pid}
        retired_ids = set(retirement['sourceRelationIds'])
        if (not retired_ids or len(retired_ids) != len(retirement['sourceRelationIds'])
                or not retired_ids <= expected or retired_ids & selected.get(pid, set())):
            raise ValueError('Retirement must identify distinct original edges without ALLOW')
        retired[pid] = retirement
        selected.setdefault(pid, set()).update(retired_ids)
    for pid, ids in selected.items():
        if ids != {e['id'] for e in edges.values() if e['permission_id'] == pid}:
            raise ValueError('Partial permission conversion forbidden')
    selected_ids = set().union(*selected.values()) if selected else set()
    from condition_compaction import source_union,required_fact_union
    for key, group in grouped.items():
        group['condition']=(required_fact_union(group['originalPredicates'], {a['namespace']+'.'+a['name']:a['type'] for a in actual[group['target']['permission_code']]['attributes']}) if group['target']['permission_code']=='navigation:menu:read' else source_union(group['originalPredicates']))
        if len(document(group['condition']).encode())>65536:raise ValueError('Aggregated native condition exceeds original 64KiB budget')
        existing = [e for e in edges.values() if (e['role_id'], e['tenant_id'], e['permission_id']) == key]
        if len(existing) > 1 or any(e['id'] not in group['sources'] for e in existing):
            raise ValueError('Unknown existing native grant cannot be overwritten')
        group['existingId'] = existing[0]['id'] if existing else None
    if not selected:
        raise ValueError('Empty conversion forbidden')
    return selected, grouped, retired


def conversion_review_digest(plan):
    # Independent review pins the whole command while excluding the two hashes
    # of governance documents which themselves refer to this review.
    return digest({k:v for k,v in plan.items() if k not in ('changeTicketSha256','approvalReviewSha256')})


def validate_target_fence(database, plan, binding, authority_recheck):
    owned = plan.get('environment') == 'owned-mysql' and re.fullmatch('tp_pbac_[a-f0-9]{32}', database)
    if owned:
        if plan.get('schemaVersion') != 2:
            raise ValueError('Owned fixture schema must remain explicit')
        return False
    if plan.get('environment') != 'standard_cluster' or plan.get('schemaVersion') != 3:
        raise ValueError('Explicit live standard_cluster cutover plan required')
    target = plan.get('businessDeployment')
    fields = {'database', 'namespace', 'deploymentUid', 'sourceDigest', 'serverUuid'}
    if not isinstance(target, dict) or set(target) != fields or not isinstance(binding, dict):
        raise ValueError('Complete actual business deployment/database server binding required')
    if target['database'] != database or any(not target[k] or target[k] != binding.get(k) for k in fields):
        raise ValueError('Actual business target differs from approved cutover')
    fence = plan.get('policyFence')
    if not isinstance(fence, dict) or set(fence) != {'epoch', 'documentSha256'} or type(fence['epoch']) is not int or fence['epoch'] < 0:
        raise ValueError('Exact policy head fence required')
    if fence['epoch'] == 0:
        if fence['documentSha256'] is not None:
            raise ValueError('Head zero cannot have a policy document')
    elif not isinstance(fence['documentSha256'], str) or not re.fullmatch('[a-f0-9]{64}', fence['documentSha256']):
        raise ValueError('Active policy digest required')
    if not callable(authority_recheck):
        raise ValueError('Live cutover authority and writer drain fence required')
    authority_recheck()
    return True


def apply(database, plan, catalog, schemas, target_binding=None, authority_recheck=None):
    required = {'schemaVersion', 'commandId', 'operatorSubjectId', 'environment', 'database', 'sourceSha256',
                'preFenceSha256', 'catalogSha256', 'schemaSha256', 'runtimeValidationSha256', 'writeFreezeSha256', 'navigationSourceSha256', 'navigationRewrites', 'carrierTargets', 'grants', 'retirements'}
    live = validate_target_fence(database, plan, target_binding, authority_recheck)
    if live:
        required.remove('operatorSubjectId')
        required |= {'operatorIdentity', 'changeTicketSha256', 'approvalReviewSha256', 'businessDeployment', 'policyFence', 'ownershipFence'}
    if not live and 'ownershipFence' in plan:required.add('ownershipFence')
    if 'legacyNavigationFence' in plan:required.add('legacyNavigationFence')
    if 'legacyPayloadGovernance' in plan:required.add('legacyPayloadGovernance')
    if 'structuralDirectoryGovernance' in plan:required.add('structuralDirectoryGovernance')
    if 'reviewedSourceUnions' in plan:required.add('reviewedSourceUnions')
    if 'authenticationProtocolRuntime' in plan:required.add('authenticationProtocolRuntime')
    if set(plan) != required or plan['database'] != database:
        raise ValueError('Complete atomic reviewed plan required')
    if str(uuid.UUID(plan['commandId'])) != plan['commandId']:
        raise ValueError('Canonical command required')
    if live:
        identity=plan['operatorIdentity']
        if not isinstance(identity,str) or not identity or identity!=identity.strip() or len(identity)>128:
            raise ValueError('Explicit offline operator identity required')
        for field in ('changeTicketSha256','approvalReviewSha256'):
            if not isinstance(plan[field],str) or not re.fullmatch('[a-f0-9]{64}',plan[field]):
                raise ValueError('Independent reviewed operational evidence required')
    elif type(plan['operatorSubjectId']) is not int or plan['operatorSubjectId'] <= 0:
        raise ValueError('Explicit owned fixture operator required')
    for field in ('sourceSha256', 'preFenceSha256', 'catalogSha256', 'schemaSha256', 'runtimeValidationSha256', 'writeFreezeSha256', 'navigationSourceSha256'):
        if not re.fullmatch('[a-f0-9]{64}', plan[field]):
            raise ValueError('Missing explicit cutover evidence digest')
    if digest(catalog) != plan['catalogSha256'] or digest(schemas) != plan['schemaSha256']:
        raise ValueError('Actual catalog drift')
    plan_hash = digest(plan)
    with MysqlTransaction(database) as tx:
        if tx.query("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='pbac_source_authorization'") != ['0']:
            raise ValueError('Legacy source conversion is retired; use reviewed source authorization migration')
        if live and hasattr(authority_recheck,'bind_conversion_connection'):
            own=tx.query('SELECT CONNECTION_ID(),@@server_uuid')[0].split('\t')
            authority_recheck.bind_conversion_connection(int(own[0]),own[1])
        if live:
            if tx.query('SELECT @@server_uuid') != [target_binding['serverUuid']]:
                raise ValueError('Connected database server is not approved business target')
            epoch = plan['policyFence']['epoch']
            if tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE') != [str(epoch)]:
                raise ValueError('Current policy head drifted before conversion')
            if epoch == 0:
                if tx.query('SELECT COUNT(*) FROM pbac_policy_release') != ['0']:
                    raise ValueError('Head zero has policy history; recovery required')
            elif tx.query('SELECT digest FROM pbac_policy_release WHERE epoch=' + str(epoch) + ' FOR SHARE') != [plan['policyFence']['documentSha256']]:
                raise ValueError('Current active policy document drifted')
        if tx.query('SELECT id FROM pbac_conversion_lock WHERE id=1 FOR UPDATE') != ['1']:
            raise ValueError('Conversion lock schema absent')
        if plan.get('ownershipFence') is not None:
            from definition_ownership_fence import verify
            verify(tx,plan['ownershipFence'])
        relations, fences = capture(tx)
        if live:
            condition_rows={row['id']:row for row in relations['role_data_scope']}
            edge_rows={row['id']:row for row in relations['role_permission']}
            for grant in plan['grants']:
                binding=grant.get('legacyExecutionBinding',{})
                edge=edge_rows.get(grant.get('sourceRelationId'))
                condition=condition_rows.get(binding.get('conditionId'))
                if (edge is not None and edge['tenant_id'] is not None
                    and binding.get('module')=='scheduling' and binding.get('accessType')=='READ'
                    and (condition is None or condition['scope_type']=='SELF')
                    and plan['ownershipFence'] is None):
                    raise ValueError('Original scheduling SELF requires locked owner and actor evidence')
        from navigation_conversion import capture_navigation
        navigation = capture_navigation(tx)
        legacy_navigation=None
        if 'legacyNavigationFence' in plan:
            from navigation_semantic_fence import verify as verify_navigation_semantics
            legacy_navigation=verify_navigation_semantics(tx,plan['legacyNavigationFence'],navigation)
        receipt = tx.query("SELECT plan_sha256,post_source_sha256,post_fence_sha256,post_navigation_sha256 FROM pbac_conversion_batch_receipt WHERE command_id=" + literal(plan['commandId']) + ' FOR UPDATE')
        if receipt:
            if receipt != [plan_hash + '\t' + digest(relations) + '\t' + digest(fences) + '\t' + digest(navigation)]:
                raise ValueError('Committed command drift or revoked conversion; replay cannot recreate grants')
            if live: authority_recheck()
            tx.commit()
            return {'replayed': True, 'planSha256': plan_hash}
        if digest(relations) != plan['sourceSha256'] or digest(fences) != plan['preFenceSha256'] or digest(navigation) != plan['navigationSourceSha256']:
            raise ValueError('Locked original authority drift')
        selected, groups, retired = compile_changes(relations, fences, catalog, schemas, plan['grants'], plan['retirements'], navigation,(plan.get('ownershipFence') or {}).get('snapshot'),plan.get('reviewedSourceUnions'),legacy_navigation)
        structural_mutations=[]
        if 'structuralDirectoryGovernance' in plan:
            from structural_directory_governance import apply_locked
            review=plan['structuralDirectoryGovernance']
            if set(review)!={'review','reviewSha256'} or digest(review['review'])!=review['reviewSha256']:
                raise ValueError('Exact pinned structural directory semantic review required')
            mutation=apply_locked(tx,review['review'])
            structural_mutations.append(mutation)
            for row in navigation['menu']:
                if row['id']==mutation['before']['id']:row['path']=mutation['after']['path']
        edges = {e['id']: e for e in relations['role_permission']}
        retained, lineages = set(), []
        for (role_id, tenant_id, permission_id), group in groups.items():
            rid = group['existingId']
            if rid is None:
                tx.query('INSERT INTO role_permission(tenant_id,role_id,permission_id) VALUES(' + ','.join(map(literal, (tenant_id, role_id, permission_id))) + ')')
                rid = int(tx.query('SELECT LAST_INSERT_ID()')[0])
            retained.add(rid)
            condition = document(group['condition'])
            exists = tx.query('SELECT revision FROM pbac_grant_condition WHERE role_permission_id=' + str(rid) + ' FOR UPDATE')
            if exists:
                tx.query('UPDATE pbac_grant_condition SET condition_document=' + literal(condition) + ',revision=revision+1 WHERE role_permission_id=' + str(rid))
            else:
                tx.query('INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(' + str(rid) + ',' + literal(condition) + ',0)')
            for source_id in group['sources']:
                lineages.append((source_id, rid, permission_id, group['target']['permission_code'], digest(group['condition'])))
        # Keep a code-owned definition also required by a reviewed carrier. This
        # never keeps a retired role binding or manufactures an ALLOW source.
        carrier_definition_ids=set()
        catalog_actions={operation['action'] for operation in catalog['operations']}
        for item in plan['carrierTargets']:
            if 'carrierNamespace' not in item:continue
            owners=[c['tenant_id'] for c in navigation.get(item['carrierNamespace'],[]) if c['id']==item['carrierId']]
            if len(owners)!=1:raise ValueError('Exact carrier definition owner required')
            for action in item['targetActions']:
                if action not in catalog_actions:raise ValueError('Carrier definition action not registered')
                definitions=[p['id'] for p in relations['permission'] if p['tenant_id']==owners[0] and p['permission_code']==action and p['enabled']]
                if len(definitions)!=1:raise ValueError('Unique reviewed enabled carrier definition required')
                carrier_definition_ids.add(definitions[0])
        for pid, source_ids in selected.items():
            for rid in sorted(source_ids - retained):
                tx.query('DELETE FROM role_permission WHERE id=' + str(rid))
            if pid not in carrier_definition_ids and not any(g['target']['id'] == pid for g in groups.values()):
                tx.query('UPDATE permission SET enabled=0 WHERE id=' + str(pid))
        from navigation_conversion import rewrite_requirements
        # A complete generic projection owns every captured enabled carrier,
        # including retired entry capabilities and explicit structural directories.
        # The two protocols cannot be mixed: neither may silently omit an entry.
        if plan['carrierTargets'] and plan['navigationRewrites']:
            raise ValueError('Generic and entry-specific carrier rewrite cannot overlap in one plan')
        navigation_mutations = ([] if plan['carrierTargets'] else
            rewrite_requirements(tx, relations, navigation, plan['navigationRewrites'], selected, groups))
        carrier_mutations=[]
        if plan['carrierTargets']:
            from carrier_formula import compile_carriers,write_locked_projection,validate_menu_ancestors
            mappings={}; specific={}; structural=set(); protocols=set()
            for reviewed in plan['carrierTargets']:
                fields={'sourcePermissionId','targetActions','semanticEvidenceSha256'}
                if set(reviewed) not in (fields,fields|{'carrierNamespace','carrierId'},fields|{'carrierNamespace','carrierId','structuralDirectory'},fields|{'carrierNamespace','carrierId','authenticationProtocol'}) or not re.fullmatch('[a-f0-9]{64}',reviewed['semanticEvidenceSha256']):
                    raise ValueError('Complete unique carrier semantic review required')
                if 'carrierNamespace' in reviewed:
                    namespace=reviewed['carrierNamespace'];cid=reviewed['carrierId'];pid=reviewed['sourcePermissionId']
                    namespaces={'menu':('menu_permission_requirement','menu_id'),'ui_action':('ui_action_permission_requirement','ui_action_id'),'api_endpoint':('api_endpoint_permission_requirement','api_endpoint_id')}
                    if namespace not in namespaces:raise ValueError('Unknown reviewed carrier namespace')
                    table,fk=namespaces[namespace];key=(namespace,cid,pid)
                    if key in specific or not (any(row[fk]==cid and row['permission_id']==pid for row in navigation[table]) or any(c['id']==cid and c['required_permission_id']==pid and not any(row[fk]==cid for row in navigation[table]) for c in navigation[namespace])):
                        raise ValueError('Unknown or duplicate exact carrier contribution')
                    if 'structuralDirectory' in reviewed:
                        if reviewed['structuralDirectory'] is not True or namespace!='menu' or reviewed['targetActions']!=[]:raise ValueError('Explicit structural directory marker cannot grant actions')
                        structural.add(cid)
                    if 'authenticationProtocol' in reviewed:
                        evidence=plan.get('authenticationProtocolRuntime')
                        if reviewed['authenticationProtocol'] is not True or namespace!='api_endpoint' or reviewed['targetActions']!=[]:raise ValueError('Protocol marker cannot grant business actions')
                        if not isinstance(evidence,dict) or set(evidence)!={'snapshot','sha256'} or digest(evidence['snapshot'])!=evidence['sha256']:raise ValueError('Pinned actual protocol runtime evidence required')
                        runtime=evidence['snapshot']
                        if runtime.get('evidenceLevel')!='SPRING_MVC_REGISTRATION_AND_HTTP_BINDING_PROBE' or runtime.get('legacyRequirementFilterCount')!=0 or runtime.get('preAuthorizeCount')!=0:raise ValueError('Forward actual HTTP protocol evidence required')
                        carrier=next(c for c in navigation['api_endpoint'] if c['id']==cid)
                        matches=[e for e in runtime['entries'] if e['method']==carrier['method'] and e['template']==carrier['uri'] and e.get('protocolClassification')=='AUTHENTICATED_SESSION_CONTROL']
                        if len(matches)!=1:raise ValueError('Exact code-owned authentication protocol must be registered')
                        protocols.add(cid)
                    specific[key]=reviewed['targetActions']
                else:
                    if reviewed['sourcePermissionId'] in mappings:raise ValueError('Duplicate carrier capability review')
                    mappings[reviewed['sourcePermissionId']]=reviewed['targetActions']
            carrier_relations={**navigation,'permission':relations['permission']}
            projection=compile_carriers(carrier_relations,mappings,{o['action'] for o in catalog['operations']},specific,structural,protocols)
            validate_menu_ancestors(carrier_relations,projection)
            if navigation_mutations:raise ValueError('Generic and entry-specific carrier rewrite cannot overlap in one plan')
            carrier_mutations=write_locked_projection(tx,carrier_relations,projection)

        payload_mutations=[]
        if 'legacyPayloadGovernance' in plan:
            governance=plan['legacyPayloadGovernance']
            if live:
                original_binding=governance.get('sourceMetadata',{}).get('deploymentBinding')
                if not isinstance(original_binding,dict) or any(original_binding.get(k)!=target_binding[k] for k in ('database','namespace','deploymentUid','sourceDigest')):
                    raise ValueError('Legacy payload review belongs to another actual business deployment')
            from legacy_payload_governance import stop_reviewed
            payload_mutations=stop_reviewed(tx,governance)
        post, post_fences = capture(tx)
        post_navigation = capture_navigation(tx)
        for table in COLUMNS:
            if table not in ('role_permission', 'permission') and post[table] != relations[table]:
                raise ValueError('Conversion mutated unrelated authority')
        audit = {'schemaVersion': 1, 'structuralDirectoryGovernance':structural_mutations, 'legacyPayloadGovernance':payload_mutations, 'lineageCount': len(lineages), 'retirementCount': len(retired),
                 'schemaSha256': digest(schemas), 'navigationMutationCount':len(navigation_mutations), 'operatorSubjectId': plan.get('operatorSubjectId'),'legacyNavigationSourceSha256':None if 'legacyNavigationFence' not in plan else plan['legacyNavigationFence']['sourceSha256']}
        if live:
            audit['businessDeployment'] = plan['businessDeployment']
            audit['policyFence'] = plan['policyFence']
            audit['ownershipSourceSha256'] = None if plan['ownershipFence'] is None else plan['ownershipFence']['sourceSha256']
            audit.update(kind='OFFLINE_OPERATOR_AUTHORITY_CONVERSION',sourceKind='OPERATOR_CONTROL',operatorIdentity=plan['operatorIdentity'],changeTicketSha256=plan['changeTicketSha256'],approvalReviewSha256=plan['approvalReviewSha256'])
        columns = ('command_id','operator_subject_id','operator_identity','environment_name','database_name','source_sha256','pre_fence_sha256','catalog_sha256','plan_sha256','runtime_validation_sha256','write_freeze_sha256','post_source_sha256','post_fence_sha256','post_navigation_sha256','audit_document','created_at')
        values = (plan['commandId'],plan.get('operatorSubjectId'),plan.get('operatorIdentity'),plan['environment'],database,plan['sourceSha256'],plan['preFenceSha256'],plan['catalogSha256'],plan_hash,plan['runtimeValidationSha256'],plan['writeFreezeSha256'],digest(post),digest(post_fences),digest(post_navigation),document(audit))
        tx.query('INSERT INTO pbac_conversion_batch_receipt(' + ','.join(columns) + ') VALUES(' + ','.join(map(literal, values)) + ',UTC_TIMESTAMP(6))')
        def original_document(sid):
            edge = edges[sid]
            return {'edge': edge, 'permission': next(p for p in relations['permission'] if p['id']==edge['permission_id']),
                    'role': next(r for r in relations['role'] if r['id']==edge['role_id']),
                    'nativeCondition': next((c for c in fences['conditions'] if c['role_permission_id']==sid), None),
                    'legacyConditions': [c for c in relations['role_data_scope'] if c['role_id']==edge['role_id']],
                    'reviewedExecutionBindings': [g for g in plan['grants'] if g['sourceRelationId']==sid],
                    'originalFenceSha256': digest(fences)}
        generations = {(g['source_kind'],g['source_id']): g['generation'] for g in fences['generations']}
        current = {(g['source_kind'],g['source_id']): g['generation'] for g in post_fences['generations']}
        for sid, tid, pid, action, condition_hash in lineages:
            edge = edges[sid]
            vals = (plan['commandId'],sid,edge['permission_id'],edge['role_id'],edge['tenant_id'] or 0,generations.get(('ROLE_PERMISSION',sid)),tid,pid,action,current.get(('ROLE_PERMISSION',tid)),condition_hash,document(original_document(sid)))
            tx.query('INSERT INTO pbac_conversion_grant_lineage(command_id,source_relation_id,source_permission_id,source_role_id,scope_owner_id,source_generation,target_role_permission_id,target_permission_id,target_action,target_generation,condition_sha256,original_source_document) VALUES(' + ','.join(map(literal, vals)) + ')')
        for pid, retirement in retired.items():
            for sid in retirement['sourceRelationIds']:
                edge = edges[sid]
                vals = (plan['commandId'],pid,sid,edge['tenant_id'] or 0,document(original_document(sid)),retirement['dispositionSha256'])
                tx.query('INSERT INTO pbac_conversion_retirement_receipt(command_id,source_permission_id,source_relation_id,scope_owner_id,original_source_document,disposition_sha256) VALUES(' + ','.join(map(literal, vals)) + ')')
        for mutation in carrier_mutations:
            tx.query('INSERT INTO pbac_conversion_carrier_receipt(command_id,carrier_namespace,carrier_id,scope_owner_id,disposition,original_source_document) VALUES ('+','.join(literal(v) for v in (plan['commandId'],mutation['namespace'],mutation['before']['id'],mutation['before']['tenant_id'] or 0,mutation.get('disposition', 'CONDITIONAL' if mutation['afterEnabled'] else 'RETIRE_NO_ALLOW'),document(mutation)))+')')
        for mutation in navigation_mutations:
            tx.query('INSERT INTO pbac_conversion_navigation_receipt(command_id,requirement_id,menu_id,scope_owner_id,source_permission_id,target_permission_id,original_group,original_negated,original_source_document) VALUES(' + ','.join(map(literal, (plan['commandId'],mutation['id'],mutation['menu_id'],mutation['tenant_id'] or 0,mutation['permission_id'],mutation['target_permission_id'],mutation['requirement_group'],mutation['negated'],document(mutation)))) + ')')
        if live: authority_recheck()
        tx.commit()
        return {'replayed': False, 'planSha256': plan_hash, 'nativeGrantCount': len(groups), 'retiredPermissionCount': len(retired)}
