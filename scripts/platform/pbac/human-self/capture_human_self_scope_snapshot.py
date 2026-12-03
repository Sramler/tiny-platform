"""Restricted post-DDL exact scope evidence capture, only subjects explicitly in reviewed contexts."""
import argparse,json,hashlib,stat,sys
from pathlib import Path
from human_self_entitlement import snapshot_context,digest
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
from mysql_transaction import MysqlTransaction
from atomic_conversion import strict_json
from live_cutover_authority import build_authority

def private(p):
 if p.is_symlink() or not stat.S_ISREG(p.stat().st_mode) or p.stat().st_mode&0o077:raise ValueError('Private regular evidence required')
 return p.read_bytes()
def main():
 p=argparse.ArgumentParser(description=__doc__)
 for n in ('intent','freeze','reviewed-contexts','output'):p.add_argument('--'+n,type=Path,required=True)
 a=p.parse_args();intent=strict_json(private(a.intent).decode());freeze=private(a.freeze);review=strict_json(private(a.reviewed_contexts).decode())
 if intent['environment']!='standard_cluster' or hashlib.sha256(freeze).hexdigest()!=intent['writerFreezeSha256'] or hashlib.sha256(private(a.reviewed_contexts)).hexdigest()!=intent['contextReviewFileSha256']:raise ValueError('Exact fresh operational target/context review required')
 contexts=review['contexts']
 if len(contexts)!=8 or len({(c['subjectId'],c['scopeType'],c['scopeId']) for c in contexts})!=8:raise ValueError('Only the eight explicitly reviewed current contexts permitted')
 binding,authority=build_authority(intent['database'],strict_json(freeze.decode()),intent,ticket_kind='PBAC_HUMAN_SELF_ENTITLEMENT_CHANGE_TICKET')
 if a.output.exists() or a.output.parent.stat().st_mode&0o077:raise ValueError('New restricted snapshot required')
 with MysqlTransaction(intent['database']) as tx:
  own=tx.query('SELECT CONNECTION_ID(),@@server_uuid,DATABASE()')[0].split('\t');authority.bind_conversion_connection(int(own[0]),own[1]);authority()
  if own[1]!=intent['serverUuid'] or own[2]!=intent['database'] or tx.query('SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE')!=['0']:raise ValueError('Exact reviewed head0 target required')
  evidence=[snapshot_context(tx,c) for c in contexts];authority()
  # Read-only capture: rollback releases locks, no credential configuration/password/secret ever selected.
 out={'kind':'HUMAN_SELF_EXACT_POST_DDL_SCOPE_SNAPSHOT','database':intent['database'],'targetBinding':binding,'contextReviewFileSha256':intent['contextReviewFileSha256'],'contexts':evidence,'contextsSha256':digest(evidence),'applyAllowed':False}
 with a.output.open('x') as f:json.dump(out,f,indent=2);f.write('\n')
 a.output.chmod(0o600);print('Explicit eight-context scope evidence captured; restricted snapshot; no grant created')
if __name__=='__main__':
 try:main()
 except Exception:
  print('Human self scope capture rejected; no additional entitlement inferred',file=sys.stderr);sys.exit(1)
