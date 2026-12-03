#!/usr/bin/env python3
"""Read-only active policy evidence. Never publishes, seeds, or changes grants."""
import argparse,hashlib,importlib.util,json,os,sys
from pathlib import Path
from datetime import datetime,timezone
from uuid import uuid4
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
from restricted_evidence import open_evidence_directory,write_evidence

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--database');args=parser.parse_args()
    dest=ROOT/'deploy/standard_cluster/.local/pbac'/('active-policy-'+uuid4().hex+'.json')
    os.close(open_evidence_directory(dest.parent))
    spec=importlib.util.spec_from_file_location('cluster_access',Path(__file__).with_name('verify-pbac-components.py'));cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
    from business_database import resolve_business_database
    binding=resolve_business_database(cluster,args.database);database=binding['database']
    rows=cluster.sql("USE `"+database+"`; SET TRANSACTION READ ONLY; START TRANSACTION WITH CONSISTENT SNAPSHOT; SELECT h.epoch,IFNULL(HEX(r.document),''),IFNULL(r.digest,'') FROM pbac_policy_head h LEFT JOIN pbac_policy_release r ON r.epoch=h.epoch WHERE h.id=1; COMMIT;").decode().splitlines()
    if len(rows)!=1:raise ValueError('Unique active policy head required')
    epoch,encoded,stored=rows[0].split('\t');raw=bytes.fromhex(encoded) if encoded else b''
    if len(raw)>1048576:raise ValueError('Policy document budget exceeded')
    actual=hashlib.sha256(raw).hexdigest() if raw else None
    if raw and actual!=stored:raise ValueError('Active policy digest mismatch')
    doc=json.loads(raw) if raw else None
    release=doc['release'] if doc else {'policies':[],'platformConstraints':[]}
    artifact={'schemaVersion':1,'environment':'standard_cluster','database':database,'deploymentBinding':binding,'capturedAt':datetime.now(timezone.utc).isoformat(),'epoch':int(epoch),'documentSha256':actual,'document':doc,'policyCount':len(release['policies']),'constraintCount':len(release['platformConstraints']),'cutoverReady':False}
    write_evidence(dest,artifact)
    print(json.dumps({'output':str(dest),'epoch':int(epoch),'documentSha256':actual,'policyCount':artifact['policyCount'],'constraintCount':artifact['constraintCount'],'cutoverReady':False}))

if __name__=='__main__':main()
