#!/usr/bin/env python3
"""Freeze current clean main classes and reviewed dependency bytes. No DB/Kubernetes action."""
import argparse,hashlib,importlib.util,json,os,pathlib,shutil,subprocess,sys
P=pathlib.Path
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def write(p,x):p.write_text(json.dumps(x,indent=2)+'\n');p.chmod(0o600)
def freeze_human_governance(repo,out):
 results={}
 for phase,moduleName in (('426','run_human_policy_governance'),('428','run_governance_lifecycle')):
  source=repo/('scripts/platform/pbac/policy-governance'+phase)/(moduleName+'.py')
  sys.path.insert(0,str(source.parent))
  spec=importlib.util.spec_from_file_location(moduleName,source)
  module=importlib.util.module_from_spec(spec);sys.modules[moduleName]=module;spec.loader.exec_module(module)
  base=out/('human-governance'+phase+'-implementation');base.mkdir(mode=0o700);items=[]
  for name in sorted(module.REQUIRED_IMPLEMENTATION_PATHS):
   rel=P(name);origin=repo/rel
   if rel.is_absolute()or '..'in rel.parts or origin.is_symlink()or not origin.is_file()or not origin.resolve().is_relative_to(repo):raise ValueError('Contained reviewed governance source required')
   dest=base/rel;dest.parent.mkdir(parents=True,exist_ok=True,mode=0o700);shutil.copyfile(origin,dest);dest.chmod(0o600)
   if sha(dest)!=sha(origin):raise ValueError('Governance dependency changed while freezing')
   items.append(dict(relativePath=name,sha256=sha(dest)))
  manifest=base/'implementation-manifest.json';write(manifest,dict(files=items))
  module.validate_implementation(dict(implementationManifest=str(manifest),implementationManifestSha256=sha(manifest)),repo)
  results[phase]=dict(path=str(manifest),sha256=sha(manifest),fileCount=len(items))
 return results
def freeze_workload_governance(repo,out,javac,cp):
 base=out/'workload-governance-implementation';base.mkdir(mode=0o700)
 source=repo/'scripts/platform/pbac/workloads'
 implementation=[]
 for name in ('ReviewedWorkloadGovernance.java','OfflineWorkloadGovernanceAudit.java','WorkloadGovernanceMaintenanceCli.java','workload_governance_authority.py','govern_workloads_maintenance.py'):
  dest=base/name;shutil.copyfile(source/name,dest);dest.chmod(0o600)
  implementation.append(dict(relativePath=name,sha256=sha(dest)))
 shared=[source/'ReviewedWorkloadRegistration.java',source/'WorkloadRegistrationMaintenanceCli.java',source/'OfflineWorkloadAudit.java',repo/'deploy/standard_cluster/verify-pbac-components.py',repo/'deploy/standard_cluster/business_database.py',repo/'scripts/platform/pbac/mysql_transaction.py',repo/'tiny-platform-boot/src/main/resources/db/changelog/425-workload-governance-receipt.yaml']
 classes=base/'classes';classes.mkdir(mode=0o700)
 subprocess.run([str(javac),'--release','21','-cp',cp,'-d',str(classes),*[str(base/x['relativePath'])for x in implementation if x['relativePath'].endswith('.java')],*[str(p)for p in shared if p.suffix=='.java']],check=True)
 classFiles=[]
 for f in sorted(classes.rglob('*.class')):
  f.chmod(0o600);classFiles.append(dict(relativePath=str(f.relative_to(classes)),sha256=sha(f)))
 manifest=base/'implementation-manifest.json'
 write(manifest,dict(implementationFiles=implementation,sharedDependencies=[dict(target=str(p.relative_to(repo)),sha256=sha(p))for p in shared],classFiles=classFiles))
 return dict(path=str(manifest),sha256=sha(manifest),classDirectory=str(classes))
