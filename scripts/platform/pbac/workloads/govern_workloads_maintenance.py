#!/usr/bin/env python3
"""Reviewed, explicit offline invocation. Does not start application/Workers or publish policy."""
import argparse,hashlib,json,os,stat,subprocess,sys
from pathlib import Path

def private(path):
    if path.is_symlink() or not stat.S_ISREG(path.stat().st_mode) or path.stat().st_mode&0o077 or path.stat().st_size>4*1024*1024:raise ValueError('Bounded private regular evidence required')
    return path.read_bytes()
def digest(raw):return hashlib.sha256(raw).hexdigest()
REQUIRED_SHARED={
 'scripts/platform/pbac/workloads/ReviewedWorkloadRegistration.java',
 'scripts/platform/pbac/workloads/WorkloadRegistrationMaintenanceCli.java',
 'scripts/platform/pbac/workloads/OfflineWorkloadAudit.java',
 'deploy/standard_cluster/verify-pbac-components.py',
 'deploy/standard_cluster/business_database.py',
 'scripts/platform/pbac/mysql_transaction.py',
 'tiny-platform-boot/src/main/resources/db/changelog/425-workload-governance-receipt.yaml'}
REQUIRED_IMPLEMENTATION={'ReviewedWorkloadGovernance.java','OfflineWorkloadGovernanceAudit.java','WorkloadGovernanceMaintenanceCli.java','workload_governance_authority.py','govern_workloads_maintenance.py'}
def contained(base,relative):
    rel=Path(relative)
    if rel.is_absolute()or '..'in rel.parts:raise ValueError('Relative owned artifact path required')
    base=base.resolve(strict=True)
    path=base/rel
    if any((base/Path(*rel.parts[:i])).is_symlink()for i in range(1,len(rel.parts)+1)):raise ValueError('Symlink artifact rejected')
    if not path.resolve().is_relative_to(base.resolve())or not path.is_file():raise ValueError('Contained regular artifact required')
    return path
def verify_java(java,intent):
    if java.is_symlink()or not java.is_file()or not os.access(java,os.X_OK)or str(java.resolve())!=intent.get('javaExecutablePath')or digest(java.read_bytes())!=intent.get('javaExecutableSha256'):
        raise ValueError('Exact reviewed Java executable required')
