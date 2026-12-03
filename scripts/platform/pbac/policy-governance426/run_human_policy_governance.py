"""Restricted, independent human entitlement governance. No default enrollment, conversion or policy publication."""
import argparse,json,hashlib,stat,subprocess,sys
from pathlib import Path
from human_policy_governance import apply,digest
from atomic_conversion import strict_json
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
from mysql_transaction import MysqlTransaction
from live_cutover_authority import build_authority

def private(p):
 if p.is_symlink() or not stat.S_ISREG(p.stat().st_mode) or p.stat().st_mode&0o077 or p.stat().st_size>4*1024*1024:raise ValueError('Bounded private evidence required')
 return p.read_bytes()
def validate_frozen_runtime(runtime,manifest,classpath_file,cp):
 base=runtime.parent
 if base.is_symlink():raise ValueError('Symlink runtime root rejected')
 base=base.resolve()
 if classpath_file.resolve()!=base/'classpath' or classpath_file.is_symlink():raise ValueError('Frozen classpath file must be bundle owned')
 items=manifest['files'];expected={v['relativePath']:v['sha256'] for v in items}
 if len(expected)!=len(items):raise ValueError('Duplicate runtime manifest path')
 exclusions={runtime.resolve(),classpath_file.resolve()};actual=set()
 for f in base.rglob('*'):
  if f.is_symlink():raise ValueError('Symlink frozen directory or file rejected')
  if not f.resolve().is_relative_to(base):raise ValueError('Frozen runtime escape')
  if f.is_file() and f.resolve() not in exclusions:actual.add(str(f.relative_to(base)))
  elif not f.is_file() and not f.is_dir():raise ValueError('Nonregular frozen runtime entry')
 if set(expected)!=actual:raise ValueError('Frozen runtime whole file set changed')
 for name,sha in expected.items():
  f=base/name
  if Path(name).is_absolute() or not f.resolve().is_relative_to(base) or not f.is_file() or hashlib.sha256(f.read_bytes()).hexdigest()!=sha:raise ValueError('Runtime implementation or resource changed')
 if not cp or '\n' in cp or hashlib.sha256(cp.encode()).hexdigest()!=manifest['classpathContentSha256']:raise ValueError('Exact immutable official-codec CP required')
 roots=[]
 for entry in cp.split(':'):
  f=Path(entry)
  if not f.is_absolute() or f.is_symlink() or not f.exists() or not f.resolve().is_relative_to(base):raise ValueError('Classpath missing or outside frozen runtime')
  if f.is_file() and str(f.resolve().relative_to(base)) not in expected:raise ValueError('Classpath file not frozen')
  if f.is_dir():roots.append(f.resolve())
 if not any(str((r/'ValidateHumanPolicyGovernancePlan.class').relative_to(base)) in expected for r in roots):raise ValueError('Official GOVERNANCE codec bridge must be frozen in classroot')
 return cp

REQUIRED_IMPLEMENTATION_PATHS = frozenset(('deploy/standard_cluster/business_database.py', 'deploy/standard_cluster/verify-pbac-components.py', 'scripts/platform/pbac/atomic_conversion.py', 'scripts/platform/pbac/authority_snapshot.py', 'scripts/platform/pbac/carrier_formula.py', 'scripts/platform/pbac/condition_compaction.py', 'scripts/platform/pbac/condition_projection.py', 'scripts/platform/pbac/definition_ownership_fence.py', 'scripts/platform/pbac/first_policy_publication.py', 'scripts/platform/pbac/forward_authority_conversion.py', 'scripts/platform/pbac/human-self/build_self_entitlement_plan.py', 'scripts/platform/pbac/human-self/human_self_entitlement.py', 'scripts/platform/pbac/human-self/repo_paths.py', 'scripts/platform/pbac/legacy_payload_governance.py', 'scripts/platform/pbac/live_cutover_authority.py', 'scripts/platform/pbac/merge_first_policy_components.py', 'scripts/platform/pbac/mysql_transaction.py', 'scripts/platform/pbac/navigation_conversion.py', 'scripts/platform/pbac/navigation_semantic_fence.py', 'scripts/platform/pbac/policy-governance426/ValidateHumanPolicyGovernancePlan.java', 'scripts/platform/pbac/policy-governance426/bind_governance_first_policy_component.py', 'scripts/platform/pbac/policy-governance426/human_policy_governance.py', 'scripts/platform/pbac/policy-governance426/repo_paths.py', 'scripts/platform/pbac/policy-governance426/run_human_policy_governance.py', 'scripts/platform/pbac/prepare_first_policy_intent.py', 'scripts/platform/pbac/scheduling_self_projection.py', 'scripts/platform/pbac/source_condition_inventory.py', 'scripts/platform/pbac/structural_directory_governance.py', 'tiny-platform-boot/src/main/resources/db/changelog/426-human-policy-governance-entitlement.yaml'))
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

