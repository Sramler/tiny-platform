#!/usr/bin/env python3
"""Capture post-cutover sources and prepare a reviewed intent; never generate ALLOW/publish."""
import argparse,json,hashlib,re,uuid
from pathlib import Path
from atomic_conversion import capture,strict_json
from authority_snapshot import digest
from first_policy_publication import capture_workloads,validate
from forward_authority_conversion import write_restricted
from mysql_transaction import MysqlTransaction

def private(path):
    p=Path(path)
    if p.is_symlink() or not p.is_file() or p.stat().st_mode&0o077:raise ValueError('Restricted regular input0600 required')
    return p.read_bytes()

def rebind_capabilities(review,candidate,sources):
    policies={p['id']:p for p in candidate['release']['policies'] if p['effect']=='ALLOW'}
    if set(review)!={'capabilities'}:raise ValueError('Explicit finite capabilities only')
    output=[];seen=set()
    for item in review['capabilities']:
        common={'policyId','sourceKind','sourceRelationIds','finiteSubjectIds','semanticReviewSha256'}
        converted=item.get('sourceKind')=='USER_CONVERTED'
        if set(item)!=(common|{'conversionCommandId'} if converted else common):raise ValueError('Strict reviewed capability shape required')
        pid=item['policyId']
        if pid not in policies or pid in seen:raise ValueError('Every capability belongs to one existing ALLOW policy')
        seen.add(pid);policy=policies[pid]
        ids=item['sourceRelationIds']
        if not ids or any(type(x)is not int or x<=0 for x in ids) or len(set(ids))!=len(ids):raise ValueError('Explicit canonical source IDs required')
        proof={k:item[k] for k in common}
        if converted:
            command=item['conversionCommandId']
            if str(uuid.UUID(command))!=command:raise ValueError('Canonical committed conversion UUID required')
            receipts=[r for r in sources['conversionReceipts'] if r['command_id']==command]
            if len(receipts)!=1 or receipts[0]['database_name']!=sources['database']:raise ValueError('Exact committed415 receipt in current database required')
            scope=policy['scope'];owner=0 if scope['kind']=='PLATFORM' else int(scope['id']);resolved=set()
            for old in ids:
                matches=[r for r in sources['lineage'] if r['command_id']==command and r['source_relation_id']==old and r['target_action']==policy['action'] and r['scope_owner_id']==owner]
                if not matches:raise ValueError('Reviewed original source has no exact current action/scope lineage')
                for lineage in matches:
                    native_id=lineage['target_role_permission_id']
                    native=[e for e in sources['relations']['role_permission'] if e['id']==native_id]
                    generation=[g for g in sources['fences']['generations'] if g['source_kind']=='ROLE_PERMISSION' and g['source_id']==native_id]
                    condition=[c for c in sources['fences']['conditions'] if c['role_permission_id']==native_id]
                    if len(native)!=1 or len(generation)!=1 or generation[0]['generation']!=lineage['target_generation'] or len(condition)!=1 or digest(strict_json(condition[0]['condition_document']))!=lineage['condition_sha256']:
                        raise ValueError('Converted source revoked/regranted or condition changed; explicit current-source review required')
                resolved.update(r['target_role_permission_id'] for r in matches)
            proof['sourceRelationIds']=sorted(resolved);proof['sourceKind']='USER'
        elif item['sourceKind']=='USER_CURRENT':proof['sourceKind']='USER'
        elif item['sourceKind']=='WORKLOAD_CURRENT':proof['sourceKind']='WORKLOAD'
        else:raise ValueError('No implicit old/current ID interpretation')
        output.append(proof)
    if seen!=set(policies):raise ValueError('No missing or unconsumed ALLOW review')
    return output

