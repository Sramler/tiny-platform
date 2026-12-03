import unittest
from condition_compaction import compact,source_union,required_fact_union
class CompactionTests(unittest.TestCase):
 def test_same_operator_only_and_duplicate_leaves(self):
  a={'kind':'equal','attribute':{'namespace':'RESOURCE','name':'id'},'expected':{'kind':'text','value':'7'}}
  b={'kind':'not','condition':a}
  self.assertEqual(compact({'kind':'any','conditions':[a,{'kind':'any','conditions':[a,b]}]}),{'kind':'any','conditions':[a,b]})
 def test_keeps_and_branches_and_native_constraints(self):
  a={'kind':'constant','value':True};b={'kind':'constant','value':False};branch={'kind':'all','conditions':[a,b]}
  self.assertEqual(compact({'kind':'any','conditions':[branch,a]}),{'kind':'any','conditions':[compact(branch),a]})
 def test_does_not_create_true_false_or_rewrite_unknown(self):
  leaf={'kind':'same','left':{'namespace':'SUBJECT','name':'id'},'right':{'namespace':'RESOURCE','name':'creatorId'}}
  self.assertEqual(compact({'kind':'all','conditions':[leaf,leaf]}),leaf)
 def test_empty_connective_is_rejected(self):
  with self.assertRaises(ValueError):compact({'kind':'any','conditions':[]})
 def test_source_union_keeps_each_unknown_veto(self):
  a={'kind':'equal','attribute':{'namespace':'RESOURCE','name':'id'},'expected':{'kind':'text','value':'7'}}
  b={'kind':'constant','value':True}
  result=source_union([a,b])
  self.assertEqual(result['kind'],'all')
  self.assertIn(compact({'kind':'any','conditions':[a,{'kind':'not','condition':a}]}),result['conditions'])
 def test_navigation_knownness_keeps_registered_type(self):
  a={'kind':'equal','attribute':{'namespace':'RESOURCE','name':'id'},'expected':{'kind':'text','value':'7'}}
  result=required_fact_union([a,{'kind':'constant','value':True}],{'RESOURCE.id':'TEXT'})
  self.assertEqual(result['kind'],'all')
  guards=[c for c in result['conditions'] if c.get('kind')=='any' and any(x.get('kind')=='not' for x in c['conditions'])]
  self.assertEqual(len(guards),1)
  self.assertEqual(guards[0]['conditions'][0]['expected']['kind'],'text')
  with self.assertRaises(ValueError):required_fact_union([a],{})
if __name__=='__main__':unittest.main()
