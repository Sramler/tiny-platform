"""Actual operational identity + business target + finite writer drain fence.

This is offline maintenance authority. It creates no runtime principal or grant.
Caller artifacts must already have been reviewed and pinned by the plan.
"""
import importlib.util
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = None


def build_workload_authority(database, freeze, ticket):
    if freeze.get('kind') != 'PBAC_WRITERS_FROZEN' or freeze.get('writersDrained') is not True:
        raise ValueError('Explicit all-writer freeze and drain required')
    if ticket.get('kind') != 'PBAC_WORKLOAD_REGISTRATION_CHANGE_TICKET' or ticket.get('approved') is not True:
        raise ValueError('Approved offline workload registration change ticket required')
    sys.path.insert(0, str(ROOT/'deploy/standard_cluster'))
    sys.path.insert(0, str(ROOT/'scripts/platform/pbac'))
    spec=importlib.util.spec_from_file_location('pbac_cluster_access',ROOT/'deploy/standard_cluster/verify-pbac-components.py')
    cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
    from business_database import resolve_business_database
    binding=resolve_business_database(cluster,database)
    for evidence in (freeze,ticket):
        if any(evidence.get(k)!=binding[k] for k in ('database','namespace','deploymentUid')):
            raise ValueError('Operational evidence belongs to another business target')
    identity=json.loads(cluster.k('auth','whoami','-o','json'))['status']['userInfo']['username']
    if not identity or ticket.get('operatorIdentity')!=identity:
        raise ValueError('Actual operator differs from approved conversion ticket')
    if cluster.k('auth','can-i','create','pods/exec').decode().strip()!='yes':
        raise ValueError('Operator lacks approved database transport control')
    binding['serverUuid']=cluster.sql('SELECT @@server_uuid;').decode().strip()
    writers=freeze.get('writerDeployments')
    if not isinstance(writers,list) or not writers or any(set(w)!={'name','uid'} or not w['name'] or not w['uid'] for w in writers):
        raise ValueError('Explicit reviewed writer deployment identities required')
    if len({w['name'] for w in writers})!=len(writers) or not {binding['deploymentName'],'mysql-business-example-ssh'}.issubset({w['name'] for w in writers}):
        raise ValueError('Application and database auxiliary writer entrances must be frozen')
    if freeze.get('databaseSessionDrain')!='NO_OTHER_TARGET_DATABASE_SESSIONS':
        raise ValueError('Explicit external database session drain required')

    conversion_connection=[None]
    def bind_conversion_connection(connection_id, server_uuid):
        if conversion_connection[0] is not None or type(connection_id) is not int or connection_id<=0 or server_uuid!=binding['serverUuid']:
            raise ValueError('Unique same-server maintenance connection required')
        conversion_connection[0]=connection_id

    def current_authority():
        current=resolve_business_database(cluster,database)
        if any(current[k]!=binding[k] for k in ('database','namespace','deploymentUid','sourceDigest')):
            raise ValueError('Business target changed during conversion')
        deadline=datetime.fromisoformat(freeze['validUntil'].replace('Z','+00:00'))
        if deadline.tzinfo is None or deadline<=datetime.now(timezone.utc):
            raise ValueError('Writer freeze expired')
        for writer in writers:
            observed=json.loads(cluster.k('get','deployment',writer['name'],'-o','json'))
            if observed['metadata']['uid']!=writer['uid'] or observed['spec'].get('replicas')!=0:
                raise ValueError('Reviewed writer deployment has not frozen or changed identity')
        # Reject sleeping pooled and external connections as well as active SQL.
        # The maintenance transport connection itself is the sole permitted session.
        from mysql_transaction import literal
        excluded='' if conversion_connection[0] is None else ' AND ID<>'+str(conversion_connection[0])
        remaining=cluster.sql('SELECT COUNT(*) FROM information_schema.PROCESSLIST WHERE DB='+literal(database)+' AND ID<>CONNECTION_ID()'+excluded+';').decode().strip()
        if remaining!='0':raise ValueError('Unreviewed target database sessions remain')
        deployment=json.loads(cluster.k('get','deployment',current['deploymentName'],'-o','json'))
        if deployment['spec'].get('replicas')!=0:
            raise ValueError('Application writers have not been stopped')
        sets=json.loads(cluster.k('get','replicasets','-o','json'))['items']
        writer_uids={w['uid'] for w in writers}
        owned={item['metadata']['uid'] for item in sets if any(o.get('uid') in writer_uids for o in item['metadata'].get('ownerReferences',[]))}
        pods=json.loads(cluster.k('get','pods','-o','json'))['items']
        if any(any(o.get('uid') in owned for o in p['metadata'].get('ownerReferences',[])) and p.get('status',{}).get('phase') not in ('Succeeded','Failed') for p in pods):
            raise ValueError('Old application pods have not drained')
        if json.loads(cluster.k('auth','whoami','-o','json'))['status']['userInfo']['username']!=identity:
            raise ValueError('Operational identity changed')
    current_authority()
    current_authority.bind_conversion_connection=bind_conversion_connection
    current_authority.cluster=cluster
    return binding,current_authority


def main():
    import argparse, hashlib, os, stat
    parser=argparse.ArgumentParser();parser.add_argument('--repo',type=Path,required=True);parser.add_argument('--intent',type=Path,required=True);parser.add_argument('--freeze',type=Path,required=True)
    args=parser.parse_args();global ROOT;ROOT=args.repo.resolve()
    for path in (args.intent,args.freeze):
        if path.is_symlink() or not stat.S_ISREG(path.stat().st_mode) or path.stat().st_mode&0o077:raise ValueError('Private regular0600 evidence required')
    intent=json.loads(args.intent.read_text());freeze=json.loads(args.freeze.read_text())
    if hashlib.sha256(args.freeze.read_bytes()).hexdigest()!=intent['writerFreezeSha256']:raise ValueError('Exact reviewed freeze digest required')
    binding,authority=build_workload_authority(intent['database'],freeze,intent)
    def recheck():
        authority()
        c=authority.cluster
        server=c.sql('SELECT @@server_uuid;').decode().strip()
        head=c.sql("SELECT h.epoch,COALESCE(r.digest,'ABSENT') FROM `"+intent['database']+"`.pbac_policy_head h LEFT JOIN `"+intent['database']+"`.pbac_policy_release r ON r.epoch=h.epoch WHERE h.id=1;").decode().strip().split('\t')
        if server!=intent['serverUuid'] or head!=[str(intent['headEpoch']),intent['headDigest']]:raise ValueError('Reviewed server or head fence changed')
        return {k:intent[k] for k in ('environment','database','namespace','deploymentUid','serverUuid','headEpoch','headDigest','writerFreezeSha256','operatorIdentity')}
    print(json.dumps(dict(event='READY',binding=recheck())),flush=True)
    bound=False
    for line in sys.stdin:
        request=json.loads(line)
        if request.get('operation')=='BIND' and not bound:
            authority.bind_conversion_connection(request['connectionId'],request['serverUuid']);bound=True
        elif request.get('operation')!='CHECK' or not bound:raise ValueError('One binding before maintenance recheck required')
        print(json.dumps(dict(event='VERIFIED',binding=recheck())),flush=True)
if __name__=='__main__':
    try:main()
    except Exception:
        print(json.dumps(dict(event='REJECTED',reason='Operational workload fence rejected; no authority granted')),flush=True);sys.exit(1)
