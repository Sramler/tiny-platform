"""Bind an owner's reviewed workflow edge manifest to a freshly locked cutover source.

The historical artifact supplies semantic provenance; current source/fence digests
must be regenerated under the cutover freeze. No missing coarse authority is added.
"""
import json
import hashlib
from authority_snapshot import digest
from atomic_conversion import document, compile_changes, strict_json


def workflow_plan(owner, relations, fences, navigation, catalog_bytes, schema_bytes, command_id, operator_id,
                  runtime_validation_sha256, write_freeze_sha256):
    if owner.get('kind') != 'WORKFLOW_DIGEST_BOUND_EDGE_CONVERSION_INPUT' or owner.get('status') != 'READY_FOR_STRICT_SOURCEWRITER_NOT_EXECUTION_RECEIPT':
        raise ValueError('Reviewed owner edge input required')
    catalog, schemas = json.loads(catalog_bytes), json.loads(schema_bytes)
    if owner['catalogSha256'] != hashlib.sha256(catalog_bytes).hexdigest():
        raise ValueError('Owner actual catalog drift')
    edges = {e['id']: e for e in relations['role_permission']}
    roles = {e['id']: e for e in relations['role']}
    permissions = {e['id']: e for e in relations['permission']}
    conditions = {e['role_permission_id']: strict_json(e['condition_document']) for e in fences['conditions']}
    grants, retirement_groups, seen = [], {}, set()
    for reviewed in owner['entries']:
        sid = reviewed['sourceRelationId']
        edge = edges.get(sid)
        if sid in seen or edge is None:
            raise ValueError('Unknown or duplicate owner source')
        seen.add(sid)
        if (edge != reviewed['originalRelation'] or roles[edge['role_id']] != reviewed['originalRole']
                or permissions[edge['permission_id']] != reviewed['originalPermission']):
            raise ValueError('Original source identity/scope/status drift; renewed review required')
        assignments = [a for a in relations['role_assignment'] if a['role_id']==edge['role_id']]
        if digest(assignments) != digest(reviewed['originalAssignments']):
            raise ValueError('Original assignment scope or validity drift')
        if reviewed['disposition'] == 'RETIRE_NO_ALLOW':
            if reviewed['targetActions']:
                raise ValueError('Retirement has target ALLOW')
            retirement_groups.setdefault(edge['permission_id'], []).append(sid)
        elif reviewed['disposition'] == 'PRESERVE_PHASE_ONLY':
            if reviewed['targetActions'] != [reviewed['sourceAction']]:
                raise ValueError('Phase preservation cannot add execution authority')
            predicate = strict_json(reviewed['conditionDocument'])
            original = conditions.get(sid)
            if original is not None and original != predicate:
                predicate = {'kind':'all','conditions':[original,predicate]}
            grants.append(dict(sourceRelationId=sid,targetAction=reviewed['sourceAction'],
                conditionDocument=document(predicate),semanticEvidenceSha256=reviewed['semanticEvidenceSha256'],legacyExecutionBinding=reviewed['legacyExecutionBinding']))
        else:
            raise ValueError('Unknown owner disposition')
    retirements = [dict(permissionId=pid,sourceRelationIds=sorted(ids),dispositionSha256=owner['ownerReviewSha256'])
                   for pid,ids in sorted(retirement_groups.items())]
    compile_changes(relations,fences,catalog,schemas,grants,retirements)
    return dict(schemaVersion=2,commandId=command_id,operatorSubjectId=operator_id,
                environment=owner['environment'],database=owner['database'],sourceSha256=digest(relations),
                preFenceSha256=digest(fences),catalogSha256=digest(catalog),schemaSha256=digest(schemas),
                runtimeValidationSha256=runtime_validation_sha256,writeFreezeSha256=write_freeze_sha256,
                navigationSourceSha256=digest(navigation),navigationRewrites=[],carrierTargets=[],grants=grants,retirements=retirements)
