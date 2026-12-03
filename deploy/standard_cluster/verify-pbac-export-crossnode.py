#!/usr/bin/env python3
"""407/414 genuine A->B owned-cluster handoff. Never deploys or alters business DB.
Requires final clean test-compile/package and successful complete native local reports.
Evidence: two distinct Kubernetes nodes/shared MySQL, persistent original Doc3, actual
Worker execution and A's current controlled read/download. Not public HTTP acceptance.
"""
import hashlib,importlib.util,io,json,os,posixpath,re,shlex,tarfile,time,zipfile
from pathlib import Path
import xml.etree.ElementTree as ET
ROOT=Path(os.environ.get('PBAC_REPO_ROOT',Path.cwd())).resolve()
spec=importlib.util.spec_from_file_location('cluster',ROOT/'deploy/standard_cluster/verify-pbac-components.py');cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
PREFIX='tp_pbac_'+cluster.RUN+'_';NAME='pbac-export-cross-'+cluster.RUN
PROBE_CLASSPATH='/tmp/pbac/classes'
FAMILIES={'EXPORT':'com.tiny.platform.infrastructure.export.pbac.NativeExportCrossNodeProbe','GENERATION':'com.tiny.platform.infrastructure.export.demo.NativeDemoGenerationCrossNodeProbe'}
def archive():
 global PROBE_CLASSPATH
 files={};owners={};dependencies=[];workspace_manifest=[]
 def modules(p):
  yield p
  for m in ET.parse(p/'pom.xml').findall('./{*}modules/{*}module'):yield from modules((p/m.text.strip()).resolve())
 resources={}
 for module in modules(ROOT):
  folder=module/'target/classes'
  for path in folder.rglob('*'):
   if not path.is_file():continue
   relative=path.relative_to(folder).as_posix()
   if relative.endswith('.class'):
    if relative in owners:raise ValueError('Ambiguous reactor class '+relative)
    owners[relative]=str(module);files['pbac/classes/'+relative]=path.read_bytes()
   else:
    original=module/'src/main/resources'/relative
    if not original.is_file():continue
    if original.read_bytes()!=path.read_bytes():raise ValueError('Stale source resource '+relative)
    resources.setdefault(relative,[]).append((module,path.read_bytes()))
 def add_resource(relative,preferred_owner=None):
  relative=posixpath.normpath(relative)
  if relative.startswith('../') or relative.startswith('/'):raise ValueError('Migration escapes resource root '+relative)
  key='pbac/classes/'+relative
  if key in files:return
  candidates=resources.get(relative,[])
  preferred=[entry for entry in candidates if entry[0]==preferred_owner]
  if preferred:candidates=preferred
  if len(candidates)!=1:raise ValueError('Required migration must have unique actual owner '+relative)
  owner,data=candidates[0];files[key]=data
  workspace='pbac/workspace/'+owner.relative_to(ROOT).as_posix()+'/src/main/resources/'+relative
  files[workspace]=data;workspace_manifest.append({'path':workspace,'sourceSha256':hashlib.sha256(data).hexdigest(),'compiledSha256':hashlib.sha256(data).hexdigest()})
  if not relative.endswith(('.yaml','.yml')):return
  text=data.decode('utf-8')
  if re.search(r'^\s*-?\s*includeAll:',text,re.M):raise ValueError('includeAll requires explicit migration inventory '+relative)
  # Deliberately narrow actual Liquibase YAML grammar; unsupported references fail closed.
  blocks=list(re.finditer(r'^(?P<indent>\s*)-?\s*(?P<kind>include|sqlFile):\s*$',text,re.M))
  for block in blocks:
   indent=len(block.group('indent'));tail=text[block.end():].splitlines();body=[]
   for line in tail:
    if not line.strip() or line.lstrip().startswith('#'):continue
    if len(line)-len(line.lstrip())<=indent:break
    body.append(line)
   body='\n'.join(body);field='file' if block.group('kind')=='include' else 'path'
   reference=re.search(r'^\s*'+field+r':\s*([^\n]+)$',body,re.M)
   if not reference:raise ValueError('Missing migration reference '+relative)
   ref=reference.group(1).split(' #',1)[0].strip().strip('"\'')
   if ref.startswith('classpath:'):ref=ref[len('classpath:'):]
   elif ':' in ref:raise ValueError('External migration reference forbidden '+ref)
   local=bool(re.search(r'^\s*relativeToChangelogFile:\s*true\s*$',body,re.M))
   add_resource(posixpath.join(posixpath.dirname(relative),ref) if local else ref,owner if local else None)
 add_resource('db/changelog/db.changelog-master.yaml',ROOT/'tiny-platform-boot')
 # Schema/pbac non-migration resources are separate protocol inputs, never module masters.
 for relative in sorted(resources):
  if relative.startswith('pbac/'):add_resource(relative)
 for p in (ROOT/'tiny-platform-boot/target/test-classes').rglob('*.class'):
  relative=p.relative_to(ROOT/'tiny-platform-boot/target/test-classes').as_posix()
  if relative.startswith(('com/tiny/platform/boot/pbac/','com/tiny/platform/infrastructure/export/')):files['pbac/classes/'+relative]=p.read_bytes()
 for name in list(FAMILIES.values())+['com.tiny.platform.infrastructure.export.pbac.OwnedNativeCrossNodeMigration']:
  if 'pbac/classes/'+name.replace('.','/')+'.class' not in files:raise ValueError('Compile installed probe before packaging '+name)
 for name in ('com.tiny.platform.infrastructure.export.pbac.NativeExport407MySqlRehearsalIT','com.tiny.platform.infrastructure.export.demo.NativeDemoGenerationMySqlIT'):
  report=ET.parse(ROOT/'tiny-platform-boot/target/surefire-reports'/('TEST-'+name+'.xml')).getroot()
  if any(report.get(k)!='0' for k in ('failures','errors','skipped')):raise ValueError('Complete local native fixture must pass '+name)
  source=ROOT/'tiny-platform-boot/src/test/java'/Path(name.replace('.','/')+'.java');expected=len(re.findall(r'@(?:Test|RepeatedTest)\b',source.read_text()))
  if int(report.get('tests','0'))<expected:raise ValueError('Partial local fixture report '+name)
 report=ET.parse(ROOT/'tiny-platform-boot/target/surefire-reports/TEST-com.tiny.platform.boot.pbac.PlatformApprovalPbacExecutionMySqlIT.xml').getroot()
 source=ROOT/'tiny-platform-boot/src/test/java/com/tiny/platform/boot/pbac/PlatformApprovalPbacExecutionMySqlIT.java'
 expected=len(re.findall(r'@Test\b',source.read_text()))
 if any(report.get(k)!='0' for k in ('failures','errors','skipped')) or int(report.get('tests','0'))!=expected:raise ValueError('Complete fresh domain report required')
 classpath=next(p.get('value') for p in report.find('properties') if p.get('name')=='java.class.path')
 for index,entry in enumerate(classpath.split(':')):
  jar=Path(entry)
  if jar.is_file() and jar.suffix=='.jar' and not jar.name.startswith('tiny-'):
   name='pbac/lib/'+str(index).zfill(4)+'-'+jar.name
   files[name]=jar.read_bytes();dependencies.append('/tmp/'+name)
 PROBE_CLASSPATH='/tmp/pbac/classes'+''.join(':'+name for name in dependencies)
 files['pbac/workspace-resource-manifest.json']=json.dumps(workspace_manifest,sort_keys=True).encode()
 buffer=io.BytesIO()
 with tarfile.open(fileobj=buffer,mode='w:gz') as tar:
  for name,data in sorted(files.items()):
   item=tarfile.TarInfo(name);item.size=len(data);item.mode=0o600;tar.addfile(item,io.BytesIO(data))
 payload=buffer.getvalue();print('payloadSha256='+hashlib.sha256(payload).hexdigest(),flush=True);return payload

