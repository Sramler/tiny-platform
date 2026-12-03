#!/usr/bin/env python3
"""Preliminary one-time owner PIP evidence; final conversion locks and checks it again."""
import argparse,importlib.util,json,os,sys,uuid
from pathlib import Path
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parents[1]/'scripts/platform/pbac'))
from definition_ownership_fence import capture
from authority_snapshot import digest


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--authority',required=True);parser.add_argument('--output-dir',default=str(HERE/'.local/pbac'));args=parser.parse_args()
    source=Path(args.authority)
    if source.is_symlink() or not source.is_file() or source.stat().st_mode&0o077:raise ValueError('Restricted actual authority snapshot required')
    authority=json.loads(source.read_text())
    spec=importlib.util.spec_from_file_location('cluster_access',HERE/'verify-pbac-components.py');cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
    from business_database import resolve_business_database
    binding=resolve_business_database(cluster,authority['database'])
    if any(authority['deploymentBinding'][k]!=binding[k] for k in ('database','deploymentUid','sourceDigest')):raise ValueError('Authority source belongs to another live deployment')
    subjects=sorted({a['principal_id'] for a in authority['relations']['role_assignment'] if a['principal_type']=='USER'})
    class ReadOnlyTransport:
        def query(self,sql):return cluster.sql('USE `'+binding['database']+'`;'+sql+';').decode().splitlines()
    evidence=capture(ReadOnlyTransport(),subjects)
    current=resolve_business_database(cluster,binding['database'])
    if any(current[k]!=binding[k] for k in ('database','deploymentUid','sourceDigest')):raise ValueError('Business target drift during read capture')
    parent=Path(args.output_dir)
    if not parent.is_dir() or parent.stat().st_mode&0o077:raise ValueError('Existing parent0700 required')
    out=parent/('definition-ownership-'+uuid.uuid4().hex+'.json')
    value=dict(schemaVersion=1,environment='standard_cluster',database=binding['database'],deploymentBinding=binding,sourceAuthoritySha256=authority['sourceSha256'],evidenceLevel='PRELIMINARY_READ_ONLY_PIP_FINAL_TRANSACTION_REVALIDATION_REQUIRED',ownershipFence=dict(sourceSha256=digest(evidence),snapshot=evidence))
    fd=os.open(out,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w') as stream:json.dump(value,stream,ensure_ascii=False,indent=2);stream.write('\n')
    print(json.dumps(dict(artifact=str(out),database=binding['database'],subjectCount=len(subjects),definitionCounts={t:len(r) for t,r in evidence['relations'].items()})))


if __name__=='__main__':main()