def main():
    p=argparse.ArgumentParser()
    for name in ('repo','java','python','classes','classpath-file','runtime-manifest','manifest','intent','freeze','governance','schemas','transport','output'):p.add_argument('--'+name,required=True,type=Path)
    a=p.parse_args();intent=json.loads(private(a.intent));raw=private(a.manifest);manifest=json.loads(raw)
    if intent.get('kind')!='PBAC_WORKLOAD_GOVERNANCE_CHANGE_TICKET' or intent.get('approved')is not True or intent.get('maintenanceImplementationSha256')!=digest(raw):raise ValueError('Reviewed maintenance implementation and workload ticket required')
    verify_java(a.java,intent)
    a.repo=a.repo.resolve(strict=True)
    if str(a.repo)!=intent.get('repositoryPath'):raise ValueError('Exact reviewed repository path required')
    base=a.manifest.parent
    if {v['relativePath']for v in manifest['implementationFiles']}!=REQUIRED_IMPLEMENTATION:raise ValueError('Complete exact governance implementation required')
    if {v['target']for v in manifest['sharedDependencies']}!=REQUIRED_SHARED:raise ValueError('Complete live fence and shared dependencies required')
    for item in manifest['implementationFiles']:
        path=contained(base,item['relativePath'])
        if path.is_symlink() or digest(path.read_bytes())!=item['sha256']:raise ValueError('Reviewed implementation changed')
    for item in manifest['sharedDependencies']:
        if digest(contained(a.repo,item['target']).read_bytes())!=item['sha256']:raise ValueError('Reviewed shared maintenance dependency changed')
    expected_classes={item['relativePath']for item in manifest['classFiles']}
    actual_classes={str(p.relative_to(a.classes))for p in a.classes.rglob('*.class')}
    if expected_classes!=actual_classes:raise ValueError('Exact reviewed standalone classes required')
    for item in manifest['classFiles']:
        path=contained(a.classes,item['relativePath'])
        if path.is_symlink() or digest(path.read_bytes())!=item['sha256']:raise ValueError('Reviewed compiled implementation changed')
    dependency_raw=private(a.runtime_manifest)
    if digest(dependency_raw)!=intent.get('runtimeDependencyManifestSha256'):raise ValueError('Reviewed dependency content manifest required')
    dependencies=json.loads(dependency_raw);dependency_root=a.runtime_manifest.parent
    if any(path.is_symlink()for path in dependency_root.rglob('*')):raise ValueError('Symlink frozen runtime rejected')
    if dependencies.get('totalBytes',0)>1024**3:raise ValueError('Frozen dependency byte budget exceeded')
    expected_dependencies={item['relativePath']for item in dependencies['files']}
    actual_dependencies={str(path.relative_to(dependency_root))for path in dependency_root.rglob('*')if path.is_file()and path not in (a.runtime_manifest,dependency_root/'classpath')}
    if expected_dependencies!=actual_dependencies:raise ValueError('Exact frozen dependency set required')
    for item in dependencies['files']:
        path=dependency_root/item['relativePath']
        if not path.resolve().is_relative_to(dependency_root.resolve())or path.is_symlink() or digest(path.read_bytes())!=item['sha256']:raise ValueError('Frozen runtime dependency changed')
    cp=private(a.classpath_file).decode().strip()
    if not cp or '\n'in cp or digest(cp.encode())!=intent.get('maintenanceClasspathSha256'):raise ValueError('Exact reviewed runtime classpath required')
    if digest(cp.encode())!=dependencies['classpathContentSha256']:raise ValueError('Runtime path does not reference frozen dependencies')
    if any(not Path(v).exists() for v in cp.split(':')):raise ValueError('Runtime classpath member unavailable')
    if any(Path(v).is_symlink()or not Path(v).resolve().is_relative_to(dependency_root.resolve())for v in cp.split(':')):raise ValueError('Classpath must remain inside exact frozen runtime')
    bridge=contained(a.repo,'scripts/platform/pbac/workloads/workload_governance_authority.py')
    if digest(bridge.read_bytes())!=digest(contained(base,'workload_governance_authority.py').read_bytes()):raise ValueError('Main reviewed operational authority differs')
    if digest(private(bridge))!=intent.get('maintenanceBridgeSha256'):raise ValueError('Exact reviewed live fence required')
    if a.output.exists():raise ValueError('Fresh private receipt directory required')
    a.output.mkdir(mode=0o700)
    command=[str(a.java),'-cp',str(a.classes)+':'+cp,'WorkloadGovernanceMaintenanceCli',str(a.repo),str(a.python),str(bridge),str(a.intent),str(a.freeze),str(a.governance),str(a.schemas),str(a.transport),str(a.output/'result.json')]
    fd=os.open(a.output/'maintenance.log',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'wb')as log:
        try:result=subprocess.run(command,stdout=log,stderr=log,timeout=120,check=False)
        except subprocess.TimeoutExpired:result=None
    committed=result is not None and result.returncode==0 and b'WORKLOAD_GOVERNANCE_CONFIRMED originalUserDelegationsNotExtended=true noNewGrant=true'in(a.output/'maintenance.log').read_bytes()
    receipt=dict(kind='PBAC_WORKLOAD_GOVERNANCE_EXECUTION_RECEIPT',status='COMMITTED'if committed else'NOT_CONFIRMED',intentSha256=digest(private(a.intent)),implementationSha256=digest(raw),database=intent['database'],deploymentUid=intent['deploymentUid'],operatorIdentity=intent['operatorIdentity'],policyPublished=False,requiresReadOnlyReconciliation=not committed)
    fd=os.open(a.output/'receipt.json',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w')as f:json.dump(receipt,f,indent=2);f.write('\n')
    print('Offline workload governance '+receipt['status']+'; private receipt written; no credential values logged')
    if not committed:sys.exit(1)
if __name__=='__main__':
    try:main()
    except Exception:
        print('Offline governance not confirmed; reconcile original principal set and audit before retry; no secrets logged',file=sys.stderr);sys.exit(1)
