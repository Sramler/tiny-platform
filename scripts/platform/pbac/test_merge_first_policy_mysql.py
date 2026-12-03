"""Owned fullmaster native HUMAN/SELF/5 SERVICE current sources and platform constraints."""
import os,json,uuid,hashlib,tempfile,subprocess,copy
from pathlib import Path
from mysql_transaction import MysqlTransaction,literal
from authority_snapshot import digest
from prepare_first_policy_intent import capture_sources
from first_policy_publication import validate,publish
from merge_first_policy_components import merge

def main():
 db=os.environ['DB_NAME']
 if not db.startswith('tp_pbac_')or len(db)!=40:raise ValueError('Owned schema only')
 root=Path('deploy/standard_cluster/.local/pbac');catalog=json.loads((root/'pbac-operation-catalog-actual-app-20261009-r18.json').read_text());schemas=json.loads((root/'pbac-operation-schemas-actual-app-20261009-r18.json').read_text());resources={x['action']:x['resource']for x in catalog['operations']};parts=[]
 with MysqlTransaction(db) as tx:
  tx.query("INSERT INTO user(username,user_code,enabled) VALUES('OWNED_MERGE_USER','OWNED_MERGE_USER',TRUE)");actor=int(tx.query('SELECT LAST_INSERT_ID()')[0]);tx.query("INSERT INTO role(role_level,tenant_id,code,name,enabled,builtin,risk_level,approval_mode) VALUES('PLATFORM',NULL,'OWNED_MERGE_ROLE','Owned merge',TRUE,FALSE,'NORMAL','NONE')");role=int(tx.query('SELECT LAST_INSERT_ID()')[0]);tx.query(f"INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_at,updated_at) VALUES('USER',{actor},{role},NULL,'PLATFORM',NULL,'ACTIVE',UTC_TIMESTAMP(),UTC_TIMESTAMP()+INTERVAL 1 HOUR,UTC_TIMESTAMP(),UTC_TIMESTAMP())")
  for kind,action in [('HUMAN','platform:user:read'),('SELF','platform:self:profile:read')]:
   pid=int(tx.query('SELECT id FROM permission WHERE tenant_id IS NULL AND permission_code='+literal(action))[0]);tx.query(f'INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES({role},{pid},NULL)');edge=int(tx.query('SELECT LAST_INSERT_ID()')[0]);condition={'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':str(actor)}}
   if kind=='SELF':condition={'kind':'all','conditions':[condition,{'kind':'same','left':{'namespace':'SUBJECT','name':'id'},'right':{'namespace':'RESOURCE','name':'userId'}}]}
   tx.query('INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES('+str(edge)+','+literal(json.dumps(condition))+',1)');parts.append((kind,action,condition,edge,[str(actor)]))
  for name in ('scheduling-worker','camunda-engine','export-worker','numbering-publication-worker','demo-generator'):
   action='platform:scheduling:task:execute';condition={'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':'workload:'+name}}
   tx.query('INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('+literal('owned-merge-'+name)+",SHA2('owned-only-finite-workload-material-32',256),TRUE,1,UTC_TIMESTAMP(6)+INTERVAL 1 HOUR)")
   # Five independent owned registrations; not a production workload-action provisioning proposal.
   principal='owned-merge-'+name;condition['expected']['value']='workload:'+principal
   tx.query('INSERT INTO pbac_workload_grant(principal_id,scope_type,scope_id,action,resource_type,condition_document,starts_at,ends_at,revision) VALUES('+literal(principal)+",'PLATFORM',NULL,"+literal(action)+','+literal(resources[action])+','+literal(json.dumps(condition))+',UTC_TIMESTAMP(6)-INTERVAL 1 MINUTE,UTC_TIMESTAMP(6)+INTERVAL 1 HOUR,1)');edge=int(tx.query('SELECT LAST_INSERT_ID()')[0]);parts.append(('SERVICE',action,condition,edge,['workload:'+principal]))
  server=tx.query('SELECT @@server_uuid')[0];tx.commit()
 sources=capture_sources(db,dict(database=db,serverUuid=server,namespace='owned',deploymentUid='owned'));components=[]
 for group in ('HUMAN','SELF','SERVICE'):
  policies=[];caps=[]
  for ordinal,(kind,action,condition,edge,subjects)in enumerate(parts):
   if kind!=group:continue
   pid='owned-merge-'+str(ordinal);policies.append(dict(id=pid,scope={'kind':'PLATFORM','id':'platform'},action=action,resourceType=resources[action],effect='ALLOW',condition=condition,obligations=[]));caps.append(dict(policyId=pid,sourceKind='WORKLOAD'if kind=='SERVICE'else'USER',sourceRelationIds=[edge],finiteSubjectIds=subjects,semanticReviewSha256='a'*64))
  components.append(dict(kind=group+'_FIRST_POLICY_FINITE_COMPONENT',candidate={'schemaVersion':1,'release':{'epoch':1,'policies':policies,'platformConstraints':[]}},reviewedCapabilities=caps,**{k:sources[k]for k in ('sourceSha256','sourceFenceSha256','workloadSourceSha256')}))
 constraints={'platformConstraints':[{'id':'owned-merge-prohibition','action':'platform:user:read','resourceType':resources['platform:user:read'],'condition':{'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':'999999999'}}}]}
 review=dict(kind='PBAC_FIRST_POLICY_COMPONENT_MERGE_REVIEW',approved=True,componentSha256=[digest(x)for x in components],platformConstraintSha256=digest(constraints),platformConstraintEvidenceSha256='b'*64,**{k:sources[k]for k in ('sourceSha256','sourceFenceSha256','workloadSourceSha256')});result=merge(components,constraints,review,sources,catalog,schemas);candidate=result['candidate'];raw=json.dumps(candidate,separators=(',',':')).encode()
 intent=dict(schemaVersion=1,commandId=str(uuid.uuid4()),operatorIdentity='owned-merge-offline-operator',environment='owned-mysql',database=db,namespace='owned',deploymentUid='owned',sourceSha256=sources['sourceSha256'],sourceFenceSha256=sources['sourceFenceSha256'],workloadSourceSha256=sources['workloadSourceSha256'],catalogSha256=digest(catalog),schemaSha256=digest(schemas),writeFreezeSha256='c'*64,changeTicketSha256='d'*64,platformConstraintsSha256=digest(candidate['release']['platformConstraints']),candidateSha256=hashlib.sha256(raw).hexdigest(),approvalReviewSha256=digest(review),runtimeValidationSha256='e'*64,reviewedCapabilities=result['reviewedCapabilities'])
 validate(intent,raw,catalog,schemas,sources['relations'],sources['workloads'])
 def reject_native(bad,badintent):
  try:validate(badintent,json.dumps(bad,separators=(',',':')).encode(),catalog,schemas,sources['relations'],sources['workloads'])
  except ValueError:return
  raise AssertionError('Native source scope/subject mismatch accepted')
 bad=copy.deepcopy(candidate);bad['release']['policies'][0]['scope']={'kind':'TENANT','id':'88888888'};badintent={**intent,'candidateSha256':hashlib.sha256(json.dumps(bad,separators=(',',':')).encode()).hexdigest()};reject_native(bad,badintent)
 bad=copy.deepcopy(candidate);bad['release']['policies'][0]['condition']={'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':'77777777'}};badintent={**intent,'candidateSha256':hashlib.sha256(json.dumps(bad,separators=(',',':')).encode()).hexdigest(),'reviewedCapabilities':copy.deepcopy(intent['reviewedCapabilities'])};badintent['reviewedCapabilities'][0]['finiteSubjectIds']=['77777777'];reject_native(bad,badintent)
 with tempfile.NamedTemporaryFile()as f:
  f.write(raw);f.flush();subprocess.run(['java','-cp',os.environ['PBAC_MERGE_CODEC_CP'],'ValidateFirstPolicyDocument',f.name],check=True)
 publish(db,intent,raw,catalog,schemas,dict(database=db,namespace='owned',deploymentUid='owned'))
 print('Owned finite HUMAN+SELF+5 SERVICE merge PASS: actual current native sources, official codec, explicit platform constraint, head0-to1 publication; no live provision')
if __name__=='__main__':main()
