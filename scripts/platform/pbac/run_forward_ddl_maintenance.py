"""Explicit reviewed forward DDL; failure needs reconciliation, never automatic retry."""
import argparse
import hashlib
import json
import os
import stat
import subprocess
from pathlib import Path

def private(path):
    if path.is_symlink() or not stat.S_ISREG(path.stat().st_mode) or path.stat().st_mode&0o077:
        raise ValueError('Private regular review required')
    if path.stat().st_size>4*1024*1024:raise ValueError('Bounded review required')
    return path.read_bytes()

def sha(raw):return hashlib.sha256(raw).hexdigest()
def verify_java(java,intent):
    if java.is_symlink()or not java.is_file()or not os.access(java,os.X_OK)or str(java.resolve())!=intent.get('javaExecutablePath')or sha(java.read_bytes())!=intent.get('javaExecutableSha256'):
        raise ValueError('Exact reviewed Java executable required')

def contained(base,relative):
    rel=Path(relative)
    if rel.is_absolute()or '..'in rel.parts:raise ValueError('Relative owned artifact path required')
    base=base.resolve(strict=True);path=base/rel
    if any((base/Path(*rel.parts[:i])).is_symlink()for i in range(1,len(rel.parts)+1))or not path.resolve().is_relative_to(base)or not path.is_file():
        raise ValueError('Contained regular artifact required')
    return path

