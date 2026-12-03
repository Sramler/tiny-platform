"""Finite USER_CURRENT contribution for explicit reviewed human self grants; never publishes."""
from human_self_entitlement import digest

def contribution(plan,result):
 by={(c['subjectId'],c['scopeType'],c['scopeId']):c for c in plan['entries']};policies=[];proofs=[]
 for entry in result['entries']:
  key=(str(entry['subjectId']),entry['scopeType'],None if entry['scopeId'] is None else str(entry['scopeId']));context=by[key];grants={g['action']:g for g in context['grants']}
  for grant in entry['grants']:
   source=grants[grant['action']]
   if digest(source['conditionDocument'])!=grant['conditionSha256']:raise ValueError('Original receipt condition mismatch')
   id='human-self-'+str(entry['assignmentId'])+'-'+str(grant['relationId'])
   policies.append({'id':id,'scope':{'kind':entry['scopeType'],'id':'platform' if entry['scopeId'] is None else str(entry['scopeId'])},'action':grant['action'],'resourceType':source['resourceType'],'effect':'ALLOW','condition':source['conditionDocument'],'obligations':[]})
   proofs.append({'policyId':id,'sourceKind':'USER','sourceRelationIds':[grant['relationId']],'finiteSubjectIds':[str(entry['subjectId'])],'semanticReviewSha256':context['actionEvidenceSha256'][grant['action']]})
 return {'kind':'REVIEWED_HUMAN_SELF_USER_CURRENT_CONTRIBUTION','not417Conversion':True,'applyAllowed':False,'requiresFreshPostProvisionCaptureAndFirstReleaseApproval':True,'policies':policies,'reviewedCapabilities':proofs,'originalEntitlementResultSha256':digest(result),'originalPlanSha256':digest(plan)}
