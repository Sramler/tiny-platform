#!/usr/bin/env python3
"""Read-only target/operator inventory and non-approved maintenance templates."""
import argparse,importlib.util,json,os,uuid,hashlib
from urllib.parse import urlparse,parse_qs
from zoneinfo import ZoneInfo
from pathlib import Path
from datetime import datetime,timezone,timedelta
ROOT=Path(__file__).resolve().parents[3]
def write(path,value):
 fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
 with os.fdopen(fd,'w')as f:json.dump(value,f,indent=2);f.write('\n')
def main():
 p=argparse.ArgumentParser();p.add_argument('--output',type=Path,required=True);p.add_argument('--local-port',type=int,default=13306);p.add_argument('--runtime-stored-time-zone',required=True);a=p.parse_args()
 zone=ZoneInfo(a.runtime_stored_time_zone).key
 if a.output.exists()or a.output.parent.is_symlink()or a.output.parent.stat().st_mode&0o077 or not 1024<=a.local_port<=65535:raise ValueError('New private output and explicit loopback port required')
 spec=importlib.util.spec_from_file_location('pbac_window_cluster',ROOT/'deploy/standard_cluster/verify-pbac-components.py');cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
 import sys;sys.path.insert(0,str(ROOT/'deploy/standard_cluster'));from business_database import resolve_business_database
 binding=resolve_business_database(cluster,'tiny_web');binding['serverUuid']=cluster.sql('SELECT @@server_uuid;').decode().strip();operator=json.loads(cluster.k('auth','whoami','-o','json'))['status']['userInfo']['username'];writers=[]
 deployment=json.loads(cluster.k('get','deployment',binding['deploymentName'],'-o','json'))
 app=next(x for x in deployment['spec']['template']['spec']['containers']if x['name']=='app')
 url=next(x['value']for x in app['env']if x['name']=='SPRING_DATASOURCE_URL')
 query=parse_qs(urlparse(url.removeprefix('jdbc:')).query)
 if query.get('serverTimezone',query.get('connectionTimeZone',[]))!=[zone]:raise ValueError('Explicit reviewed runtime timezone must match actual datasource timezone')
 for name in (binding['deploymentName'],'mysql-business-example-ssh'):
  d=json.loads(cluster.k('get','deployment',name,'-o','json'));writers.append({'name':name,'uid':d['metadata']['uid'],'observedReplicas':d['spec'].get('replicas',1)})
 a.output.mkdir(mode=0o700);write(a.output/'target-binding.json',binding)
 common=dict(environment='standard_cluster',database='tiny_web',namespace=binding['namespace'],deploymentUid=binding['deploymentUid'],serverUuid=binding['serverUuid'],operatorIdentity=operator,runtimeStoredTimeZone=zone)
 freeze=dict(kind='PBAC_WRITERS_FROZEN',writersDrained=False,**{k:common[k]for k in ('database','namespace','deploymentUid')},writerDeployments=[{k:w[k]for k in ('name','uid')}for w in writers],databaseSessionDrain='NOT_YET_CONFIRMED',validUntil=None,preparedAt=datetime.now(timezone.utc).isoformat(),observedWriters=writers)
 write(a.output/'writer-freeze.template.json',freeze)
 for kind in ('PBAC_FORWARD_DDL_CHANGE_TICKET','PBAC_SESSION_CUTOVER_CHANGE_TICKET','PBAC_AUTHORITY_CONVERSION_CHANGE_TICKET','PBAC_HUMAN_SELF_ENTITLEMENT_CHANGE_TICKET','PBAC_FIRST_RELEASE_CHANGE_TICKET','PBAC_HUMAN_POLICY_GOVERNANCE_CHANGE_TICKET','PBAC_HUMAN_POLICY_GOVERNANCE_LIFECYCLE_CHANGE_TICKET','PBAC_WORKLOAD_REGISTRATION_CHANGE_TICKET','PBAC_WORKLOAD_GOVERNANCE_CHANGE_TICKET'):
  write(a.output/(kind.lower()+'.template.json'),dict(kind=kind,approved=False,commandId=str(uuid.uuid4()),**common,writerFreezeSha256=None,reviewRequired=True))
 portforward=cluster.KUBE+['port-forward','--address','127.0.0.1','pod/mysql-0',str(a.local_port)+':3306']
 lifecycle=dict(kind='READ_ONLY_MAINTENANCE_WINDOW_PREPARATION',targetBinding=binding,portForwardArgv=portforward,transportTemplate={'jdbcUrl':'jdbc:mysql://127.0.0.1:'+str(a.local_port)+'/tiny_web?serverTimezone='+zone+'&useSSL=false&allowPublicKeyRetrieval=true','username':'root','storedTimeZone':zone,'password':'REQUIRED_FROM_RESTRICTED_LOCAL_TRANSPORT_NOT_SHELL_ARGUMENT'},transportCredentialRule='Only explicitly reviewed pod root secret in-memory capture to new0600 transport; never argv/stdout/log; not captured by this preparer',steps=['Root alone records approved freeze and finite UTC deadline after both Deployment UID replicas=0 and owned pods drained','Confirm information_schema.PROCESSLIST no other tiny_web sessions; bind exact sole maintenance connection','Start loopback port-forward as owned child process, record PID; do not use --address=0.0.0.0','Verify SELECT DATABASE(),@@server_uuid on local transport against target-binding before any maintenance tool','Root backup encryption/recovery stream verification and reviewed backup SHA before independent SpringLiquibase','After all committed receipts and real policy/source/session checks, root reviews restored image/config and resumes saved replica counts','Always stop only owned port-forward PID; remove ephemeral transport after tasks; preserve encrypted backup+key separately0600 and audit receipts'],failureRecovery='Do not automatically resume writers or rollback DDL; reconcile database changelog and exact immutable command receipts. Restore only under separately reviewed recovery plan; encrypted dump stream check is not executed SQL restore.',businessWritesExecuted=False,writerStopped=False,credentialCaptured=False)
 write(a.output/'maintenance-lifecycle.json',lifecycle);print('Read-only maintenance templates saved; not approved, no writer/DDL/grant/session changes')
if __name__=='__main__':main()