def capture_sources(database,binding):
    if binding.get('database')!=database:raise ValueError('Explicit exact target database binding required')
    with MysqlTransaction(database) as tx:
        if tx.query('SELECT @@server_uuid')!=[binding['serverUuid']]:raise ValueError('Actual source capture server differs')
        if tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1 FOR SHARE')!=['0'] or tx.query('SELECT COUNT(*) FROM pbac_policy_release')!=['0']:raise ValueError('Preparation only at empty first head0')
        relations,fences=capture(tx);workloads=capture_workloads(tx)
        def rows(table,columns,order):
            expr=','.join("'%s',`%s`"%(c,c) for c in columns)
            return [json.loads(bytes.fromhex(r)) for r in tx.query('SELECT HEX(JSON_OBJECT('+expr+')) FROM '+table+' ORDER BY '+order+' FOR SHARE')]
        lineage=rows('pbac_conversion_grant_lineage',('command_id','source_relation_id','target_role_permission_id','target_action','scope_owner_id','target_generation','condition_sha256'),'command_id,source_relation_id,target_role_permission_id')
        receipts=rows('pbac_conversion_batch_receipt',('command_id','database_name','plan_sha256'),'command_id')
    return dict(kind='POST_CONVERSION_REGISTERED_WORKLOAD_FIRST_POLICY_SOURCES',database=database,binding=binding,relations=relations,fences=fences,workloads=workloads,lineage=lineage,conversionReceipts=receipts,sourceSha256=digest(relations),sourceFenceSha256=digest(fences),workloadSourceSha256=digest(workloads))

def main():
    p=argparse.ArgumentParser(description=__doc__);sub=p.add_subparsers(dest='command',required=True)
    c=sub.add_parser('capture');c.add_argument('--database',required=True);c.add_argument('--binding',required=True);c.add_argument('--output',required=True)
    b=sub.add_parser('prepare')
    for key in ('sources','capability-review','candidate','catalog','schemas','change-ticket','approval-review','runtime-validation','write-freeze','output'):b.add_argument('--'+key,required=True)
    args=p.parse_args()
    if args.command=='capture':write_restricted(args.output,capture_sources(args.database,strict_json(private(args.binding).decode())))
    else:
        sources=strict_json(private(args.sources).decode());candidate_bytes=private(args.candidate);candidate=strict_json(candidate_bytes.decode());catalog=strict_json(private(args.catalog).decode());schemas=strict_json(private(args.schemas).decode());ticket_bytes=private(args.change_ticket);ticket=strict_json(ticket_bytes.decode());binding=sources['binding']
        if sources.get('kind')!='POST_CONVERSION_REGISTERED_WORKLOAD_FIRST_POLICY_SOURCES':raise ValueError('Explicit post415/postregistration capture required')
        for key,data in (('sourceSha256',sources['relations']),('sourceFenceSha256',sources['fences']),('workloadSourceSha256',sources['workloads'])):
            if sources[key]!=digest(data):raise ValueError('Prepared source content digest changed')
        if ticket.get('kind')!='PBAC_FIRST_RELEASE_CHANGE_TICKET' or ticket.get('approved')is not True or not ticket.get('operatorIdentity') or any(ticket.get(k)!=binding[k] for k in ('database','namespace','deploymentUid')):raise ValueError('Explicit first-release operator ticket required')
        capabilities=rebind_capabilities(strict_json(private(args.capability_review).decode()),candidate,sources)
        intent=dict(schemaVersion=1,commandId=ticket['commandId'],operatorIdentity=ticket['operatorIdentity'],environment='standard_cluster',database=binding['database'],namespace=binding['namespace'],deploymentUid=binding['deploymentUid'],sourceSha256=sources['sourceSha256'],sourceFenceSha256=sources['sourceFenceSha256'],workloadSourceSha256=sources['workloadSourceSha256'],catalogSha256=digest(catalog),schemaSha256=digest(schemas),writeFreezeSha256=hashlib.sha256(private(args.write_freeze)).hexdigest(),changeTicketSha256=hashlib.sha256(ticket_bytes).hexdigest(),platformConstraintsSha256=digest(candidate['release']['platformConstraints']),candidateSha256=hashlib.sha256(candidate_bytes).hexdigest(),approvalReviewSha256=hashlib.sha256(private(args.approval_review)).hexdigest(),runtimeValidationSha256=hashlib.sha256(private(args.runtime_validation)).hexdigest(),reviewedCapabilities=capabilities)
        validate(intent,candidate_bytes,catalog,schemas,sources['relations'],sources['workloads'])
        write_restricted(args.output,intent)
    print('Restricted first-policy preparation saved; no policy/grant/actor created')
if __name__=='__main__':main()
