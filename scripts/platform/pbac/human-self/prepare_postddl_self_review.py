"""Normalize exact freshly captured contexts with independently reviewed per-context actions/realms. No DB writes."""
import argparse,hashlib,sys
from datetime import datetime
from pathlib import Path
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
from atomic_conversion import strict_json
from prepare_first_policy_intent import private
from forward_authority_conversion import write_restricted
from human_self_entitlement import digest
from build_self_entitlement_plan import build

def normalize(original_raw,snapshot,decisions):
 original=strict_json(original_raw.decode())
 if snapshot.get('kind')!='HUMAN_SELF_EXACT_POST_DDL_SCOPE_SNAPSHOT' or snapshot.get('contextReviewFileSha256')!=hashlib.sha256(original_raw).hexdigest() or snapshot.get('contextsSha256')!=digest(snapshot['contexts']):raise ValueError('Exact fresh metadata capture and original context review required')
 key=lambda c:(c['subjectId'],c['scopeType'],c['scopeId'])
 expected={key(c) for c in original['contexts']};fresh={key(c):c for c in snapshot['contexts']};chosen={key(c):c for c in decisions['contexts']}
 if len(expected)!=8 or len(fresh)!=8 or len(chosen)!=8 or len(decisions['contexts'])!=8 or expected!=set(fresh) or expected!=set(chosen):raise ValueError('Exactly eight explicit original scopes, no additional human allowed')
 if decisions.get('kind')!='POST_DDL_SELF_ACTION_REALM_REVIEW' or decisions.get('approved')is not True or decisions.get('snapshotSha256')!=digest(snapshot):raise ValueError('Explicit fresh per-action realm review required')
 start=datetime.fromisoformat(decisions['startsAt'].replace('Z','+00:00'));end=datetime.fromisoformat(decisions['endsAt'].replace('Z','+00:00'))
 if start.tzinfo is None or end.tzinfo is None or not 0<(end-start).total_seconds()<=30*86400:raise ValueError('Explicit finite entitlement <=30 days required')
 contexts=[]
 for raw in original['contexts']:
  k=key(raw);e=fresh[k];d=chosen[k]
  if len(e['profile'])!=1 or (k[1]=='TENANT' and (len(e['membership'])!=1 or e['membership'][0]['status']!='ACTIVE' or e['membership'][0]['leftAt']is not None)):raise ValueError('Fresh effective profile/member evidence required')
  # snapshot_context rejects disabled humans/scopes before producing this signed review artifact;
  # never derive these flags from original pre408 UNKNOWN values.
  contexts.append({'subjectId':k[0],'scopeType':k[1],'scopeId':k[2],'currentHumanEnabled':True,'currentScopeEffective':True,'profileExists':True,'startsAt':decisions['startsAt'],'endsAt':decisions['endsAt'],'scopeProofSha256':digest(e),'actions':d['actions'],'actionEvidenceSha256':d['actionEvidenceSha256'],'reviewedCredentialRealms':d.get('reviewedCredentialRealms',[]),'sharedAcrossScopesConfirmed':d.get('sharedAcrossScopesConfirmed',False),'globalMaterialAndTargetScopePolicyProven':d.get('globalMaterialAndTargetScopePolicyProven',False)})
 review={'kind':'NEW_HUMAN_SELF_ENTITLEMENT','approved':True,'contexts':contexts,'originalContextReviewSha256':hashlib.sha256(original_raw).hexdigest(),'freshCaptureEnvelopeSha256':digest(snapshot),'actionRealmReviewSha256':digest(decisions)}
 return review,build(review),snapshot['contexts']
if __name__=='__main__':
 p=argparse.ArgumentParser()
 for n in ('original-contexts','snapshot','decisions','output-review','output-plan','output-array'):p.add_argument('--'+n,type=Path,required=True)
 a=p.parse_args();review,plan,array=normalize(private(a.original_contexts),strict_json(private(a.snapshot).decode()),strict_json(private(a.decisions).decode()))
 for path,value in ((a.output_review,review),(a.output_plan,plan),(a.output_array,array)):write_restricted(path,value)
