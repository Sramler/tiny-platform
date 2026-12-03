"""Explicit bounded offline governance lifecycle; no runtime user impersonation."""
import argparse,hashlib,json,os,sys,subprocess,tempfile
from pathlib import Path
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac/policy-governance426'))
import run_human_policy_governance as original_integrity
from run_human_policy_governance import private
from governance_lifecycle import apply,snapshot,digest
from atomic_conversion import strict_json
from mysql_transaction import MysqlTransaction
from live_cutover_authority import build_authority
REQUIRED_IMPLEMENTATION_PATHS=original_integrity.REQUIRED_IMPLEMENTATION_PATHS|frozenset({
 'scripts/platform/pbac/policy-governance428/governance_lifecycle.py',
 'scripts/platform/pbac/policy-governance428/run_governance_lifecycle.py',
 'scripts/platform/pbac/policy-governance428/repo_paths.py',
 'tiny-platform-boot/src/main/resources/db/changelog/428-human-policy-governance-lifecycle.yaml'})
def no_symlink_path(path,base):
 if not path.is_absolute() or not base.is_absolute():raise ValueError('Absolute reviewed roots required')
 if base.resolve(strict=True)!=base or not base.is_dir():raise ValueError('Real implementation root required')
 current=base
 for part in path.relative_to(base).parts:
  current=current/part
  if current.is_symlink():raise ValueError('Symlink implementation path rejected')
 if not path.resolve(strict=True).is_relative_to(base.resolve(strict=True)):raise ValueError('Implementation path escape')
def validate_implementation(intent,executing_root=ROOT):
 manifest_path=Path(intent['implementationManifest'])
 raw=private(manifest_path)
 if hashlib.sha256(raw).hexdigest()!=intent['implementationManifestSha256']:raise ValueError('Reviewed GOVERNANCE implementation manifest changed')
 manifest=strict_json(raw.decode());items=manifest.get('files');base=manifest_path.parent
 if base.is_symlink()or not base.is_absolute():raise ValueError('Reviewed absolute implementation bundle required')
 if not isinstance(items,list):raise ValueError('Complete implementation closure required')
 paths=[]
 for item in items:
  if set(item)!={'relativePath','sha256'}:raise ValueError('Exact implementation item fields required')
  name=item['relativePath'];rel=Path(name)
  if not isinstance(name,str)or rel.is_absolute()or '..'in rel.parts or '.'in rel.parts or name!=rel.as_posix() or not rel.parts:raise ValueError('Canonical relative implementation path required')
  paths.append(name)
 if len(set(paths))!=len(paths)or set(paths)!=REQUIRED_IMPLEMENTATION_PATHS:raise ValueError('Exact GOVERNANCE implementation/shared dependency set required')
 for item in items:
  name=item['relativePath'];expected=item['sha256']
  if not isinstance(expected,str)or len(expected)!=64 or any(c not in '0123456789abcdef'for c in expected):raise ValueError('Explicit implementation SHA required')
  frozen=base/name;actual=executing_root/name
  no_symlink_path(frozen,base);no_symlink_path(actual,executing_root)
  if not frozen.is_file()or not actual.is_file()or hashlib.sha256(frozen.read_bytes()).hexdigest()!=expected or hashlib.sha256(actual.read_bytes()).hexdigest()!=expected:raise ValueError('Frozen or executing GOVERNANCE dependency changed')
 return manifest

def main():
 p=argparse.ArgumentParser(description=__doc__)
 for key in('intent','source-before','freeze','receipt','codec-classpath'):p.add_argument('--'+key,type=Path,required=True)
 a=p.parse_args();intent=strict_json(private(a.intent).decode());before=strict_json(private(a.source_before).decode());freeze=private(a.freeze)
 # The new lifecycle manifest pins the refreshed shared closure; never reuse provision's old manifest.
 validate_implementation({**intent,'implementationManifest':intent['lifecycleManifest'],'implementationManifestSha256':intent['lifecycleManifestSha256']})
 java=original_integrity.validate_java(intent)
 runtime=Path(intent['runtimeManifest']);raw=private(runtime)
 if hashlib.sha256(raw).hexdigest()!=intent['runtimeManifestSha256']:raise ValueError('Frozen runtime manifest changed')
 cp=private(a.codec_classpath).decode().strip()
 original_integrity.validate_frozen_runtime(runtime,strict_json(raw.decode()),a.codec_classpath,cp)
 grants=[{'action':g['action'],'resourceType':next(v['resourceType']for v in before['entry']['grants']if v['relationId']==g['relationId']),'conditionDocument':g['condition']}for g in before['grants']]
 # Exact reviewed existing conditions, not newly minted source or subject evidence.
 with tempfile.NamedTemporaryFile(mode='w',dir=a.intent.parent,prefix='governance-codec-',suffix='.json',delete=False)as f:
  codec_input=Path(f.name);json.dump({'entries':[{'grants':grants}]},f)
 try:
  codec=subprocess.run([java,'-cp',cp,'ValidateHumanPolicyGovernancePlan',str(codec_input)],capture_output=True)
  if codec.returncode:raise ValueError('Official governance Codec rejected source condition')
 finally:codec_input.unlink()
 if intent.get('environment')!='standard_cluster' or hashlib.sha256(freeze).hexdigest()!=intent['writerFreezeSha256']:raise ValueError('Exact live environment/freeze required')
 binding,authority=build_authority(intent['database'],strict_json(freeze.decode()),intent,ticket_kind='PBAC_HUMAN_POLICY_GOVERNANCE_LIFECYCLE_CHANGE_TICKET')
 if a.receipt.exists()or a.receipt.parent.stat().st_mode&0o077:raise ValueError('Fresh private receipt required')
 with MysqlTransaction(intent['database'])as tx:
  result=apply(tx,intent,before,authority);authority();tx.commit()
  output={'kind':'HUMAN_POLICY_GOVERNANCE_LIFECYCLE_EXECUTION_RECEIPT','status':'CONFIRMED','targetBinding':binding,'intentSha256':digest(intent),'sourceBeforeSha256':digest(before),'result':result,'runtimeUserImpersonated':False}
 fd=os.open(a.receipt,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600)
 with os.fdopen(fd,'w')as f:json.dump(output,f,indent=2);f.write('\n')
 print('Reviewed finite lifecycle committed; restricted receipt saved')
if __name__=='__main__':
 try:main()
 except Exception:
  print('GOVERNANCE_LIFECYCLE_NOT_CONFIRMED; reconcile exact UUID/source/audit/receipt before retry',file=sys.stderr);sys.exit(1)
