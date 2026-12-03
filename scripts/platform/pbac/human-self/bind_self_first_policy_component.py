"""Bind only a committed SELF receipt to the one fresh post-provision authority snapshot. Never publish."""
import argparse,json,hashlib,sys
from pathlib import Path
from repo_paths import ROOT
sys.path.insert(0,str(ROOT/'scripts/platform/pbac'))
from atomic_conversion import strict_json
from build_first_release_self_contribution import contribution
from human_self_entitlement import digest
from prepare_first_policy_intent import private
from forward_authority_conversion import write_restricted

def bind(plan,receipt,sources,review):
 if receipt.get('status')!='CONFIRMED' or receipt.get('kind')!='NEW_HUMAN_SELF_ENTITLEMENT_EXECUTION_RECEIPT':raise ValueError('Actual committed SELF receipt required')
 result=receipt['result']
 if review.get('kind')!='SELF_FIRST_POLICY_COMPONENT_REVIEW' or review.get('approved')is not True or review.get('planSha256')!=digest(plan) or review.get('executionReceiptSha256')!=digest(receipt):raise ValueError('Explicit SELF component approval and exact original receipt required')
 for key in ('sourceSha256','sourceFenceSha256','workloadSourceSha256'):
  if review.get(key)!=sources.get(key) or not sources.get(key):raise ValueError('Exact fresh combined post-provision sources required')
 if receipt['targetBinding']['database']!=sources['database']:raise ValueError('SELF and final source database differ')
 c=contribution(plan,result)
 return {'kind':'SELF_FIRST_POLICY_FINITE_COMPONENT','candidate':{'schemaVersion':1,'release':{'epoch':1,'policies':c['policies'],'platformConstraints':[]}},'reviewedCapabilities':c['reviewedCapabilities'],**{k:sources[k]for k in ('sourceSha256','sourceFenceSha256','workloadSourceSha256')},'originalPlanSha256':digest(plan),'executionReceiptSha256':digest(receipt),'componentReviewSha256':digest(review),'applyAllowed':False}
if __name__=='__main__':
 p=argparse.ArgumentParser()
 for key in ('plan','receipt','sources','review','output'):p.add_argument('--'+key,type=Path,required=True)
 a=p.parse_args();read=lambda f:strict_json(private(f).decode());write_restricted(a.output,bind(read(a.plan),read(a.receipt),read(a.sources),read(a.review)))