def identity_args(pod):
 uid=cluster.k('exec',pod,'--','id','-u').decode().strip()
 if uid!='10001':raise RuntimeError('Probe must run as fixed non-root UID10001')
 name=cluster.k('exec',pod,'--','sh','-ec','name=$(id -un 2>/dev/null) || name=$(id -u); printf \'%s\' \"$name\"').decode().strip()
 if not re.fullmatch(r'[A-Za-z0-9_-]+',name) or name=='root':raise RuntimeError('Actual OS principal name required')
 print('probeOsIdentity='+uid+':'+name,flush=True)
 return ['-Duser.name='+name]

def handoff(a,b,family,strong=False,preinitialized=None):
 cls=FAMILIES[family];base=['java',*identity_args(a),'-Djava.awt.headless=true','-Xmx384m','-cp',PROBE_CLASSPATH,cls];log='/tmp/'+family.lower()+('-strong-' if strong else '-source-')+__import__('secrets').token_hex(8)+'.log';exitfile=log+'.exit'
 command='cd /tmp/pbac/workspace && '+shlex.join(['env','PBAC_TEST_PREINITIALIZED_DATABASE='+preinitialized]+base+['submit-strong' if strong else 'submit']);cluster.k('exec',a,'--','sh','-c','('+command+' > '+log+' 2>&1; echo $? > '+exitfile+') < /dev/null > /dev/null 2>&1 &')
 deadline=time.monotonic()+150;database=None
 while time.monotonic()<deadline:
  output=cluster.k('exec',a,'--','cat',log).decode();match=re.search(r'^READY '+family+' ('+re.escape(PREFIX)+r'[a-f0-9]{32})$',output,re.M)
  if match:
   database=match.group(1)
   if database!=preinitialized:raise RuntimeError("Original submit chose unexpected owned schema")
   break
  if cluster.k('exec',a,'--','sh','-c','test ! -f '+exitfile+' || cat '+exitfile).strip():raise RuntimeError('Submit probe failed '+output[-3000:])
  time.sleep(.5)
 if database is None:raise RuntimeError('Original submit not ready')
 base_b=['java',*identity_args(b),'-Djava.awt.headless=true','-Xmx384m','-cp',PROBE_CLASSPATH,cls]
 result=cluster.k('exec',b,'--','sh','-c','cd /tmp/pbac/workspace && '+shlex.join(base_b+['execute',database]),timeout=150).decode()
 while time.monotonic()<deadline:
  status=cluster.k('exec',a,'--','sh','-c','test ! -f '+exitfile+' || cat '+exitfile).strip()
  if status:
   output=cluster.k('exec',a,'--','cat',log).decode()
   if status!=b'0' or 'PASS '+family+' A->B' not in output or 'PASS '+family+' B ' not in result:raise RuntimeError('Persistent handoff failed '+output[-3000:])
   for line in (result+'\n'+output).splitlines():
    if line.startswith('PASS '):print(line,flush=True)
   return
  time.sleep(.5)
 raise RuntimeError('Persistent handoff completion timeout')
