"""Owned metadata-only lifecycle CAS proof, no business database access."""
import os,copy,json
from authority_snapshot import digest
from mysql_transaction import MysqlTransaction
from legacy_payload_governance import stop_reviewed

def snapshot(tx):
    columns={'scheduling_chain_run':['id','tenant_id','status','end_time','lock_version'],
             'scheduling_task_instance':['id','tenant_id','status','attempt_no'],
             'QRTZ_TRIGGERS':['TRIGGER_NAME'],'QRTZ_JOB_DETAILS':['JOB_NAME']}
    rows={}
    for table,cols in columns.items():
        physical=tx.query("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND LOWER(TABLE_NAME)="+"'"+table.lower()+"'")[0]
        expr=','.join("'%s',`%s`"%(c,c) for c in cols)
        rows[table]=[json.loads(bytes.fromhex(x)) for x in tx.query('SELECT HEX(JSON_OBJECT('+expr+')) FROM '+physical+' ORDER BY '+cols[0])]
    src=dict(database=tx.database,columns=columns,rows=rows,payloadBodiesExported=False,delegationProofsExported=False)
    targets=[dict(table=t,id=r['id']) for t in ('scheduling_chain_run','scheduling_task_instance') for r in rows[t]]
    return dict(schemaVersion=1,sourceMetadata=src,sourceMetadataSha256=digest(src),reviewedTargets=targets,storedTimeZone='UTC',semanticEvidenceSha256='a'*64)
def seed(tx):
    for t in ('scheduling_execution_lease','scheduling_task_instance','scheduling_chain_run'):tx.query('DELETE FROM '+t)
    tx.query("INSERT INTO scheduling_chain_run(id,tenant_id,status,lock_version) VALUES (1,11,'RUNNING',7)")
    tx.query("INSERT INTO scheduling_task_instance(id,tenant_id,status,attempt_no,scheduled_at,next_retry_at,locked_by,lock_time) VALUES (1,11,'PENDING',3,NOW(),NOW(),'old-worker',NOW()),(2,11,'PENDING',3,NOW(),NOW(),'old-worker',NOW()),(3,11,'PENDING',3,NOW(),NOW(),'old-worker',NOW()),(4,11,'RUNNING',4,NOW(),NOW(),'old-worker',NOW())")
    tx.query('INSERT INTO scheduling_execution_lease(instance_id,epoch) VALUES (4,9)')

def main():
    db=os.environ['DB_NAME']
    if not db.startswith('tp_pbac_') or len(db)!=40:raise ValueError('Owned database only')
    with MysqlTransaction(db) as tx:seed(tx);review=snapshot(tx);tx.commit()
    with MysqlTransaction(db) as tx:
        receipts=stop_reviewed(tx,review)
        if len(receipts)!=5 or any(r['afterStatus']!='FAILED' or r['physicalExitClaimed'] for r in receipts):raise AssertionError('No fake physical cancellation/authority')
        # Intentional outer rollback must restore lease, revisions and statuses.
    with MysqlTransaction(db) as tx:
        if snapshot(tx)!=review:raise AssertionError('Rollback changed original metadata')
        if tx.query('SELECT COUNT(*) FROM scheduling_execution_lease')!=['1']:raise AssertionError('Rollback lost original lease')
        if tx.query('SELECT SUM(command_revision) FROM scheduling_task_instance')!=['0']:raise AssertionError('Rollback retained revision increments')
        tx.commit()
    with MysqlTransaction(db) as tx:stop_reviewed(tx,review);tx.commit()
    with MysqlTransaction(db) as tx:
        if tx.query("SELECT COUNT(*) FROM scheduling_task_instance WHERE status='FAILED' AND command_revision=1 AND scheduled_at IS NULL AND next_retry_at IS NULL AND locked_by IS NULL AND lock_time IS NULL AND error_message='MIGRATION_RETIRED_NO_AUTHORITY'")!=['4']:raise AssertionError('Exact native revision/lock cleanup')
        if tx.query('SELECT SUM(attempt_no) FROM scheduling_task_instance')!=['13']:raise AssertionError('Historical attempts changed')
        if tx.query('SELECT COUNT(*) FROM scheduling_execution_lease')!=['0']:raise AssertionError('Original lease retained')
        if tx.query("SELECT COUNT(*) FROM scheduling_chain_run WHERE status='FAILED' AND lock_version=8 AND end_time IS NOT NULL")!=['1']:raise AssertionError('Exact chain CAS')
        tx.commit()
    try:
        with MysqlTransaction(db) as tx:stop_reviewed(tx,review)
    except ValueError:pass
    else:raise AssertionError('Stale original governance replay accepted')
    with MysqlTransaction(db) as tx:seed(tx);review=snapshot(tx);tx.query("UPDATE scheduling_task_instance SET authorization_delegation_id='owned-original-proof' WHERE id=4");tx.commit()
    try:
        with MysqlTransaction(db) as tx:stop_reviewed(tx,review);tx.commit()
    except ValueError:pass
    else:raise AssertionError('Real original delegate classified as legacy')
    with MysqlTransaction(db) as tx:
        if tx.query("SELECT COUNT(*) FROM scheduling_task_instance WHERE status IN ('PENDING','RUNNING')")!=['4'] or tx.query("SELECT COUNT(*) FROM scheduling_chain_run WHERE status='RUNNING'")!=['1']:raise AssertionError('Proof rejection left partial stop')
        tx.commit()
    print('Owned legacy lifecycle real SQL PASS: exact5 CAS, native396revision, outer rollback, stale replay, original delegate rejection; no authority minted')
if __name__=='__main__':main()
