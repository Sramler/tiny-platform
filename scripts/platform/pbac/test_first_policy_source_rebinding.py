import unittest,copy
from prepare_first_policy_intent import rebind_capabilities
from authority_snapshot import digest
class FirstPolicySourceRebindingTest(unittest.TestCase):
 def setUp(self):
  self.command='00000000-0000-0000-0000-000000000001'
  self.policy={'release':{'policies':[dict(id='p',effect='ALLOW',action='platform:user:read',scope={'kind':'PLATFORM','id':'platform'})]}}
  self.source=dict(database='tiny_web',conversionReceipts=[dict(command_id=self.command,database_name='tiny_web')],lineage=[dict(command_id=self.command,source_relation_id=1,target_role_permission_id=663,target_action='platform:user:read',scope_owner_id=0,target_generation=1,condition_sha256=digest({'kind':'constant','value':True}))],relations={'role_permission':[{'id':663}]},fences={'generations':[{'source_kind':'ROLE_PERMISSION','source_id':663,'generation':1}],'conditions':[{'role_permission_id':663,'condition_document':'{"kind":"constant","value":true}'}]})
  self.review={'capabilities':[dict(policyId='p',sourceKind='USER_CONVERTED',sourceRelationIds=[1],finiteSubjectIds=['7'],semanticReviewSha256='a'*64,conversionCommandId=self.command)]}
 def test_original_id_maps_only_exact_committed_action_and_scope(self):
  proof=rebind_capabilities(self.review,self.policy,self.source)[0];self.assertEqual([663],proof['sourceRelationIds']);self.assertEqual('USER',proof['sourceKind'])
 def test_old_id_never_falls_back_to_same_current_number(self):
  self.source['lineage']=[]
  with self.assertRaises(ValueError):rebind_capabilities(self.review,self.policy,self.source)
 def test_foreign_scope_or_action_cannot_supply_source(self):
  for field,value in [('scope_owner_id',11),('target_action','platform:user:update')]:
   source=copy.deepcopy(self.source);source['lineage'][0][field]=value
   with self.assertRaises(ValueError):rebind_capabilities(self.review,self.policy,source)
 def test_native_source_aba_or_condition_change_rejected(self):
  source=copy.deepcopy(self.source);source['fences']['generations'][0]['generation']=2
  with self.assertRaises(ValueError):rebind_capabilities(self.review,self.policy,source)
  source=copy.deepcopy(self.source);source['fences']['conditions'][0]['condition_document']='{"kind":"constant","value":false}'
  with self.assertRaises(ValueError):rebind_capabilities(self.review,self.policy,source)
 def test_other_database_receipt_rejected(self):
  self.source['conversionReceipts'][0]['database_name']='other'
  with self.assertRaises(ValueError):rebind_capabilities(self.review,self.policy,self.source)
 def test_ambiguous_source_kind_rejected(self):
  self.review['capabilities'][0]['sourceKind']='USER'
  with self.assertRaises(ValueError):rebind_capabilities(self.review,self.policy,self.source)
if __name__=='__main__':unittest.main()