def main():
 payload=archive();pods=[];user=False;secret=False;maintenance_secret=False
 image=cluster.k('get','deployment','tiny-platform','-o','jsonpath={.spec.template.spec.containers[?(@.name=="app")].image}').decode()
 try:
  cluster.sql("CREATE USER '"+cluster.USER+"'@'%' IDENTIFIED BY '"+cluster.PASSWORD+"';");user=True
  cluster.sql("GRANT ALL PRIVILEGES ON `"+PREFIX.replace('_','\\_')+"%`.* TO '"+cluster.USER+"'@'%';")
  cluster.k('create','-f','-',data=json.dumps({'apiVersion':'v1','kind':'Secret','metadata':{'name':NAME},'stringData':{'DB_USER':cluster.USER,'DB_PASSWORD':cluster.PASSWORD}}).encode());secret=True
  for index,node in enumerate(cluster.NODES):
   pod=NAME+'-'+str(index);container={'name':'probe','image':image,'imagePullPolicy':'Never','command':['sh','-ec','sleep 600'],'envFrom':[{'secretRef':{'name':NAME}}],'env':[{'name':'DB_HOST','value':'mysql'},{'name':'DB_PORT','value':'3306'},{'name':'PBAC_TEST_DATABASE_PREFIX','value':PREFIX}],'securityContext':{'allowPrivilegeEscalation':False,'readOnlyRootFilesystem':True,'capabilities':{'drop':['ALL']}},'resources':{'requests':{'cpu':'100m','memory':'192Mi'},'limits':{'cpu':'2','memory':'768Mi'}},'volumeMounts':[{'name':'tmp','mountPath':'/tmp'}]}
   spec={'apiVersion':'v1','kind':'Pod','metadata':{'name':pod,'labels':{'app':'pbac-business-probe','access':'mysql'}},'spec':{'nodeName':node,'restartPolicy':'Never','activeDeadlineSeconds':600,'automountServiceAccountToken':False,'securityContext':{'runAsNonRoot':True,'runAsUser':10001,'runAsGroup':10001,'fsGroup':10001,'seccompProfile':{'type':'RuntimeDefault'}},'containers':[container],'volumes':[{'name':'tmp','emptyDir':{}}]}}
   cluster.k('create','-f','-',data=json.dumps(spec).encode());pods.append(pod);cluster.k('wait','--for=condition=Ready','pod/'+pod,'--timeout=90s',timeout=100);cluster.k('exec','-i',pod,'--','tar','xzf','-','-C','/tmp',data=payload,timeout=180)
  # Maintenance credentials live only in this third, purpose-bound initializer Pod.
  root_password=cluster.k('exec','mysql-0','--','cat','/run/secrets/mysql/root-password').decode().strip()
  if not root_password:raise RuntimeError('Explicit existing maintenance credential unavailable')
  cluster.k('create','-f','-',data=json.dumps({'apiVersion':'v1','kind':'Secret','metadata':{'name':NAME+'-maintenance'},'stringData':{'DB_USER':'root','DB_PASSWORD':root_password}}).encode());maintenance_secret=True;root_password=None
  maintenance=NAME+'-maintenance'
  maintenance_spec=json.loads(json.dumps(spec));maintenance_spec['metadata']['name']=maintenance;maintenance_spec['spec']['nodeName']=cluster.NODES[0];maintenance_spec['spec']['containers'][0]['envFrom']=[{'secretRef':{'name':NAME+'-maintenance'}}]
  cluster.k('create','-f','-',data=json.dumps(maintenance_spec).encode());pods.append(maintenance);cluster.k('wait','--for=condition=Ready','pod/'+maintenance,'--timeout=90s',timeout=100);cluster.k('exec','-i',maintenance,'--','tar','xzf','-','-C','/tmp',data=payload,timeout=180)
  observed=[cluster.k('get','pod',p,'-o','jsonpath={.spec.nodeName}').decode() for p in pods[:2]]
  if len(set(observed))!=2 or observed!=cluster.NODES:raise RuntimeError('Two distinct pinned nodes required')
  for family in FAMILIES:
   for strong in (False,True):
    database=PREFIX+__import__('secrets').token_hex(16);cluster.sql('CREATE DATABASE `'+database+'`;')
    initializer=['java',*identity_args(maintenance),'-Djava.awt.headless=true','-Xmx384m','-cp',PROBE_CLASSPATH,'com.tiny.platform.infrastructure.export.pbac.OwnedNativeCrossNodeMigration',database]
    initialized=cluster.k('exec',maintenance,'--','sh','-c','cd /tmp/pbac/workspace && '+shlex.join(initializer),timeout=150).decode()
    if 'PASS maintenance actual fullmaster exact owned schema' not in initialized:raise RuntimeError('Maintenance fullmaster failed')
    handoff(*pods[:2],family,strong,preinitialized=database)
  print('PASS true two-node407/414 domain handoff; not business HTTP/cutover/capacity',flush=True)
 finally:
  failures=[]
  for p in pods:
   try:cluster.k('delete','pod',p,'--ignore-not-found','--wait=true','--timeout=60s',timeout=70)
   except Exception as e:failures.append(str(e))
  if maintenance_secret:
   try:cluster.k('delete','secret',NAME+'-maintenance','--ignore-not-found')
   except Exception as e:failures.append(str(e))
  if secret:
   try:cluster.k('delete','secret',NAME,'--ignore-not-found')
   except Exception as e:failures.append(str(e))
  # Only exactly validated random schemas in this run; finally removes even an interrupted A.
  try:
   schemas=cluster.sql('SELECT SCHEMA_NAME FROM information_schema.SCHEMATA;').decode().splitlines()
   for schema in schemas:
    if re.fullmatch(re.escape(PREFIX)+'[a-f0-9]{32}',schema):cluster.sql('DROP DATABASE `'+schema+'`;')
  except Exception as e:failures.append(str(e))
  if user:
   try:cluster.sql("DROP USER '"+cluster.USER+"'@'%';")
   except Exception as e:failures.append(str(e))
  if failures:raise RuntimeError('Owned cleanup failure '+ '; '.join(failures))
  print('PASS owned two-node pods/secret/databases/user cleanup',flush=True)
if __name__=='__main__':main()
