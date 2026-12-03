import copy
import unittest
import tempfile
import json
from pathlib import Path
from unittest.mock import patch
from authority_snapshot import digest
from build_human_first_policy_candidate import coverage_manifest,validate_coverage,build,CoverageError,validate_coverage_manifest


class HumanFirstPolicyCoverageTest(unittest.TestCase):
 def setUp(self):
  self.a={'entries':[dict(targetAction='user:read',tenantId=None,actors=[7],conditionDocument='{"kind":"constant","value":true}')]}
  self.r={'entries':[dict(sourceRelationId=1,disposition='FINITE_NATIVE_EFFECTS')]}
  self.s=dict(relations={'permission':[dict(id=2,permission_code='user:read')],'role_permission':[dict(id=3,permission_id=2,tenant_id=None)]},fences={'conditions':[dict(role_permission_id=3,condition_document=self.a['entries'][0]['conditionDocument'])]},lineage=[dict(source_relation_id=1,target_role_permission_id=3,target_action='user:read',scope_owner_id=0)])
 def manifest(self):return coverage_manifest(self.a,self.r,self.s)
 def test_included_binds_all_inputs_and_has_stable_digest(self):
  result=self.manifest();self.assertEqual('included',result['manifest']['entries'][0]['disposition']);self.assertTrue(result['manifest']['complete']);self.assertEqual(digest(result['manifest']),result['sha256']);self.assertEqual(result,self.manifest())
  self.a['entries'][0]['actors']=[8];self.assertNotEqual(result['sha256'],self.manifest()['sha256'])
 def test_no_actors_is_explained_not_activated(self):
  self.a['entries'][0]['actors']=[];m=self.manifest()['manifest'];self.assertTrue(m['complete']);self.assertEqual('noActors',m['entries'][0]['disposition'])
 def test_phase_only_and_mixed_have_distinct_exclusions(self):
  self.r['entries'][0]['disposition']='PRESERVE_PHASE_ONLY';self.assertEqual('semanticExcluded',self.manifest()['manifest']['entries'][0]['disposition'])
  self.r['entries'].append(dict(sourceRelationId=4,disposition='FINITE_NATIVE_EFFECTS'));self.s['lineage'].append(dict(self.s['lineage'][0],source_relation_id=4));self.assertEqual('mixedExcluded',self.manifest()['manifest']['entries'][0]['disposition'])
 def test_unconsumed_conversion_target_fails_completeness(self):
  self.s['lineage'].append(dict(self.s['lineage'][0],target_role_permission_id=9));m=self.manifest()['manifest'];self.assertFalse(m['complete']);self.assertEqual(['unmatched'],m['convertedTargets'][-1]['dispositions'])
 def test_foreign_scope_lineage_cannot_explain_target(self):
  self.s['lineage'][0]['scope_owner_id']=7;self.assertFalse(self.manifest()['manifest']['complete'])
 def test_unknown_semantic_source_cannot_silently_exclude(self):
  self.r['entries']=[];self.assertEqual('unmatched',self.manifest()['manifest']['entries'][0]['disposition'])
 def test_self_separate_is_explicit(self):
  self.a['entries'][0]['targetAction']='user:self:read';self.s['relations']['permission'][0]['permission_code']='user:self:read';self.s['lineage'][0]['target_action']='user:self:read';self.assertEqual('selfSeparate',self.manifest()['manifest']['entries'][0]['disposition'])

 def test_validator_recomputes_instead_of_trusting_resigned_disposition(self):
  m=self.manifest();validate_coverage(m)
  m['manifest']['entries'][0]['disposition']='noActors';m['sha256']=digest(m['manifest'])
  with self.assertRaises(ValueError):validate_coverage(m)
 def test_build_refuses_unexplained_target_before_rebinding(self):
  self.s['lineage'].append(dict(self.s['lineage'][0],target_role_permission_id=9))
  with tempfile.TemporaryDirectory() as tmp:
   a=Path(tmp)/'aggregation.json';r=Path(tmp)/'review.json';a.write_text(json.dumps(self.a));r.write_text(json.dumps(self.r))
   with patch('build_human_first_policy_candidate.capture_sources',return_value=self.s),patch('build_human_first_policy_candidate.rebind_capabilities') as rebind:
    with self.assertRaises(CoverageError) as failure:build('tiny_web',{},a,r,{'operations':[]},{})
    self.assertFalse(failure.exception.manifest['manifest']['complete']);rebind.assert_not_called()

 def test_build_keeps_original_finite_allow_and_three_tuple_contract(self):
  self.s['lineage'][0]['command_id']='example-command'
  with tempfile.TemporaryDirectory() as tmp:
   a=Path(tmp)/'aggregation.json';r=Path(tmp)/'review.json';a.write_text(json.dumps(self.a));r.write_text(json.dumps(self.r))
   with patch('build_human_first_policy_candidate.capture_sources',return_value=self.s),patch('build_human_first_policy_candidate.rebind_capabilities',side_effect=lambda review,*args:review['capabilities']):
    result=build('tiny_web',{},a,r,{'operations':[dict(action='user:read',resource='user')]},{})
   self.assertEqual(3,len(result));candidate,caps,sources=result
   self.assertEqual('human-finite-source-0',candidate['release']['policies'][0]['id']);self.assertEqual(['7'],caps[0]['finiteSubjectIds'])
   component=dict(candidate=candidate,coverageManifest=sources['coverageManifest']);validate_coverage_manifest(component,self.s)
   candidate['release']['policies'][0]['condition']={'kind':'constant','value':True}
   with self.assertRaises(ValueError):validate_coverage_manifest(component,self.s)

 def test_resigned_fake_evidence_with_real_inventory_hash_is_rejected(self):
  fake=copy.deepcopy(self.s);fake['lineage'][0]['source_relation_id']=99
  review={'entries':[dict(sourceRelationId=99,disposition='PRESERVE_PHASE_ONLY')]}
  forged=coverage_manifest(self.a,review,fake)
  forged['manifest']['sourceInventorySha256']=digest(self.s);forged['sha256']=digest(forged['manifest'])
  validate_coverage(forged) # Internally coherent is insufficient without the actual capture.
  with self.assertRaisesRegex(ValueError,'actual capture'):validate_coverage_manifest({'coverageManifest':forged,'candidate':{'release':{'policies':[]}}},self.s)
 def test_duplicate_and_unknown_semantic_review_are_rejected(self):
  self.r['entries'].append(dict(self.r['entries'][0],disposition='PRESERVE_PHASE_ONLY'))
  with self.assertRaisesRegex(ValueError,'Duplicate'):self.manifest()
  self.r['entries']=self.r['entries'][:1];self.r['entries'][0]['disposition']='TYPO_ALLOW'
  with self.assertRaisesRegex(ValueError,'Unknown'):self.manifest()
 def test_other_scope_lineage_does_not_change_included_source_selection(self):
  self.s['lineage'].append(dict(self.s['lineage'][0],source_relation_id=99,scope_owner_id=7))
  m=self.manifest()['manifest'];self.assertTrue(m['complete']);self.assertEqual([1],m['entries'][0]['sourceRelationIds'])

if __name__=='__main__':unittest.main()
