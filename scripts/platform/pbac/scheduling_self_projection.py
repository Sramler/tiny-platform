"""Finite legacy SELF objects + native server-owned stable creator predicate.

Each legacy branch is bound to its original actor and exact owner literal and ID.
Only reviewed definition list consumers may use it. Runtime/read/write consumers
with no old DataScope consumption must not inherit this predicate.
"""
from condition_projection import validate_native

TABLE_BY_RESOURCE={'scheduling-task-type':'scheduling_task_type','scheduling-task':'scheduling_task','scheduling-chain':'scheduling_chain'}


def equal(namespace,name,value):
    return dict(kind='equal',attribute=dict(namespace=namespace,name=name),expected=dict(kind='text',value=value))


def self_condition(ownership,scope_tenant,resource,attributes,action,execution_point):
    table=TABLE_BY_RESOURCE.get(resource)
    kind=resource.removeprefix('scheduling-')
    if table is None or action!='scheduling:'+kind+':list' or execution_point!='tenant.scheduling.'+kind+'.list' or type(scope_tenant) is not int or scope_tenant<=0:
        raise ValueError('Only exact tenant definition list consumers may inherit old SELF')
    subjects=ownership['subjects'];rows=ownership['relations'][table]
    if len({s['id'] for s in subjects})!=len(subjects) or len({s['username'] for s in subjects})!=len(subjects):
        raise ValueError('Ambiguous legacy owner actors')
    clauses=[dict(kind='same',left=dict(namespace='RESOURCE',name='createdBy'),right=dict(namespace='SUBJECT',name='id'))]
    for subject in sorted(subjects,key=lambda s:s['id']):
        actor=str(subject['id']);name=subject['username']
        if actor==name:continue
        ids=sorted({r['id'] for r in rows if r['tenant_id']==scope_tenant and r['created_by']==name})
        if not ids:continue
        owned=[equal('RESOURCE','id',str(identity)) for identity in ids]
        finite=owned[0] if len(owned)==1 else dict(kind='any',conditions=owned)
        clauses.append(dict(kind='all',conditions=[equal('SUBJECT','id',actor),equal('RESOURCE','createdBy',name),finite]))
    predicate=clauses[0] if len(clauses)==1 else dict(kind='any',conditions=clauses)
    validate_native(predicate,attributes)
    return predicate
