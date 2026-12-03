#!/usr/bin/env python3
"""Explicit maintenance entry point for one reviewed initial policy. No policy generation."""
import argparse,subprocess,hashlib
from pathlib import Path
from datetime import datetime,timezone
from atomic_conversion import strict_json
from first_policy_publication import publish
from forward_authority_conversion import write_restricted
ROOT=Path(__file__).resolve().parents[3]

def read(path):
    value=Path(path)
    if value.is_symlink() or not value.is_file() or value.stat().st_mode&0o077:raise ValueError('Reviewed regular file0600 required')
    return value.read_bytes()

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    for name in ('intent','candidate','catalog','schemas','change-ticket','approval-review','runtime-validation','write-freeze','runtime-classpath','runtime-manifest','java','receipt'):parser.add_argument('--'+name,required=True)
    args=parser.parse_args();intent=strict_json(read(args.intent).decode());candidate=read(args.candidate);catalog=strict_json(read(args.catalog).decode());schemas=strict_json(read(args.schemas).decode())
    for option,field in [('change_ticket','changeTicketSha256'),('approval_review','approvalReviewSha256'),('runtime_validation','runtimeValidationSha256'),('write_freeze','writeFreezeSha256')]:
        if hashlib.sha256(read(getattr(args,option))).hexdigest()!=intent[field]:raise ValueError('Governance artifact digest changed')
    freeze=strict_json(read(args.write_freeze).decode());review=strict_json(read(args.approval_review).decode());ticket=strict_json(read(args.change_ticket).decode())
    if freeze.get('kind')!='PBAC_WRITERS_FROZEN' or freeze.get('writersDrained') is not True or datetime.fromisoformat(freeze['validUntil'].replace('Z','+00:00'))<=datetime.now(timezone.utc):raise ValueError('Current explicit drain/freeze evidence required')
    if review.get('kind')!='PBAC_FIRST_RELEASE_APPROVAL' or review.get('approved') is not True or review.get('candidateSha256')!=intent['candidateSha256'] or ticket.get('kind')!='PBAC_FIRST_RELEASE_CHANGE_TICKET':raise ValueError('Explicit first-release approval/change ticket required')
    from live_cutover_authority import build_authority
    if intent['environment']!='standard_cluster':raise ValueError('Explicit standard_cluster operational intent required')
    binding,authority_fence=build_authority(intent['database'],freeze,ticket,
        ticket_kind='PBAC_FIRST_RELEASE_CHANGE_TICKET')
    if intent['operatorIdentity']!=ticket['operatorIdentity']:
        raise ValueError('Actual cluster operator differs from approved publication intent')
    if any(review.get(k)!=binding[k] for k in ('database','namespace','deploymentUid')):
        raise ValueError('Publication approval belongs to another business target')
    from first_policy_runtime_integrity import verify_runtime
    runtime_validation=strict_json(read(args.runtime_validation).decode())
    cp,java=verify_runtime(args.runtime_manifest,args.runtime_classpath,runtime_validation,args.java)
    result=subprocess.run([java,'-cp',cp,'ValidateFirstPolicyDocument',str(Path(args.candidate).absolute())],capture_output=True)
    if result.returncode:raise ValueError('Official native policy codec rejected candidate')
    receipt=Path(args.receipt).absolute()
    if receipt.exists() or not receipt.parent.is_dir() or receipt.parent.stat().st_mode&0o077:raise ValueError('New receipt under0700 required')
    result=publish(intent['database'],intent,candidate,catalog,schemas,binding,authority_fence)
    write_restricted(receipt,result);print('Governed initial policy committed; no runtime grant created; restricted receipt saved')

if __name__=='__main__':main()
