"""Restricted, independent human entitlement governance. No default enrollment, conversion or policy publication."""
import argparse,json,hashlib,stat,subprocess,sys
from pathlib import Path
from human_self_entitlement import apply,digest,snapshot_context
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
 if not any(str((r/'ValidateHumanSelfPlan.class').relative_to(base)) in expected for r in roots):raise ValueError('Official SELF codec bridge must be frozen in classroot')
 return cp
def main():
 p=argparse.ArgumentParser(description=__doc__)
 for name in ('intent','freeze','plan','snapshot','schemas','receipt','codec-classpath'):p.add_argument('--'+name,type=Path,required=True)
 a=p.parse_args();intent=strict_json(private(a.intent).decode());freeze=private(a.freeze);plan=strict_json(private(a.plan).decode());snapshot=strict_json(private(a.snapshot).decode());schemas=strict_json(private(a.schemas).decode())
 implementation=Path(intent['implementationManifest']);implementation_raw=private(implementation)
 if hashlib.sha256(implementation_raw).hexdigest()!=intent['implementationManifestSha256']:raise ValueError('Reviewed implementation manifest changed')
 for item in strict_json(implementation_raw.decode())['files']:
  f=implementation.parent/item['relativePath']
  if f.is_symlink() or not f.resolve().is_relative_to(implementation.parent.resolve()) or hashlib.sha256(f.read_bytes()).hexdigest()!=item['sha256']:raise ValueError('Reviewed self writer implementation changed')
 if intent['environment']!='standard_cluster' or intent['kind']!='PBAC_HUMAN_SELF_ENTITLEMENT_CHANGE_TICKET':raise ValueError('Exact independent live ticket required')
 if hashlib.sha256(freeze).hexdigest()!=intent['writerFreezeSha256'] or hashlib.sha256(private(a.schemas)).hexdigest()!=intent['schemaFileSha256']:raise ValueError('Fresh freeze/schema evidence drift')
 if digest(plan)!=intent['planSha256'] or digest(snapshot)!=intent['snapshotSha256']:raise ValueError('Exact reviewed plan and fresh postDDL scope evidence required')
 # The codec runtime must come from the final separately verified immutable maintenance bundle,
 # whose manifest is pinned by the ticket. Do not accept mutable arbitrary classpath directories.
 runtime=Path(intent['runtimeManifest']);raw=private(runtime)
 if hashlib.sha256(raw).hexdigest()!=intent['runtimeManifestSha256']:raise ValueError('Reviewed runtime manifest changed')
 manifest=strict_json(raw.decode());base=runtime.parent.resolve();cp=private(a.codec_classpath).decode().strip()
 if '\n' in cp or hashlib.sha256(cp.encode()).hexdigest()!=manifest['classpathContentSha256']:raise ValueError('Exact immutable official-codec CP required')
 validate_frozen_runtime(runtime,manifest,a.codec_classpath,cp)
 result=subprocess.run([intent['javaExecutable'],'-cp',cp,'ValidateHumanSelfPlan',str(a.plan.resolve()),str(a.schemas.resolve()),intent['schemaFileSha256']],capture_output=True)
 if result.returncode:raise ValueError('Official codec rejected self grant candidate')
 binding,authority=build_authority(intent['database'],strict_json(freeze.decode()),intent,ticket_kind='PBAC_HUMAN_SELF_ENTITLEMENT_CHANGE_TICKET')
 if intent['serverUuid']!=binding['serverUuid']:raise ValueError('Wrong reviewed server')
 if a.receipt.exists() or a.receipt.parent.stat().st_mode&0o077:raise ValueError('Fresh restricted receipt required')
 with MysqlTransaction(intent['database']) as tx:
  outcome=apply(tx,intent,plan,snapshot,schemas,authority);authority();tx.commit()
  output={'kind':'NEW_HUMAN_SELF_ENTITLEMENT_EXECUTION_RECEIPT','status':'CONFIRMED','intentSha256':digest(intent),'targetBinding':binding,'result':outcome,'not417Conversion':True,'policyPublished':False}
 fd=a.receipt.open('x');a.receipt.chmod(0o600)
 with fd:json.dump(output,fd,indent=2);fd.write('\n')
 print('Reviewed finite human self entitlement committed; restricted receipt saved')
if __name__=='__main__':
 try:main()
 except Exception:
  print('SELF_ENTITLEMENT_NOT_CONFIRMED; reconcile original UUID and atomic source/audit/receipt before retry; diagnostics suppressed',file=sys.stderr);sys.exit(1)
