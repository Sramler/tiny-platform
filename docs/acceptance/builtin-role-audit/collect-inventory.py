#!/usr/bin/env python3
# Read-only local tiny_web evidence collection. Credentials are environment-only and never printed.
import subprocess,os,json,hashlib,csv,collections,pathlib,argparse
parser=argparse.ArgumentParser();parser.add_argument('--output-dir',type=pathlib.Path,default=pathlib.Path(__file__).resolve().parent);out=parser.parse_args().output_dir;out.mkdir(parents=True,exist_ok=True)
env=os.environ.copy();env['MYSQL_PWD']=env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD') or env.get('MYSQL_PASSWORD','')
def query(sql):
 p=subprocess.run(['mysql','-h127.0.0.1','-u',env.get('DB_USER','root'),'--default-character-set=utf8mb4','--batch','--raw','--skip-column-names','tiny_web','-e',sql],env=env,text=True,capture_output=True,check=True)
 return [json.loads(x) for x in p.stdout.splitlines() if x]
def rows(table,alias,where,cols):
 return query('SELECT JSON_OBJECT('+','.join("'%s',%s.%s"%(c,alias,c) for c in cols)+') FROM '+table+' '+alias+' WHERE '+where)
roles=rows('role','r','builtin=TRUE',['id','tenant_id','role_level','code','name','description','enabled','builtin','risk_level','approval_mode'])
ids=','.join(str(r['id']) for r in roles)
assignments=rows('role_assignment','a',f'role_id IN ({ids})',['id','principal_type','principal_id','role_id','tenant_id','scope_type','scope_id','status','start_time','end_time'])
inheritance=rows('role_hierarchy','h',f'parent_role_id IN ({ids}) OR child_role_id IN ({ids})',['id','tenant_id','parent_role_id','child_role_id'])
bindings=query("""SELECT JSON_OBJECT('id',rp.id,'role_id',rp.role_id,'tenant_id',rp.tenant_id,'permission_id',p.id,'action',p.permission_code,'permission_name',p.permission_name,'permission_enabled',p.enabled,'permission_tenant',p.tenant_id,'resource_type',o.resource_type,'condition',c.condition_document,'condition_revision',c.revision,'binding_generation',b.generation,'condition_generation',g.generation,'source',IF(a.receipt_id IS NULL,NULL,JSON_OBJECT('receipt_id',a.receipt_id,'role_permission_id',a.role_permission_id,'binding_generation',a.binding_generation,'condition_generation',a.condition_generation,'condition_revision',a.condition_revision,'condition_sha256',a.condition_sha256,'scope_kind',a.scope_kind,'scope_id',a.scope_id,'action',a.action,'resource_type',a.resource_type,'authorization_document',a.authorization_document,'authorization_sha256',a.authorization_sha256,'activated_epoch',a.activated_epoch,'provenance_kind',a.provenance_kind,'provenance_id',a.provenance_id)),'receipt',IF(t.receipt_id IS NULL,NULL,JSON_OBJECT('receipt_id',t.receipt_id,'role_permission_id',t.role_permission_id,'binding_generation',t.binding_generation,'condition_generation',t.condition_generation,'condition_revision',t.condition_revision,'condition_sha256',t.condition_sha256,'scope_kind',t.scope_kind,'scope_id',t.scope_id,'action',t.action,'resource_type',t.resource_type,'authorization_document',t.authorization_document,'authorization_sha256',t.authorization_sha256,'activated_epoch',t.activated_epoch,'provenance_kind',t.provenance_kind,'provenance_id',t.provenance_id))) FROM role_permission rp JOIN role r ON r.id=rp.role_id JOIN permission p ON p.id=rp.permission_id LEFT JOIN operation_definition o ON BINARY o.action=BINARY p.permission_code LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id LEFT JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=rp.id LEFT JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=rp.id LEFT JOIN pbac_source_authorization a ON a.role_permission_id=rp.id LEFT JOIN pbac_source_authorization_receipt t ON t.receipt_id=a.receipt_id WHERE r.builtin=TRUE ORDER BY rp.role_id,rp.id""")
execution=rows('operation_execution_binding','e','1=1',['execution_point','action'])
nav=query(f"SELECT JSON_OBJECT('role_id',role_id,'carrier_type',carrier_type,'carrier_id',carrier_id) FROM role_navigation_grant WHERE role_id IN ({ids}) ORDER BY role_id,carrier_type,carrier_id")
meta=query("SELECT JSON_OBJECT('database',DATABASE(),'server_uuid',@@server_uuid,'snapshot_at',NOW())")[0]
byrole={r['id']:r for r in roles};actions={e['action'] for e in execution}
for b in bindings:
 problems=[];a=b['source'];r=byrole[b['role_id']]
 if not b['permission_enabled']:problems.append('PERMISSION_DISABLED')
 if b['action'] not in actions:problems.append('NO_EXECUTION_POINT')
 if not a:problems.append('NO_SOURCE_AUTHORIZATION')
 else:
  if a!=b['receipt']:problems.append('RECEIPT_MISMATCH')
  for src,actual in [('binding_generation','binding_generation'),('condition_generation','condition_generation'),('condition_revision','condition_revision')]:
   if a[src]!=b[actual]:problems.append(src.upper()+'_MISMATCH')
  if hashlib.sha256((b['condition'] or '').encode()).hexdigest()!=a['condition_sha256']:problems.append('CONDITION_SHA_MISMATCH')
  if hashlib.sha256(a['authorization_document'].encode()).hexdigest()!=a['authorization_sha256']:problems.append('AUTHORIZATION_SHA_MISMATCH')
  for k,v in [('scope_kind',r['role_level']),('scope_id','platform' if r['role_level']=='PLATFORM' else str(r['tenant_id'])),('action',b['action']),('resource_type',b['resource_type'])]:
   if a[k]!=v:problems.append(k.upper()+'_MISMATCH')
  doc=json.loads(a['authorization_document']);b['authorization']=doc
  if doc.get('id')!=a['receipt_id']:problems.append('DOCUMENT_ID_MISMATCH')
  if doc.get('scope')!={'kind':a['scope_kind'],'id':a['scope_id']} or doc.get('action')!=a['action'] or doc.get('resourceType')!=a['resource_type']:problems.append('DOCUMENT_TARGET_MISMATCH')
 b['integrity']=problems or ['MATCHED']
 b['condition_parsed']=json.loads(b['condition']) if b['condition'] else None
