"""Locked PIP evidence for finite legacy scheduling owner projections.

Definition parameters, payloads, hashes and credential material are excluded.
Username appears only in this one-time reviewed evidence, never a runtime fallback.
"""
import json
from authority_snapshot import digest
from mysql_transaction import literal

TABLES=('scheduling_task_type','scheduling_task','scheduling_chain')
REVISION_FIELDS=('revision','pbac_revision','definition_revision','config_revision')


def capture(tx, subjects):
    if not isinstance(subjects,list) or not subjects or any(type(s) is not int or s<=0 for s in subjects) or len(set(subjects))!=len(subjects):
        raise ValueError('Explicit unique source actor IDs required for ownership projection')
    schema={}
    for table in TABLES:
        fields=tx.query("SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name="+literal(table)+" AND column_name IN('id','tenant_id','created_by',"+','.join(literal(v) for v in REVISION_FIELDS)+") ORDER BY ordinal_position")
        if not {'id','tenant_id','created_by'}<=set(fields):
            raise ValueError('Actual definition owner schema missing')
        schema[table]=[f for f in REVISION_FIELDS if f in fields]
    relations={}
    for table in TABLES:
        fields="'id',id,'tenant_id',tenant_id,'created_by',created_by"+''.join(","+literal(f)+",`"+f+"`" for f in schema[table])
        relations[table]=[json.loads(bytes.fromhex(row)) for row in tx.query('SELECT HEX(JSON_OBJECT('+fields+')) FROM `'+table+'` ORDER BY id FOR SHARE')]
    users=[json.loads(bytes.fromhex(row)) for row in tx.query("SELECT HEX(JSON_OBJECT('id',id,'username',username)) FROM user WHERE id IN("+','.join(str(s) for s in sorted(subjects))+') ORDER BY id FOR SHARE')]
    if {r['id'] for r in users}!=set(subjects) or any(not isinstance(r['username'],str) or not r['username'] for r in users):
        raise ValueError('Source actor identity mapping missing')
    if len({r['username'] for r in users})!=len(users):
        raise ValueError('Ambiguous original username owner mapping')
    return dict(schemaVersion=1,revisionColumns=schema,relations=relations,subjects=users)


def verify(tx, fence):
    if fence is None:return
    if not isinstance(fence,dict) or set(fence)!={'sourceSha256','snapshot'}:
        raise ValueError('Complete definition ownership source fence required')
    snapshot=fence['snapshot']
    if not isinstance(snapshot,dict) or set(snapshot)!={'schemaVersion','revisionColumns','relations','subjects'}:
        raise ValueError('Definition ownership source shape invalid')
    subjects=[r['id'] for r in snapshot['subjects']]
    current=capture(tx,subjects)
    if digest(current)!=fence['sourceSha256'] or digest(snapshot)!=fence['sourceSha256']:
        raise ValueError('Locked definition owner or original actor mapping drift')
