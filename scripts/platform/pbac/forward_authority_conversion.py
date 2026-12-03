#!/usr/bin/env python3
"""Explicit cutover-owner entry point. Never prepares ALLOW from a wildcard.

capture is read-only and stores only approved authorization relationship evidence;
apply performs one locked conversion using an already reviewed finite plan.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
from authority_snapshot import digest
from atomic_conversion import apply, capture, document, strict_json, conversion_review_digest
from mysql_transaction import MysqlTransaction


def write_restricted(path, value):
    target=Path(path).absolute()
    if not target.parent.is_dir() or (target.parent.stat().st_mode & 0o077):
        raise ValueError('Evidence parent must already exist with permissions0700')
    # Exclusive creation avoids overwriting another reviewed artifact or symlink.
    fd=os.open(target,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w') as stream:stream.write(document(value)+'\n')


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    commands=parser.add_subparsers(dest='command',required=True)
    record=commands.add_parser('capture');record.add_argument('--database',required=True);record.add_argument('--output',required=True)
    execute=commands.add_parser('apply');execute.add_argument('--database',required=True);execute.add_argument('--plan',required=True);execute.add_argument('--catalog',required=True);execute.add_argument('--schemas',required=True);execute.add_argument('--receipt',required=True);execute.add_argument('--write-freeze');execute.add_argument('--change-ticket');execute.add_argument('--approval-review')
    args=parser.parse_args()
    if args.command=='capture':
        with MysqlTransaction(args.database) as tx:
            relations,fences=capture(tx)
            from navigation_conversion import capture_navigation
            navigation=capture_navigation(tx)
        write_restricted(args.output,dict(schemaVersion=1,database=args.database,evidenceLevel='LOCKED_AUTHORITY_RELATIONS_AND_SOURCE_FENCES_ONLY',relations=relations,fences=fences,navigation=navigation,navigationSourceSha256=digest(navigation),sourceSha256=digest(relations),fenceSha256=digest(fences)))
        print('Restricted authorization capture saved; no business authorization changed')
    else:
        values=[]
        for filename in (args.plan,args.catalog,args.schemas):
            path=Path(filename)
            if path.is_symlink() or path.stat().st_mode & 0o077:raise ValueError('Reviewed input must be a regular restricted file0600')
            values.append(strict_json(path.read_text()))
        # Validate receipt destination before committing so an invalid path cannot
        # leave the operator without an external acknowledgment artifact.
        receipt=Path(args.receipt).absolute()
        if receipt.exists() or not receipt.parent.is_dir() or receipt.parent.stat().st_mode & 0o077:
            raise ValueError('New receipt under restricted parent required')
        options={}
        if values[0].get('environment')=='standard_cluster':
            if not args.write_freeze or not args.change_ticket or not args.approval_review:
                raise ValueError('Standard conversion requires explicit freeze and change ticket')
            evidence=[]
            for filename in (args.write_freeze,args.change_ticket,args.approval_review):
                path=Path(filename)
                if path.is_symlink() or not path.is_file() or path.stat().st_mode&0o077:
                    raise ValueError('Operational evidence must be regular file0600')
                evidence.append(path.read_bytes())
            if hashlib.sha256(evidence[0]).hexdigest()!=values[0]['writeFreezeSha256']:
                raise ValueError('Approved writer freeze changed')
            for data,field in zip(evidence[1:],('changeTicketSha256','approvalReviewSha256')):
                if hashlib.sha256(data).hexdigest()!=values[0][field]:
                    raise ValueError('Reviewed operational evidence changed')
            freeze,ticket,review=(strict_json(data.decode()) for data in evidence)
            if ticket.get('operatorIdentity')!=values[0]['operatorIdentity']:
                raise ValueError('Plan belongs to another actual operator')
            if review.get('conversionScopeSha256')!=conversion_review_digest(values[0]) or review.get('kind')!='PBAC_AUTHORITY_CONVERSION_APPROVAL' or review.get('approved') is not True or review.get('sourceSha256')!=values[0]['sourceSha256'] or review.get('catalogSha256')!=values[0]['catalogSha256']:
                raise ValueError('Explicit source and actual catalog review required')
            if ticket.get('commandId')!=values[0]['commandId'] or ticket.get('sourceSha256')!=values[0]['sourceSha256'] or ticket.get('approvalReviewSha256')!=values[0]['approvalReviewSha256']:
                raise ValueError('Offline change ticket does not approve this exact conversion')
            from live_cutover_authority import build_authority
            binding,fence=build_authority(args.database,freeze,ticket)
            options=dict(target_binding=binding,authority_recheck=fence)
        result=apply(args.database,*values,**options)
        write_restricted(receipt,result)
        print('Atomic conversion committed; restricted receipt saved')


if __name__=='__main__':main()