snapshot={'metadata':meta,'roles':roles,'assignments':assignments,'inheritance':inheritance,'bindings':bindings,'navigation':nav,'execution_points':execution}
(out/'inventory-snapshot.json').write_text(json.dumps(snapshot,ensure_ascii=False,indent=2))
protected={k:snapshot[k] for k in ['roles','assignments','inheritance','bindings']}
(out/'protected-inventory-sha256.txt').write_text(hashlib.sha256(json.dumps(protected,sort_keys=True,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()+'\n')
with (out/'roles.tsv').open('w') as f:
 w=csv.writer(f,delimiter='\t');w.writerow(['role_id','scope','tenant_id','code','name','description','permission_count','matched_sources','unmatched_sources','navigation_count','assignment_count','approval_mode'])
 for r in roles:
  bs=[b for b in bindings if b['role_id']==r['id']]
  w.writerow([r['id'],r['role_level'],r['tenant_id'],r['code'],r['name'].replace('\n',' '),r['description'].replace('\n',' '),len(bs),sum(b['integrity']==['MATCHED'] for b in bs),sum(b['integrity']!=['MATCHED'] for b in bs),sum(n['role_id']==r['id'] for n in nav),sum(a['role_id']==r['id'] for a in assignments),r['approval_mode']])
print(json.dumps({'roles':len(roles),'bindings':len(bindings),'source_counts':dict(collections.Counter(','.join(b['integrity']) for b in bindings)),'assignments':len(assignments),'navigation':len(nav),'inheritance':len(inheritance)},ensure_ascii=False))
