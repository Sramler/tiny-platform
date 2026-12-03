import unittest
from resource_dependency_pruning import plan, generate, baseline_pairs, introduced_by_463


class ParentPruningTest(unittest.TestCase):
    def setUp(self):
        self.owner = dict(type='MENU',level='PLATFORM',tenantId=None,path='/users')
        self.menu = dict(id=1,type=1,level='PLATFORM',tenantId=None,path='/users',enabled=1,revision=3)
        self.api = dict(id=2,level='PLATFORM',tenantId=None,method='POST',uri='/users',enabled=1)
        self.child = dict(id=3,level='PLATFORM',tenantId=None,pagePath='/users',parentMenuId=1,actionKey='create',enabled=1)
        self.edge = dict(type='MENU',ownerId=1,apiEndpointId=2)
        self.child_edge = dict(type='UI_ACTION',ownerId=3,apiEndpointId=2)
        self.ref = dict(method='POST',uri='/users',classification='child-owned',childActionKeys=['create'],reason='Source reviewed handler')
        self.manifest = dict(schemaVersion=1,owners=[dict(owner=self.owner,retainApis=[],removeOnlyIfIntroducedBy463=[self.ref],evidence=['scripts/platform/resource_dependency_pruning.py'])])
        self.introduced = [dict(level='PLATFORM',tenantId=None,path='/users',method='POST',uri='/users')]

    def audit(self, protected=set(), introduced=None, child_edges=True):
        return plan([self.manifest],[self.menu],[self.child],[self.api],[self.edge]+([self.child_edge] if child_edges else []),self.introduced if introduced is None else introduced,protected)

    def test_requires_child_proof(self):
        self.assertEqual(1,len(self.audit()['remove']))
        self.assertEqual('child_dependency_not_proven',self.audit(child_edges=False)['errors'][0]['error'])

    def test_baseline_and_custom_edges_preserved(self):
        protected=baseline_pairs([self.menu],[self.api],[self.edge])
        self.assertEqual('pre463_baseline',self.audit(protected=protected)['preserved'][0]['reason'])
        self.assertEqual('not_introduced_by_463',self.audit(introduced=[])['preserved'][0]['reason'])

    def test_generated_changes_have_receipt_and_only_dependency_delete(self):
        doc=generate(self.audit())
        sql=doc['databaseChangeLog'][1]['changeSet']['changes'][0]['sql']['sql']
        self.assertIn('original_document',sql)
        self.assertIn('BINARY r.migration_id=BINARY',sql)
        self.assertIn('WHERE BINARY migration_id=BINARY',sql)
        self.assertIn('DELETE d FROM menu_api_dependency',sql)
        for forbidden in ('DELETE FROM ui_action','role_permission','role_assignment','role_navigation_grant','UPDATE user'):
            self.assertNotIn(forbidden,sql)
        self.assertIn('m.dependency_revision=m.dependency_revision+1',sql)
        self.assertIn("m.resource_level='TENANT' AND m.tenant_id IS NOT NULL",sql)

    def test_wrong_scope_child_not_accepted(self):
        self.child['tenantId']=7;self.child['level']='TENANT'
        self.assertEqual('child_dependency_not_proven',self.audit()['errors'][0]['error'])

    def test_explicit_wrong_attribution_still_needs_source_proof(self):
        self.ref['classification']='incorrectly-attributed'
        self.ref['childActionKeys']=[]
        self.assertEqual(1,len(self.audit(child_edges=False)['remove']))
        self.manifest['owners'][0]['evidence']=[]
        with self.assertRaises(ValueError):self.audit()


if __name__=='__main__':unittest.main()
