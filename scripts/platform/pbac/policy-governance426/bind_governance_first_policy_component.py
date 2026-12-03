"""Bind confirmed426 native current sources; never classify as415 conversion."""
import sys,json
from pathlib import Path
# Installed sibling module supplies the independent426 port.
from human_policy_governance import digest

def bind(plan,result,receipt,review,sources):
 if receipt.get('kind')!='NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT_EXECUTION_RECEIPT' or receipt.get('status')!='CONFIRMED' or receipt.get('result')!=result or receipt.get('planSha256')!=digest(plan):raise ValueError('Exact confirmed426 receipt required')
 if review.get('kind')!='GOVERNANCE_FIRST_POLICY_COMPONENT_REVIEW' or review.get('approved')is not True or review.get('planSha256')!=digest(plan)or review.get('receiptSha256')!=digest(receipt):raise ValueError('Independent full governance component review required')
 if receipt['targetBinding']['database']!=sources['database']:raise ValueError('Wrong current target')
 for key in('sourceSha256','sourceFenceSha256','workloadSourceSha256'):
  if review.get(key)!=sources.get(key):raise ValueError('Final combined postprovision source mismatch')
 generations={(x['source_kind'],x['source_id']):x['generation'] for x in sources['fences']['generations']}
 policies=[];caps=[];roles={r['id']:r for r in sources['relations']['role']};edges={r['id']:r for r in sources['relations']['role_permission']};conditions={r['role_permission_id']:r for r in sources['fences']['conditions']}
 for expected,entry in zip(plan['entries'],result['entries']):
  if str(entry['subjectId'])!=expected['subjectId'] or entry['governanceRole']!=expected['governanceRole']:raise ValueError('Governance original actor/role mismatch')
  role=roles.get(entry['roleId'])
  if not role or role['role_level']!='PLATFORM' or role['tenant_id']is not None or not role['enabled']:raise ValueError('Current independently provisioned role required')
  for kind,key in [('ROLE','roleId'),('ASSIGNMENT','assignmentId')]:
   if generations.get((kind,entry[key]))!=1:raise ValueError('Governance source generation changed')
  assignments=[x for x in sources['relations']['role_assignment']if x['id']==entry['assignmentId']and x['principal_type']=='USER'and x['principal_id']==entry['subjectId']and x['role_id']==entry['roleId']and x['scope_type']=='PLATFORM'and x['scope_id']is None and x['tenant_id']is None and x['status']=='ACTIVE']
  if len(assignments)!=1:raise ValueError('Current independent assignment required')
  for grant in entry['grants']:
   for kind in ('ROLE_PERMISSION','CONDITION'):
    if generations.get((kind,grant['relationId']))!=1:raise ValueError('Governance native source ABA detected')
   if generations.get(('PERMISSION',grant['permissionId']))!=grant['permissionGeneration']:raise ValueError('Permission generation changed')
   edge=edges.get(grant['relationId']);condition=conditions.get(grant['relationId']);intended=next(g for g in expected['grants']if g['action']==grant['action'])['conditionDocument']
   if not edge or edge['role_id']!=entry['roleId']or edge['permission_id']!=grant['permissionId']or edge['tenant_id']is not None or not condition:raise ValueError('Current explicit426 source absent')
   raw=condition['condition_document'];raw=json.loads(raw)if isinstance(raw,str)else raw
   if digest(raw)!=grant['conditionSha256']or raw!=intended:raise ValueError('Current governance source condition changed')
   pid='governance-'+expected['governanceRole'].lower()+'-'+grant['action'].split(':')[-1]
   policies.append({'id':pid,'scope':{'kind':'PLATFORM','id':'platform'},'action':grant['action'],'resourceType':grant['resourceType'],'effect':'ALLOW','condition':raw,'obligations':[]})
   caps.append({'policyId':pid,'sourceKind':'USER_CURRENT','sourceRelationIds':[grant['relationId']],'finiteSubjectIds':[expected['subjectId']],'semanticReviewSha256':digest(review)})
 from prepare_first_policy_intent import rebind_capabilities
 candidate={'schemaVersion':1,'release':{'epoch':1,'policies':policies,'platformConstraints':[]}}
 raw_review={'capabilities':caps};normalized=rebind_capabilities(raw_review,candidate,sources)
 return {'kind':'GOVERNANCE_FIRST_POLICY_FINITE_COMPONENT','sourceProvenance':{'kind':'INDEPENDENT_426_GOVERNANCE','planSha256':digest(plan),'receiptSha256':digest(receipt),'reviewSha256':digest(review)},'candidate':{'schemaVersion':1,'release':{'epoch':1,'policies':policies,'platformConstraints':[]}},'capabilityReview':raw_review,'reviewedCapabilities':normalized,**{k:sources[k]for k in('sourceSha256','sourceFenceSha256','workloadSourceSha256')}}