def main():
 a=argparse.ArgumentParser();a.add_argument('--repo',type=P,required=True);a.add_argument('--prior-runtime-manifest',type=P,required=True);a.add_argument('--output',type=P,required=True);a.add_argument('--javac',type=P,required=True);a.add_argument('--classpath-file',type=P,required=True);a=a.parse_args()
 repo=a.repo.resolve();out=a.output.resolve()
 if out.exists():raise ValueError('Fresh output required; never mutate an approved bundle')
 out.mkdir(mode=0o700);runtime=out/'frozen-runtime';runtime.mkdir(mode=0o700);app=runtime/'application-classes';app.mkdir(mode=0o700);lib=runtime/'lib';lib.mkdir(mode=0o700)
 previous=json.loads(a.prior_runtime_manifest.read_text());files=[];names={};sourceEvidence=[]
 supplied=a.classpath_file.read_text().strip()
 if not supplied or '\n' in supplied:raise ValueError('Exact actual Boot runtime classpath required')
 classRoots=[];jarPaths=[];excluded=[]
 for value in supplied.split(':'):
  if not value:
   excluded.append('EMPTY_CLASSPATH_WORKING_DIRECTORY');continue
  member=P(value).resolve()
  if member.is_relative_to(repo) and member.name=='test-classes' and member.parent.name=='target':
   excluded.append(str(member));continue
  if member.is_file() and member.suffix=='.jar':jarPaths.append(member)
  elif member.is_dir() and member.is_relative_to(repo) and member.name=='classes' and member.parent.name=='target':classRoots.append(member)
  elif member.is_dir() and member.is_relative_to(repo) and (member.name=='test-classes' or str(member).endswith('/src/main/resources')):excluded.append(str(member))
  else:raise ValueError('Unknown actual runtime classpath member: '+str(member))
 if not classRoots:raise ValueError('Current exact Boot reactor class roots required')
 for classes in sorted(set(classRoots)):
  if classes.is_symlink():raise ValueError('Symlink class root rejected')
  module=classes.parent.parent
  for origin in sorted(classes.rglob('*.class')):
   rel=origin.relative_to(classes);top=str(rel).split('$')[0].removesuffix('.class')+'.java'
   sources=[module/'src/main/java'/top,*[x/top for x in (module/'target/generated-sources').glob('*')]]
   source=next((s for s in sources if s.is_file()),None)
   if source is None:raise ValueError('Stale/unproved class without current main/generated source: '+str(rel))
   if origin.stat().st_mtime_ns<source.stat().st_mtime_ns:raise ValueError('Current source newer than compiled class; root must compile before freeze: '+str(rel))
   if str(rel) in names:raise ValueError('Duplicate first-party class namespace: '+str(rel))
   names[str(rel)]=sha(origin);dest=app/rel;dest.parent.mkdir(parents=True,exist_ok=True,mode=0o700);shutil.copyfile(origin,dest);dest.chmod(0o600)
   files.append(dict(path=str(dest),relativePath=str(dest.relative_to(runtime)),sha256=sha(dest),sizeBytes=dest.stat().st_size,kind='CLASS',origin=str(origin)))
   sourceEvidence.append(dict(path=str(source.relative_to(repo)),sha256=sha(source)))
 if len(names)<1000:raise ValueError('Incomplete clean reactor class inventory')
 forbidden=['com/tiny/platform/application/controller/org/security/OrganizationAccessGuard.class','com/tiny/platform/application/controller/user/security/UserManagementAccessGuard.class']
 if any(v in names for v in forbidden):raise ValueError('Retired guards remain in current build; require root clean compile')
 jars=[]
 reviewed={f['sha256']:f for f in previous['files'] if f['kind']=='JAR'}
 for origin in dict.fromkeys(jarPaths):
  digest=sha(origin)
  if digest not in reviewed:raise ValueError('Actual runtime JAR not in reviewed dependency bytes: '+origin.name)
  # Reviewed bytes may have been cleaned after the previous batch. The current
  # origin must still match the exact approved SHA before a new private copy.
  if sha(origin)!=digest:raise ValueError('Reviewed dependency changed during freeze')
  dest=lib/(digest[:16]+'-'+origin.name);shutil.copyfile(origin,dest);dest.chmod(0o600)
  if sha(dest)!=digest:raise ValueError('Reviewed dependency changed while copying')
  jars.append(str(dest))
  files.append(dict(path=str(dest),relativePath=str(dest.relative_to(runtime)),sha256=sha(dest),sizeBytes=dest.stat().st_size,kind='JAR',origin=str(origin)))
 resourceRoots=[]
 for index,classesRoot in enumerate(dict.fromkeys(classRoots)):
  resourceRoot=runtime/'application-resources'/str(index);resourceRoot.mkdir(parents=True,mode=0o700)
  for origin in sorted(classesRoot.rglob('*')):
   if not origin.is_file() or origin.suffix=='.class':continue
   if origin.is_symlink():raise ValueError('Symlink runtime resource rejected')
   rel=origin.relative_to(classesRoot);dest=resourceRoot/rel;dest.parent.mkdir(parents=True,exist_ok=True,mode=0o700);shutil.copyfile(origin,dest);dest.chmod(0o600)
   files.append(dict(path=str(dest),relativePath=str(dest.relative_to(runtime)),sha256=sha(dest),sizeBytes=dest.stat().st_size,kind='RESOURCE',origin=str(origin)))
  resourceRoots.append(str(resourceRoot))
 cp=':'.join([str(app),*resourceRoots,*jars])
 # Official validators are reviewed maintenance tools, not application beans.
 validators=[repo/'scripts/platform/pbac/ValidateFirstPolicyDocument.java',repo/'scripts/platform/pbac/human-self/ValidateHumanSelfPlan.java',repo/'scripts/platform/pbac/policy-governance426/ValidateHumanPolicyGovernancePlan.java']
 before=set(app.rglob('*.class'))
 subprocess.run([str(a.javac),'--release','21','-cp',cp,'-d',str(app),*[str(x)for x in validators]],check=True)
 for dest in sorted(set(app.rglob('*.class'))-before):
  dest.chmod(0o600);files.append(dict(path=str(dest),relativePath=str(dest.relative_to(runtime)),sha256=sha(dest),sizeBytes=dest.stat().st_size,kind='MAINTENANCE_VALIDATOR'))
 for sourceFile in validators:sourceEvidence.append(dict(path=str(sourceFile.relative_to(repo)),sha256=sha(sourceFile)))
 (runtime/'classpath').write_text(cp+'\n');(runtime/'classpath').chmod(0o600)
 total=sum(f['sizeBytes']for f in files)
 if total>1024**3:raise ValueError('Runtime budget exceeded')
 write(runtime/'dependency-manifest.json',dict(kind='FROZEN_STANDALONE_WORKLOAD_RUNTIME',totalBytes=total,files=files,classpathContentSha256=hashlib.sha256(cp.encode()).hexdigest()))
 source=repo/'scripts/platform/pbac/workloads';implementation=[]
 for name in ['WorkloadRegistrationMaintenanceCli.java','workload_maintenance_authority.py','register_workloads_maintenance.py','README.txt']:
  dest=out/name;shutil.copyfile(source/name,dest);dest.chmod(0o600);implementation.append(dict(relativePath=name,sha256=sha(dest)))
 classes=out/'runtime-classes';classes.mkdir(mode=0o700)
 shared=[source/'ReviewedWorkloadRegistration.java',source/'OfflineWorkloadAudit.java']
 subprocess.run([str(a.javac),'--release','21','-cp',cp,'-d',str(classes),str(out/'WorkloadRegistrationMaintenanceCli.java'),*[str(x)for x in shared]],check=True)
 classFiles=[]
 for f in sorted(classes.rglob('*.class')):f.chmod(0o600);classFiles.append(dict(relativePath=str(f.relative_to(classes)),sha256=sha(f)))
 write(out/'implementation-manifest.json',dict(implementationFiles=implementation,sharedDependencies=[dict(target=str(s.relative_to(repo)),sha256=sha(s))for s in [*shared,repo/'deploy/standard_cluster/verify-pbac-components.py',repo/'deploy/standard_cluster/business_database.py',repo/'scripts/platform/pbac/mysql_transaction.py']],classFiles=classFiles))
 governance=freeze_workload_governance(repo,out,a.javac,cp)
 humanGovernance=freeze_human_governance(repo,out)
 write(out/'refresh-receipt.json',dict(status='FROZEN_REVIEW_REQUIRED_NO_LIVE_REGISTRATION',freezeToolSha256=sha(P(__file__)),workloadGovernance=governance,humanGovernance=humanGovernance,actualClasspathFileSha256=sha(a.classpath_file),exactIncludedClassRoots=[str(p)for p in classRoots],excludedTestOrResourceRoots=excluded,firstPartyClasses=len(names),dependencyJars=len(jars),retiredGuardsAbsent=True,runtimeManifestSha256=sha(runtime/'dependency-manifest.json'),implementationManifestSha256=sha(out/'implementation-manifest.json'),classpathContentSha256=hashlib.sha256(cp.encode()).hexdigest(),sourceEvidence=list({s['path']:s for s in sourceEvidence}.values()),nextStep='Root review binds new exact bundle digests to fresh approved maintenance intent; old ticket is invalid. Repeat owned fullmaster four and live writer/session fence before registration.'))
 print(json.dumps(dict(status='FROZEN_REVIEW_REQUIRED',classes=len(names),jars=len(jars),runtimeManifestSha256=sha(runtime/'dependency-manifest.json'))))
if __name__=='__main__':main()
