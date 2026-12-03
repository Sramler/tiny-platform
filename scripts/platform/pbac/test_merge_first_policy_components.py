import unittest,copy
from authority_snapshot import digest
from merge_first_policy_components import merge
from build_human_first_policy_candidate import coverage_manifest
class MergeTests(unittest.TestCase):
 def setUp(self):
  self.sources={k:'a'*64 for k in ('sourceSha256','sourceFenceSha256','workloadSourceSha256')}
  self.aggregation={'entries':[dict(targetAction='user:read',tenantId=None,actors=[7],conditionDocument='{"kind":"constant","value":true}')]}
  self.semantic={'entries':[dict(sourceRelationId=1,disposition='FINITE_NATIVE_EFFECTS')]}
  self.sources.update(relations={'permission':[dict(id=2,permission_code='user:read')],'role_permission':[dict(id=3,permission_id=2,tenant_id=None)]},fences={'conditions':[dict(role_permission_id=3,condition_document=self.aggregation['entries'][0]['conditionDocument'])]},lineage=[dict(source_relation_id=1,target_role_permission_id=3,target_action='user:read',scope_owner_id=0)])
  policy=dict(id='human-finite-source-0',scope={'kind':'PLATFORM','id':'platform'},action='user:read',resourceType='user',effect='ALLOW',condition={'kind':'all','conditions':[{'kind':'any','conditions':[{'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':'7'}}]},{'kind':'constant','value':True}]},obligations=[])
  self.component=dict(kind='HUMAN_FIRST_POLICY_FINITE_COMPONENT',candidate={'release':{'epoch':1,'policies':[policy],'platformConstraints':[]}},reviewedCapabilities=[{'policyId':policy['id'],'sourceKind':'USER','sourceRelationIds':[3],'finiteSubjectIds':['7']}],coverageManifest=coverage_manifest(self.aggregation,self.semantic,self.sources),**{k:self.sources[k] for k in ('sourceSha256','sourceFenceSha256','workloadSourceSha256')})
  self.constraints={'platformConstraints':[]};self.review=dict(kind='PBAC_FIRST_POLICY_COMPONENT_MERGE_REVIEW',approved=True,componentSha256=[digest(self.component)],platformConstraintSha256=digest(self.constraints),platformConstraintEvidenceSha256='b'*64,**{k:self.sources[k] for k in ('sourceSha256','sourceFenceSha256','workloadSourceSha256')})
 def invoke(self):return merge([self.component],self.constraints,self.review,self.sources,{}, {})
 def test_explicit_empty_constraint_review(self):self.assertFalse(self.invoke()['applyAllowed'])
 def test_wrong_source_rejected(self):self.component['sourceSha256']='c'*64;self.review['componentSha256']=[digest(self.component)];self.assertRaises(ValueError,self.invoke)
 def test_constraint_drift_rejected(self):self.constraints['platformConstraints']=[{'id':'unknown'}];self.assertRaises(ValueError,self.invoke)
 def test_no_constraint_review_rejected(self):del self.review['platformConstraintEvidenceSha256'];self.assertRaises(ValueError,self.invoke)
 def test_policy_collision_rejected(self):self.component['candidate']['release']['policies'].append(copy.deepcopy(self.component['candidate']['release']['policies'][0]));self.review['componentSha256']=[digest(self.component)];self.assertRaises(ValueError,self.invoke)
 def test_service_not_human_rejected(self):self.component['reviewedCapabilities'][0]['sourceKind']='WORKLOAD';self.review['componentSha256']=[digest(self.component)];self.assertRaises(ValueError,self.invoke)
 def test_missing_human_coverage_rejected(self):
  del self.component['coverageManifest'];self.review['componentSha256']=[digest(self.component)];self.assertRaises(ValueError,self.invoke)
 def test_resigned_false_disposition_rejected(self):
  manifest=self.component['coverageManifest'];manifest['manifest']['entries'][0]['disposition']='noActors';manifest['sha256']=digest(manifest['manifest']);self.review['componentSha256']=[digest(self.component)];self.assertRaises(ValueError,self.invoke)
 def test_coverage_retained_without_changing_policy_set(self):
  result=self.invoke();self.assertEqual(self.component['coverageManifest'],result['humanCoverage'][0]['coverageManifest']);self.assertEqual(self.component['candidate']['release']['policies'],result['candidate']['release']['policies']);self.assertEqual(self.component['reviewedCapabilities'],result['reviewedCapabilities'])
 def test_exclusion_evidence_survives_merge(self):
  self.semantic['entries'][0]['disposition']='PRESERVE_PHASE_ONLY';self.component['coverageManifest']=coverage_manifest(self.aggregation,self.semantic,self.sources);self.component['candidate']['release']['policies']=[];self.component['reviewedCapabilities']=[];self.review['componentSha256']=[digest(self.component)]
  result=self.invoke();self.assertEqual('semanticExcluded',result['humanCoverage'][0]['coverageManifest']['manifest']['entries'][0]['disposition']);self.assertEqual(self.semantic,result['humanCoverage'][0]['coverageManifest']['manifest']['semanticReview']);self.assertEqual([],result['candidate']['release']['policies'])
if __name__=='__main__':unittest.main()