def main(*,session_cutover=False):
    p=argparse.ArgumentParser(description=__doc__)
    for name in ('java','python','bridge','intent','freeze','transport','runtime-manifest','classpath-file','implementation-manifest','classes','backup','backup-review','output'):
        p.add_argument('--'+name,type=Path,required=True)
    a=p.parse_args();intent_raw=private(a.intent);intent=json.loads(intent_raw)
    expected_kind='PBAC_SESSION_CUTOVER_CHANGE_TICKET'if session_cutover else'PBAC_FORWARD_DDL_CHANGE_TICKET'
    if intent.get('kind')!=expected_kind or intent.get('approved')is not True:
        raise ValueError('Exact reviewed DDL ticket required')
    for path,key in ((a.freeze,'writerFreezeSha256'),(a.transport,'transportSha256'),(a.bridge,'bridgeSha256'),(a.runtime_manifest,'runtimeDependencyManifestSha256'),(a.implementation_manifest,'implementationManifestSha256')):
        if sha(private(path))!=intent.get(key):raise ValueError('Pinned maintenance evidence changed')
    runtime=json.loads(private(a.runtime_manifest));base=a.runtime_manifest.parent
    if any(v.is_symlink()for v in base.rglob('*')):raise ValueError('Symlink frozen runtime rejected')
    expected={v['relativePath'] for v in runtime['files']}
    if runtime.get('totalBytes',0)>1024**3 or expected!={str(v.relative_to(base))for v in base.rglob('*')if v.is_file()and v not in (a.runtime_manifest,base/'classpath')}:
        raise ValueError('Exact bounded frozen runtime required')
    for item in runtime['files']:
        path=base/item['relativePath']
        if not path.resolve().is_relative_to(base.resolve())or path.is_symlink()or sha(path.read_bytes())!=item['sha256']:raise ValueError('Frozen dependency content changed')
    cp=private(a.classpath_file).decode().strip()
    if not cp or '\n'in cp or sha(cp.encode())!=runtime.get('classpathContentSha256') or sha(cp.encode())!=intent.get('maintenanceClasspathSha256'):
        raise ValueError('Exact frozen classpath required')
    if any(not Path(v).exists()for v in cp.split(':')):raise ValueError('Classpath unavailable')
    if any(Path(v).is_symlink()or not Path(v).resolve().is_relative_to(base.resolve())for v in cp.split(':')):
        raise ValueError('Classpath must remain inside exact frozen runtime')
    implementation=json.loads(private(a.implementation_manifest));ib=a.implementation_manifest.parent
    if len(implementation.get('implementationFiles',[]))!=2 or {v['relativePath']for v in implementation['implementationFiles']}!={'ForwardDdlMaintenance.java','SessionCutoverMaintenance.java'}:
        raise ValueError('Complete reviewed maintenance implementation required')
    repo=Path(__file__).resolve().parents[3]
    required_shared={'scripts/platform/pbac/run_forward_ddl_maintenance.py','scripts/platform/pbac/ddl_maintenance_authority.py','scripts/platform/pbac/live_cutover_authority.py','scripts/platform/pbac/mysql_transaction.py','deploy/standard_cluster/business_database.py','deploy/standard_cluster/verify-pbac-components.py'}
    if session_cutover:required_shared|={'scripts/platform/pbac/run_session_cutover_maintenance.py','scripts/platform/pbac/session_cutover_authority.py'}
    expected_bridge=repo/'scripts/platform/pbac'/('session_cutover_authority.py'if session_cutover else'ddl_maintenance_authority.py')
    if a.bridge.resolve()!=expected_bridge:raise ValueError('Exact reviewed operational bridge path required')
    shared=implementation.get('sharedDependencies',[])
    if {v['target']for v in shared}!=required_shared:raise ValueError('Exact operational fence dependencies required')
    for item in shared:
        path=contained(repo,item['target'])
        if path.is_symlink()or not path.resolve().is_relative_to(repo)or sha(path.read_bytes())!=item['sha256']:
            raise ValueError('Reviewed operational dependency changed')
    expected_classes={v['relativePath']for v in implementation['classFiles']}
    if expected_classes!={str(v.relative_to(a.classes))for v in a.classes.rglob('*.class')}:
        raise ValueError('Exact reviewed maintenance classes required')
    for entries,root in ((implementation['classFiles'],a.classes),(implementation['implementationFiles'],ib)):
        for item in entries:
            path=contained(root,item['relativePath'])
            if path.is_symlink()or sha(path.read_bytes())!=item['sha256']:raise ValueError('Reviewed implementation changed')
    verify_java(a.java,intent)
    if a.backup.is_symlink()or not stat.S_ISREG(a.backup.stat().st_mode)or a.backup.stat().st_mode&0o077 or a.backup.stat().st_size==0:
        raise ValueError('Private nonempty recoverable backup required')
    backup_hash=hashlib.sha256()
    with a.backup.open('rb')as stream:
        for chunk in iter(lambda:stream.read(1024*1024),b''):backup_hash.update(chunk)
    if backup_hash.hexdigest()!=intent.get('recoverableBackupSha256'):
        raise ValueError('Exact reviewed recoverable backup required')
    backup_review_raw=private(a.backup_review);backup_review=json.loads(backup_review_raw)
    if sha(backup_review_raw)!=intent.get('backupReviewSha256')or backup_review.get('kind')!='PBAC_FROZEN_TARGET_BACKUP':
        raise ValueError('Exact target backup review required')
    if any(backup_review.get(k)!=intent.get(k)for k in ('database','serverUuid','deploymentUid','writerFreezeSha256'))or backup_review.get('backupSha256')!=backup_hash.hexdigest():
        raise ValueError('Backup belongs to another target or freeze')
    if backup_review.get('recoveryVerified')is not True:
        raise ValueError('Actual recoverability verification required before maintenance')
    if a.output.exists():raise ValueError('Fresh output required; no automatic retry')
    a.output.mkdir(mode=0o700)
    execution_class='SessionCutoverMaintenance'if session_cutover else'ForwardDdlMaintenance'
    command=[str(a.java),'-cp',str(a.classes)+':'+cp,execution_class,str(a.python),str(a.bridge),str(a.intent),str(a.freeze),str(a.transport)]
    fd=os.open(a.output/'maintenance.log',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'wb')as log:
        try:result=subprocess.run(command,stdout=log,stderr=log,timeout=3600,check=False)
        except subprocess.TimeoutExpired:result=None
    expected_marker=b'NATIVE_SESSION_CUTOVER_CONFIRMED actualStrongService=true actualJdbcSessionRepository=true attributesDeserialized=false'if session_cutover else b'FORWARD_DDL_CONFIRMED springLiquibaseOnly=true workloadStarted=false'
    confirmed=result is not None and result.returncode==0 and expected_marker in(a.output/'maintenance.log').read_bytes()
    receipt={'kind':'PBAC_SESSION_CUTOVER_EXECUTION_RECEIPT'if session_cutover else'PBAC_FORWARD_DDL_EXECUTION_RECEIPT','status':'CONFIRMED'if confirmed else'NOT_CONFIRMED',
        'intentSha256':sha(intent_raw),'database':intent['database'],'serverUuid':intent['serverUuid'],
        'deploymentUid':intent['deploymentUid'],'operatorIdentity':intent['operatorIdentity'],
        'recoverableBackupSha256':backup_hash.hexdigest(),'backupReviewSha256':sha(backup_review_raw),
        'runtimeDependencyManifestSha256':sha(private(a.runtime_manifest)),
        'maintenanceLogSha256':sha((a.output/'maintenance.log').read_bytes()),
        'implicitDdlCommitsPossible':not session_cutover,'workloadStarted':False,'policyPublished':False,'requiresReconciliation':not confirmed}
    fd=os.open(a.output/'receipt.json',os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w')as f:json.dump(receipt,f,indent=2);f.write('\n')
    print(('Native session cutover 'if session_cutover else'Forward DDL ')+receipt['status']+'; restricted receipt saved')
    return 0 if confirmed else 1

if __name__=='__main__':
    try:raise SystemExit(main())
    except Exception:
        print('Forward DDL not confirmed; review original changelog/backup before retry; credentials suppressed')
        raise SystemExit(1)
