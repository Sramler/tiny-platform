#!/usr/bin/env python3
"""Capture only lifecycle/governance metadata, never business payloads or credentials.

Presence of a delegation reference is not proof of current authorization. This
snapshot is reviewed stop input and must be locked again during maintenance.
"""
import argparse,importlib.util,json,os,sys
from pathlib import Path
from datetime import datetime,timezone
from uuid import uuid4
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
from restricted_evidence import open_evidence_directory,write_evidence
from authority_snapshot import digest
FIELDS={
 'scheduling_chain_run':('id','tenant_id','chain_id','chain_version_id','status','trigger_type','triggered_by','start_time','end_time','lock_version','parent_instance_id','authorization_delegation_id','authorization_subject_id','authorization_scope_type','authorization_scope_id','input_sha256'),
 'scheduling_task_instance':('id','tenant_id','chain_run_id','chain_id','chain_version_id','task_id','status','trigger_type','created_at','updated_at','execution_active','cover_requested','child_run_id','attempt_no','authorization_delegation_id','authorization_subject_id','authorization_scope_type','authorization_scope_id','input_sha256'),
 'numbering_outbox_event':('id','tenant_id','status','created_at','updated_at','authorization_delegation_id','authorization_subject_id','authorization_scope_type','authorization_scope_id','input_sha256'),
 'QRTZ_TRIGGERS':('SCHED_NAME','TRIGGER_NAME','TRIGGER_GROUP','JOB_NAME','JOB_GROUP','TRIGGER_STATE','START_TIME','PREV_FIRE_TIME','NEXT_FIRE_TIME'),
 'QRTZ_JOB_DETAILS':('SCHED_NAME','JOB_NAME','JOB_GROUP','JOB_CLASS_NAME','IS_DURABLE','IS_NONCONCURRENT','IS_UPDATE_DATA','REQUESTS_RECOVERY')}
def main():
 p=argparse.ArgumentParser(description=__doc__);p.add_argument('--database');p.add_argument('--output',type=Path,default=ROOT/'deploy/standard_cluster/.local/pbac'/('runtime-governance-'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')+'-'+uuid4().hex+'.json'));a=p.parse_args()
 if a.output.exists() or a.output.is_symlink():raise ValueError('New restricted output required')
 fd=open_evidence_directory(a.output.parent);os.close(fd)
 spec=importlib.util.spec_from_file_location('cluster_access',Path(__file__).with_name('verify-pbac-components.py'));cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
 from business_database import resolve_business_database
 binding=resolve_business_database(cluster,a.database);db=binding['database']
 names=cluster.sql("SELECT TABLE_NAME,COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='"+db+"' ORDER BY TABLE_NAME,ORDINAL_POSITION").decode().splitlines();columns={}; actual_tables={}; canonical_tables={table.casefold():table for table in FIELDS}
 for line in names:
  table,column=line.split('\t');canonical=canonical_tables.get(table.casefold())
  if canonical is not None:
   previous=actual_tables.setdefault(canonical,table)
   if previous!=table:raise ValueError('Ambiguous governance table casing')
   columns.setdefault(canonical,set()).add(column.casefold())
 sql=["USE `"+db+"`; SET TRANSACTION READ ONLY; START TRANSACTION WITH CONSISTENT SNAPSHOT"]
 selected={}
 for table,allowed in FIELDS.items():
  if table not in columns:continue
  available=[c for c in allowed if c.casefold() in columns[table]]
  if not available:raise ValueError('Governance table has no recognized metadata')
  selected[table]=available
  pairs=','.join("'%s',`%s`"%(c,c) for c in available)
  sql.append("SELECT '"+table+"',HEX(JSON_OBJECT("+pairs+")) FROM `"+actual_tables[table]+"` ORDER BY "+','.join('`'+c+'`' for c in available[:1]))
 sql.append('COMMIT');rows={t:[] for t in selected}
 for line in cluster.sql(';\n'.join(sql)+';').decode().splitlines():
  table,wire=line.split('\t',1)
  if table not in rows:raise ValueError('Unexpected governance table')
  value=json.loads(bytes.fromhex(wire))
  if set(value)!=set(selected[table]):raise ValueError('Governance field drift')
  rows[table].append(value)
 evidence=dict(schemaVersion=1,database=db,deploymentBinding=binding,columns=selected,rows=rows,payloadBodiesExported=False,delegationProofsExported=False,delegationCurrentAuthorizationVerified=False,recaptureUnderMaintenanceLocksRequired=True)
 evidence['metadataSha256']=digest(rows);write_evidence(a.output,evidence)
 print('Restricted runtime lifecycle metadata captured; '+str(sum(map(len,rows.values())))+' rows; no payload bodies or credentials')
if __name__=='__main__':main()