def validate_java(intent):
 executable=Path(intent['javaExecutable']);expected=intent.get('javaExecutableSha256')
 if not executable.is_absolute()or executable.is_symlink()or executable.resolve(strict=True)!=executable or not executable.is_file()or not executable.stat().st_mode&0o111:raise ValueError('Explicit real executable Java path required')
 if not isinstance(expected,str)or len(expected)!=64 or hashlib.sha256(executable.read_bytes()).hexdigest()!=expected:raise ValueError('Reviewed Java executable bytes changed')
 return str(executable)

def main():
 p=argparse.ArgumentParser(description=__doc__)
 for name in ('intent','freeze','plan','snapshot','schemas','receipt','codec-classpath'):p.add_argument('--'+name,type=Path,required=True)
 a=p.parse_args();intent=strict_json(private(a.intent).decode());freeze=private(a.freeze);plan=strict_json(private(a.plan).decode());snapshot=strict_json(private(a.snapshot).decode());schemas=strict_json(private(a.schemas).decode())
 validate_implementation(intent)
 java_executable=validate_java(intent)
 if intent['environment']!='standard_cluster' or intent['kind']!='PBAC_HUMAN_POLICY_GOVERNANCE_CHANGE_TICKET':raise ValueError('Exact independent live ticket required')
 if hashlib.sha256(freeze).hexdigest()!=intent['writerFreezeSha256'] or hashlib.sha256(private(a.schemas)).hexdigest()!=intent['schemaFileSha256']:raise ValueError('Fresh freeze/schema evidence drift')
 if digest(plan)!=intent['planSha256'] or digest(snapshot)!=intent['snapshotSha256']:raise ValueError('Exact reviewed plan and fresh postDDL scope evidence required')
 # The codec runtime must come from the final separately verified immutable maintenance bundle,
 # whose manifest is pinned by the ticket. Do not accept mutable arbitrary classpath directories.
 runtime=Path(intent['runtimeManifest']);raw=private(runtime)
 if hashlib.sha256(raw).hexdigest()!=intent['runtimeManifestSha256']:raise ValueError('Reviewed runtime manifest changed')
 manifest=strict_json(raw.decode());base=runtime.parent.resolve();cp=private(a.codec_classpath).decode().strip()
 if '\n' in cp or hashlib.sha256(cp.encode()).hexdigest()!=manifest['classpathContentSha256']:raise ValueError('Exact immutable official-codec CP required')
 validate_frozen_runtime(runtime,manifest,a.codec_classpath,cp)
 result=subprocess.run([java_executable,'-cp',cp,'ValidateHumanPolicyGovernancePlan',str(a.plan.resolve()),str(a.schemas.resolve()),intent['schemaFileSha256']],capture_output=True)
 if result.returncode:raise ValueError('Official codec rejected governance grant candidate')
 binding,authority=build_authority(intent['database'],strict_json(freeze.decode()),intent,ticket_kind='PBAC_HUMAN_POLICY_GOVERNANCE_CHANGE_TICKET')
 if intent['serverUuid']!=binding['serverUuid']:raise ValueError('Wrong reviewed server')
 if a.receipt.exists() or a.receipt.parent.stat().st_mode&0o077:raise ValueError('Fresh restricted receipt required')
 with MysqlTransaction(intent['database']) as tx:
  outcome=apply(tx,intent,plan,snapshot,schemas,authority);authority();tx.commit()
  output={'kind':'NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT_EXECUTION_RECEIPT','status':'CONFIRMED','intentSha256':digest(intent),'targetBinding':binding,'result':outcome,'planSha256':digest(plan),'snapshotSha256':digest(snapshot),'sourceKind':'NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT','not417Conversion':True,'policyPublished':False}
 fd=a.receipt.open('x');a.receipt.chmod(0o600)
 with fd:json.dump(output,fd,indent=2);fd.write('\n')
 print('Reviewed finite human policy governance entitlement committed; restricted receipt saved')
if __name__=='__main__':
 try:main()
 except Exception:
  print('GOVERNANCE_ENTITLEMENT_NOT_CONFIRMED; reconcile original UUID and atomic source/audit/receipt before retry; diagnostics suppressed',file=sys.stderr);sys.exit(1)
