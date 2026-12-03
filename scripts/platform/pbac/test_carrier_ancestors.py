import unittest
from carrier_formula import validate_menu_ancestors
class AncestorsTests(unittest.TestCase):
 def fixture(self):return {'menu':[{'id':1,'tenant_id':11,'enabled':True,'parent_id':None},{'id':2,'tenant_id':11,'enabled':True,'parent_id':1}]}
 def test_retired_parent_blocks_live_child(self):
  with self.assertRaises(ValueError):validate_menu_ancestors(self.fixture(),[{'namespace':'menu','carrierId':1,'disposition':'FALSE_DISABLE_REQUIRED'},{'namespace':'menu','carrierId':2,'disposition':'CONDITIONAL'}])
 def test_entire_retired_branch_and_live_parent(self):
  validate_menu_ancestors(self.fixture(),[{'namespace':'menu','carrierId':1,'disposition':'FALSE_DISABLE_REQUIRED'},{'namespace':'menu','carrierId':2,'disposition':'FALSE_DISABLE_REQUIRED'}]);validate_menu_ancestors(self.fixture(),[])
 def test_scope_and_cycle_block(self):
  f=self.fixture();f['menu'][0]['tenant_id']=None
  with self.assertRaises(ValueError):validate_menu_ancestors(f,[])
  f=self.fixture();f['menu'][0]['parent_id']=2
  with self.assertRaises(ValueError):validate_menu_ancestors(f,[])
if __name__=='__main__':unittest.main()
