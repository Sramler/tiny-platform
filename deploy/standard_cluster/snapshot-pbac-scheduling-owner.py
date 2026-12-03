#!/usr/bin/env python3
"""Read only finite scheduling definition ownership facts for source conversion.

No parameters, task payloads, credentials or handler secrets are exported.
"""
import argparse
import importlib.util
import json
import os
import uuid
from datetime import datetime, timezone
from pathlib import Path

HERE=Path(__file__).resolve().parent
TABLES=('scheduling_task_type','scheduling_task','scheduling_chain')


def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--database');parser.add_argument('--output-dir',default=str(HERE/'.local/pbac'))
    args=parser.parse_args()
    spec=importlib.util.spec_from_file_location('cluster_access',HERE/'verify-pbac-components.py');cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
    from business_database import resolve_business_database
    binding=resolve_business_database(cluster,args.database);database=binding['database']
    rows=cluster.sql("SELECT table_name,column_name FROM information_schema.columns WHERE table_schema='"+database+"' AND table_name IN('"+"','".join(TABLES)+"') AND column_name IN('id','tenant_id','created_by','revision') ORDER BY table_name,ordinal_position;").decode().splitlines()
    columns={table:set() for table in TABLES}
    for row in rows:
        table,column=row.split('\t');columns[table].add(column)
    relations={}
    for table in TABLES:
        if not {'id','tenant_id','created_by'}<=columns[table]:
            raise ValueError('Actual scheduling definition ownership schema incomplete')
        revision='revision' if 'revision' in columns[table] else 'NULL'
        query="USE `"+database+"`;SELECT HEX(JSON_OBJECT('id',id,'tenant_id',tenant_id,'created_by',created_by,'revision',"+revision+")) FROM `"+table+"` ORDER BY id;"
        relations[table]=[json.loads(bytes.fromhex(row)) for row in cluster.sql(query).decode().splitlines()]
    # Recheck live target so transport and artifact cannot silently diverge.
    current=resolve_business_database(cluster,database)
    if any(current[k]!=binding[k] for k in ('database','deploymentUid','sourceDigest')):
        raise ValueError('Business target changed during ownership capture')
    directory=Path(args.output_dir)
    if not directory.is_dir() or directory.stat().st_mode&0o077:raise ValueError('Existing restricted output parent0700 required')
    path=directory/('scheduling-owner-'+uuid.uuid4().hex+'.json')
    value=dict(schemaVersion=1,environment='standard_cluster',database=database,deploymentBinding=binding,capturedAt=datetime.now(timezone.utc).isoformat(),evidenceLevel='READ_ONLY_DEFINITION_OWNER_FACTS_NO_PAYLOAD',revisionColumnPresent={table:'revision' in columns[table] for table in TABLES},relations=relations)
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w') as stream:json.dump(value,stream,ensure_ascii=False,indent=2);stream.write('\n')
    print(json.dumps(dict(artifact=str(path),database=database,counts={table:len(items) for table,items in relations.items()})))


if __name__=='__main__':main()
