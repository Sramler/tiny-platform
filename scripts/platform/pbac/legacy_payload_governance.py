"""Exact offline lifecycle stop; never manufactures execution authority or payloads.

Call only in the conversion's already frozen transaction. Reviewed metadata and
all Quartz metadata are range-locked; terminal history and definitions stay intact.
"""
import json
from datetime import datetime,timezone
from zoneinfo import ZoneInfo
from authority_snapshot import digest
from mysql_transaction import literal
ALLOWED={'scheduling_chain_run':{'RUNNING'},'scheduling_task_instance':{'PENDING','RUNNING'}}
PROOF_FIELDS={'scheduling_chain_run':('authorization_parent_id','authorization_delegation_id','authorization_subject_id'), 'scheduling_task_instance':('authorization_delegation_id','authorization_subject_id')}
def stop_reviewed(tx, review):
    if set(review)!={'schemaVersion','sourceMetadata','sourceMetadataSha256','reviewedTargets','storedTimeZone','semanticEvidenceSha256'} or review['schemaVersion']!=1:raise ValueError('Exact reviewed payload governance required')
    original=review['sourceMetadata']
    if digest(original)!=review['sourceMetadataSha256'] or original.get('payloadBodiesExported') is not False or original.get('delegationProofsExported') is not False:raise ValueError('Restricted lifecycle metadata digest required')
    if original['database']!=tx.database:raise ValueError('Payload metadata belongs to another database')
    if not isinstance(review['semanticEvidenceSha256'],str) or len(review['semanticEvidenceSha256'])!=64:raise ValueError('Owner lifecycle review digest required')
    zone=ZoneInfo(review['storedTimeZone']);now=datetime.now(timezone.utc);stored=now.astimezone(zone).strftime('%Y-%m-%d %H:%M:%S')
    targets={(x['table'],str(x['id'])) for x in review['reviewedTargets']}
    if len(targets)!=len(review['reviewedTargets']):raise ValueError('Unique exact stop targets required')
    expected={(table,str(row['id'])) for table,statuses in ALLOWED.items() for row in original['rows'].get(table,[]) if row['status'] in statuses}
    if targets!=expected or len(targets)!=5:raise ValueError('Exactly reviewed four tasks and one running chain required')
    receipts=[]
    for table in original['columns']:
        columns=original['columns'][table]
        if table not in (*ALLOWED,'numbering_outbox_event','QRTZ_TRIGGERS','QRTZ_JOB_DETAILS'):raise ValueError('Unsupported payload metadata table')
        # Metadata column identifiers come only from the code-owned snapshot field list.
        from pathlib import Path
        import importlib.util
        path=Path(__file__).resolve().parents[3]/'deploy/standard_cluster/snapshot-pbac-runtime-payloads.py'
        spec=importlib.util.spec_from_file_location('payload_metadata_fields',path);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
        if any(c not in module.FIELDS[table] for c in columns):raise ValueError('Non-metadata field forbidden')
        physical=tx.query("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND LOWER(TABLE_NAME)="+literal(table.lower()))
        if len(physical)!=1 or physical[0].casefold()!=table.casefold():raise ValueError('Exactly one recognized physical metadata table required')
        physical_table=physical[0]
        fields=','.join("'%s',`%s`"%(c,c) for c in columns)
        current=[json.loads(bytes.fromhex(wire)) for wire in tx.query('SELECT HEX(JSON_OBJECT('+fields+')) FROM `'+physical_table+'` ORDER BY `'+columns[0]+'` FOR UPDATE')]
        if current!=original['rows'][table]:raise ValueError('Locked original lifecycle metadata drift')
        if table.startswith('QRTZ') and current:raise ValueError('Old Quartz payload exists; exact separate disposition required')
        if table not in ALLOWED:continue
        actual_columns=set(tx.query("SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME="+literal(table)))
        for row in current:
            if (table,str(row['id'])) not in targets:continue
            proofs=[c for c in PROOF_FIELDS[table] if c in actual_columns]
            if proofs and tx.query('SELECT id FROM `'+table+'` WHERE id='+literal(row['id'])+' AND ('+' OR '.join('`'+c+'` IS NOT NULL' for c in proofs)+') FOR UPDATE'):raise ValueError('Original execution authority exists; cannot classify as legacy no-proof')
            assignments=["status='FAILED'"]
            locked_revision=None
            if table=='scheduling_task_instance':
                if 'command_revision' not in actual_columns:raise ValueError('Native task revision required before legacy governance')
                revision_rows=tx.query('SELECT command_revision FROM scheduling_task_instance WHERE id='+literal(row['id'])+' FOR UPDATE')
                if len(revision_rows)!=1:raise ValueError('Exactly one original task required')
                locked_revision=int(revision_rows[0])
            if table=='scheduling_chain_run':
                assignments.append('end_time='+literal(stored))
                if 'lock_version' in actual_columns:assignments.append('lock_version=lock_version+1')
            else:
                assignments.append('updated_at='+literal(stored))
                for field in ('scheduled_at','next_retry_at','locked_by','lock_time'):
                    if field in actual_columns:assignments.append(field+'=NULL')
                if 'error_message' in actual_columns:assignments.append("error_message='MIGRATION_RETIRED_NO_AUTHORITY'")
            where='id='+literal(row['id'])+' AND tenant_id <=> '+literal(row['tenant_id'])+' AND BINARY status=BINARY '+literal(row['status'])
            if 'lock_version' in row:where+=' AND lock_version='+literal(row['lock_version'])
            if table=='scheduling_chain_run' and 'end_time' in row:where+=' AND end_time <=> '+literal(row['end_time'])
            if locked_revision is not None:where+=' AND command_revision='+literal(locked_revision)
            for proof in proofs:where+=' AND `'+proof+'` IS NULL'
            leases=[]
            if table=='scheduling_task_instance':
                if not tx.query("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='scheduling_execution_lease'"):raise ValueError('Native execution lease table required')
                leases=tx.query('SELECT epoch FROM scheduling_execution_lease WHERE instance_id='+literal(row['id'])+' FOR UPDATE')
            try:
                changed=tx.query('UPDATE `'+table+'` SET '+','.join(assignments)+' WHERE '+where+'; SELECT ROW_COUNT()')
            except RuntimeError:
                import re
                # mysql exits on a SQL error; expose only a stable error number,
                # never SQL/payload values or arbitrary database error text.
                try:tx.process.wait(timeout=1)
                except __import__('subprocess').TimeoutExpired:raise
                if tx.process.poll() is not None:
                    detail=tx.process.stderr.read().decode(errors='replace')
                    number=re.search(r'ERROR ([0-9]+)',detail)
                    column=re.search(r"Unknown column '([a-z_]+)'",detail)
                    safe_column=' column '+column.group(1) if column and column.group(1) in actual_columns|{'updated_at','lock_version','end_time','command_revision'} else ''
                    raise RuntimeError('Legacy lifecycle SQL rejected'+(' code '+number.group(1) if number else '')+safe_column) from None
                raise
            if changed!=['1']:raise ValueError('Legacy lifecycle stop CAS failed')
            if table=='scheduling_task_instance':
                deleted=tx.query('DELETE FROM scheduling_execution_lease WHERE instance_id='+literal(row['id'])+'; SELECT ROW_COUNT()')
                if deleted!=[str(len(leases))]:raise ValueError('Legacy lease deletion CAS failed')
            after_fields=['status']+(['command_revision','attempt_no'] if table=='scheduling_task_instance' else ['lock_version','end_time'])
            after_expr=','.join("'%s',`%s`"%(c,c) for c in after_fields)
            after_rows=tx.query('SELECT HEX(JSON_OBJECT('+after_expr+')) FROM `'+table+'` WHERE id='+literal(row['id'])+' FOR UPDATE')
            if len(after_rows)!=1:raise ValueError('Exactly one final lifecycle row required')
            after=json.loads(bytes.fromhex(after_rows[0]))
            if after['status']!='FAILED' or (locked_revision is not None and after['command_revision']!=locked_revision+1):raise ValueError('Final native lifecycle revision mismatch')
            receipts.append(dict(table=table,before=row,after=after,afterStatus='FAILED',beforeCommandRevision=locked_revision,beforeLeaseEpochs=[int(epoch) for epoch in leases],afterLeaseEpochs=[],leaseRowsRemoved=len(leases),stoppedAt=now.isoformat(),authorityCreated=False,physicalExitClaimed=False,kind='OFFLINE_OPERATOR_STOP_UNPROVABLE_LEGACY_EXECUTION'))
    if len(receipts)!=5:raise ValueError('Incomplete old payload governance')
    return receipts
