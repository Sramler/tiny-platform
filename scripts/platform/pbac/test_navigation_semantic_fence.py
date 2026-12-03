import copy,unittest
from authority_snapshot import digest
from navigation_semantic_fence import verify

class Transaction:
    def __init__(self,sequence):self.sequence=sequence
    def query(self,sql):return [str(self.sequence)]

class NavigationSemanticFenceTest(unittest.TestCase):
    def setUp(self):
        menu=dict(id=17,tenant_id=21,resource_level='TENANT',path='/owned-page',type=1)
        self.snapshot=dict(menu=[menu],menu_permission_requirement=[dict(menu_id=17,permission_id=3,negated=False,requirement_group=0)])
        self.fence=dict(sourceSha256=digest(self.snapshot),semanticEvidenceSha256='a'*64,snapshot=self.snapshot)
    def test_forward_requirements_do_not_reinterpret_original_finite_visibility(self):
        current=copy.deepcopy(self.snapshot);current['menu_permission_requirement'][0]['permission_id']=44
        self.assertEqual(self.snapshot,verify(Transaction(18),self.fence,current))
    def test_changed_page_scope_or_kind_cannot_reuse_old_finite_allow(self):
        for key,value in [('path','/different-page'),('tenant_id',22),('resource_level','PLATFORM'),('type',0)]:
            current=copy.deepcopy(self.snapshot);current['menu'][0][key]=value
            with self.assertRaises(ValueError):verify(Transaction(18),self.fence,current)
    def test_removed_id_requires_monotone_database_allocation(self):
        current=dict(menu=[],menu_permission_requirement=[])
        with self.assertRaises(ValueError):verify(Transaction(17),self.fence,current)
        self.assertEqual(self.snapshot,verify(Transaction(18),self.fence,current))
    def test_source_snapshot_mutation_does_not_gain_visibility(self):
        mutated=copy.deepcopy(self.fence);mutated['snapshot']['menu'][0]['id']=99
        with self.assertRaises(ValueError):verify(Transaction(100),mutated,self.snapshot)
