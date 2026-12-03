import copy,unittest
from authority_snapshot import digest,parse_snapshot
from test_authority_snapshot import capture,row
from forward_conversion_gate import evaluate,WORKFLOW_ADDITIONAL
from mapping_backlog import GROUPS
class ForwardConversionGateTest(unittest.TestCase):
 def setUp(self):
  self.a='workflow:platform:config-change:approve';self.s=parse_snapshot(capture({'permission':[row('permission',id=2,tenant_id=None,permission_code=self.a,enabled=1)],'role':[row('role',id=3,tenant_id=None,role_level='PLATFORM',enabled=1)],'role_permission':[row('role_permission',id=4,tenant_id=None,role_id=3,permission_id=2)]}));self.s.update(environment='test',database='owned_fixture');self.c={'schemaVersion':1,'operations':[{'action':self.a,'resource':'workflow-business-request'}]};self.e=sorted(set(GROUPS['workflow-business-delegation']['requires'])|set(WORKFLOW_ADDITIONAL));self.p={'schemaVersion':1,'status':'CANDIDATE_ONLY','rules':[{'sourceAction':self.a,'sourceScope':'PLATFORM','targetActions':[self.a],'group':'workflow-business-delegation','requiredEvidence':self.e}]};self.r={'schemaVersion':1,'sourceSha256':self.s['sourceSha256'],'catalogSha256':digest(self.c),'candidateSha256':digest(self.p),'reviews':[]}
 def approve(self):self.r['reviews']=[{'sourceAction':self.a,'sourceScope':'PLATFORM','completeTargetActions':[self.a],'semanticReviewSha256':'a'*64,'evidence':{k:{'status':'PASS','owner':'synthetic-test-only','artifactSha256':'b'*64} for k in self.e}}]
 def runGate(self):return evaluate(self.s,self.c,self.p,self.r)
 def test_unreviewed_retains_gap(self):
  x=self.runGate();self.assertEqual([2],x['assessment']['missingPermissionIds']);self.assertFalse(x['cutoverReady'])
 def test_each_missing_or_pending_evidence_blocks(self):
  for key in self.e:
   for invalid in (None,{'status':'PENDING','owner':'owner','artifactSha256':'b'*64},{'status':'PASS','owner':'','artifactSha256':'b'*64}):
    self.approve();self.r['reviews'][0]['evidence'][key]=invalid
    with self.subTest(key=key,invalid=invalid):self.assertEqual([2],self.runGate()['assessment']['missingPermissionIds'])
 def test_fixture_review_preserves_relation_and_false_cutover(self):
  self.approve();x=self.runGate();self.assertEqual(4,x['assessment']['mappedEdges'][0]['sourceRelationId']);self.assertFalse(x['cutoverReady']);self.assertFalse(x['assessment']['cutoverReady'])
 def test_wrong_scope_review_rejected(self):
  self.approve();self.r['reviews'][0]['sourceScope']='TENANT'
  with self.assertRaises(ValueError):self.runGate()
 def test_source_catalog_candidate_drift(self):
  for k in ('sourceSha256','catalogSha256','candidateSha256'):
   old=copy.deepcopy(self.r);self.r[k]='f'*64
   with self.subTest(key=k),self.assertRaises(ValueError):self.runGate()
   self.r=old
 def test_future_action_never_added(self):
  self.approve();self.c['operations'].append({'action':'workflow:platform:config-change:manage','resource':'workflow-business-request'});self.r['catalogSha256']=digest(self.c);self.assertEqual([self.a],self.runGate()['mapping']['entries'][0]['targetActions'])
 def test_partial_extra_and_duplicate_complete_set_rejected(self):
  self.approve()
  for targets in ([],[self.a,self.a],[self.a,'platform:config:publish']):
   self.r['reviews'][0]['completeTargetActions']=targets
   with self.subTest(targets=targets),self.assertRaises(ValueError):self.runGate()
 def test_candidate_cannot_omit_required_fences(self):
  for k in ('cancel-terminal-receipt','original-document3-material-fence'):
   p=copy.deepcopy(self.p);p['rules'][0]['requiredEvidence'].remove(k);r=copy.deepcopy(self.r);r['candidateSha256']=digest(p)
   with self.subTest(key=k),self.assertRaises(ValueError):evaluate(self.s,self.c,p,r)
 def test_phase_does_not_grant_domain_effect(self):
  p=copy.deepcopy(self.p);p['rules'][0]['targetActions']=['platform:config:publish'];c=copy.deepcopy(self.c);c['operations'].append({'action':'platform:config:publish','resource':'config'});r=copy.deepcopy(self.r);r['catalogSha256']=digest(c);r['candidateSha256']=digest(p)
  with self.assertRaises(ValueError):evaluate(self.s,c,p,r)
 def test_old_catalog_cannot_certify_unregistered_workflow(self):
  self.c['operations']=[];self.r['catalogSha256']=digest(self.c)
  with self.assertRaises(ValueError):self.runGate()
 def test_invalid_typed_target_and_requirement_rejects(self):
  for field,value in (('targetActions',[True]),('targetActions',[{}]),('requiredEvidence',[True]),('requiredEvidence',{})):
   p=copy.deepcopy(self.p);p['rules'][0][field]=value;r=copy.deepcopy(self.r);r['candidateSha256']=digest(p)
   with self.subTest(field=field,value=value),self.assertRaises(ValueError):evaluate(self.s,self.c,p,r)
 def test_duplicate_source_and_unproposed_review_rejects(self):
  p=copy.deepcopy(self.p);p['rules'].append(copy.deepcopy(p['rules'][0]));r=copy.deepcopy(self.r);r['candidateSha256']=digest(p)
  with self.assertRaises(ValueError):evaluate(self.s,self.c,p,r)
  self.approve();self.r['reviews'].append({**self.r['reviews'][0],'sourceAction':'workflow:platform:config-change:manage'})
  with self.assertRaises(ValueError):self.runGate()

 def test_tenant_composite_source_cannot_acquire_platform_governance(self):
  p=copy.deepcopy(self.p);r=copy.deepcopy(self.r);c=copy.deepcopy(self.c);c['operations'].append({'action':'platform:tenant:create','resource':'tenant-provision'});p['rules'][0].update(sourceAction='system:tenant:create',sourceScope='TENANT',group='tenant-provisioning',targetActions=['platform:tenant:create'],requiredEvidence=GROUPS['tenant-provisioning']['requires']+['source-condition-and-validity-no-expansion-review']);r['catalogSha256']=digest(c);r['candidateSha256']=digest(p)
  with self.assertRaises(ValueError):evaluate(self.s,c,p,r)
