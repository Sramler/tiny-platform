"""Execution-level owner input merge. Final locked cutover evidence remains mandatory.

No source row is substituted by action name. Forward-installed definitions may be
additional rows; all historical source/role/lifecycle rows must remain identical.
"""
from authority_snapshot import digest
from atomic_conversion import document, strict_json, compile_changes


def bind_execution_inputs(historical, current, fences, inputs, catalog, schemas, source_binding, target_binding):
    required={"environment","database","deploymentUid"}
    if not required<=source_binding.keys() or not required<=target_binding.keys() or any(source_binding[k]!=target_binding[k] for k in required):
        raise ValueError("Source business database/deployment identity mismatch")
    for table in ('role','role_permission','role_assignment','role_hierarchy','role_data_scope','role_data_scope_item'):
        present={row['id']:row for row in current[table]}
        for row in historical[table]:
            if present.get(row['id'])!=row:
                raise ValueError('Historical source/lifecycle drift: renewed semantic review required')
    permissions={row['id']:row for row in current['permission']}
    for row in historical['permission']:
        if permissions.get(row['id'])!=row:
            raise ValueError('Historical permission scope/status drift')
    historical_ids={row['id'] for row in historical['role_permission']}
    original={row['role_permission_id']:strict_json(row['condition_document']) for row in fences['conditions']}
    grants=[];retirements=[];contributions=set();retired=set()
    for reviewed in inputs:
        if reviewed.get('sourceSha256')!=digest(historical):
            raise ValueError('Owner input historical source digest mismatch')
        if reviewed.get('blocked') or reviewed.get('unsupported') or reviewed.get('finiteNavigationPendingBinding'):
            raise ValueError('Unresolved owner input cannot become cutover plan')
        for grant in reviewed.get('grants',[]):
            sid=grant['sourceRelationId'];key=(sid,grant['targetAction'])
            if sid not in historical_ids or sid in retired or key in contributions:
                raise ValueError('Unknown, retired, or duplicate original contribution')
            contributions.add(key)
            predicate=strict_json(grant['conditionDocument']);locked=original.get(sid)
            if locked is not None and predicate!=locked:
                predicate={'kind':'all','conditions':[locked,predicate]}
            grants.append({**grant,'conditionDocument':document(predicate)})
        for retirement in reviewed.get('retirements',[]):
            ids=set(retirement['sourceRelationIds'])
            if not ids or not ids<=historical_ids or ids&retired or ids&{sid for sid,_ in contributions}:
                raise ValueError('Invalid retirement or conflicting ALLOW contribution')
            retired.update(ids);retirements.append(retirement)
    if retired|{sid for sid,_ in contributions}!=historical_ids:
        raise ValueError('Original edge coverage incomplete')
    compile_changes(current,fences,catalog,schemas,grants,retirements)
    return grants,retirements


def validate_catalog_extension(reviewed_schemas, final_schemas, used_actions):
    """New modules do not invalidate unchanged reviewed actions; changed contracts do."""
    level='ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS'
    if reviewed_schemas.get('evidenceLevel')!=level or final_schemas.get('evidenceLevel')!=level:
        raise ValueError('Actual application schema exports required')
    def index(source):
        result={}
        for operation in source['operations']:
            action=operation['action']
            if action in result:raise ValueError('Duplicate actual action contract')
            result[action]={'resource':operation['resource'],
                            'executionPoints':sorted(operation['executionPoints']),
                            'attributes':sorted(operation['attributes'],key=lambda a:(a['namespace'],a['name'],a['type']))}
        return result
    before,after=index(reviewed_schemas),index(final_schemas)
    for action in used_actions:
        if action not in before or after.get(action)!=before[action]:
            raise ValueError('Reviewed target contract changed: renewed semantic review required')


def execution_review_input(review, historical, review_sha256):
    """Turn a complete exact-edge review into writer input; no code/ID substitution."""
    import re
    if not re.fullmatch('[a-f0-9]{64}', review_sha256):
        raise ValueError('Pinned owner review SHA required')
    if review.get('sourceSha256') != digest(historical):
        raise ValueError('Execution review source digest mismatch')
    edges={e['id']:e for e in historical['role_permission']}
    permissions={p['id']:p for p in historical['permission']}
    grants=[];retirements={};seen=set()
    required={'sourceRelationId','targetAction','conditionDocument','semanticEvidenceSha256','legacyExecutionBinding'}
    for entry in review['entries']:
        sid=entry['sourceRelationId'];edge=edges.get(sid)
        if sid in seen or edge is None or edge != entry['originalRelation']:
            raise ValueError('Unknown, duplicate or changed reviewed edge')
        if permissions[edge['permission_id']] != entry['originalPermission']:
            raise ValueError('Reviewed permission identity or status drift')
        seen.add(sid)
        if entry['status'] != 'REVIEWED_EXECUTION_SEMANTICS':
            raise ValueError('Execution capability remains unresolved')
        contributions=entry['targetContributions']
        if entry['disposition']=='RETIRE_NO_ALLOW':
            if contributions:raise ValueError('Retirement contains ALLOW')
            retirements.setdefault(edge['permission_id'],[]).append(sid)
        else:
            if not contributions:raise ValueError('Preserved capability has no finite target')
            for contribution in contributions:
                if contribution.get('conditionMerge')!='ALL_WITH_LOCKED_CURRENT_ORIGINAL_CONDITION_IF_PRESENT':
                    raise ValueError('Current original condition must remain conjunctive')
                grant={key:contribution[key] for key in required-{'sourceRelationId'}}
                grants.append({**grant,'sourceRelationId':sid})
    if seen != set(edges):raise ValueError('Reviewed original edge coverage incomplete')
    return {'sourceSha256':digest(historical),'grants':grants,
            'retirements':[{'permissionId':pid,'sourceRelationIds':sorted(ids),'dispositionSha256':review_sha256}
                           for pid,ids in sorted(retirements.items())]}
