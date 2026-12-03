import json,unittest
from navigation_conversion import grant_for_source

class NavigationSourceProjectionTests(unittest.TestCase):
    def source(self,code='system:entry:view'):
        return dict(role_permission=[dict(id=1,role_id=4,permission_id=2,tenant_id=11)],permission=[dict(id=2,permission_code=code)],role_data_scope=[])
    def nav(self):
        return dict(menu=[dict(id=8,tenant_id=11,parent_id=None,required_permission_id=2),dict(id=9,tenant_id=11,parent_id=8,required_permission_id=None),dict(id=10,tenant_id=11,parent_id=None,required_permission_id=None)],menu_permission_requirement=[])
    def test_missing_read_tuple_does_not_invent_visibility_self(self):
        g=grant_for_source(self.source(),dict(conditions=[]),self.nav(),1,'HEAD menuTree exact scoped projection, no DataScope consumer','a'*64)
        self.assertEqual(g['legacyExecutionBinding']['accessType'],'NO_DATA_SCOPE_CONSUMER')
        doc=json.loads(g['conditionDocument']);self.assertNotIn('creatorId',str(doc));self.assertNotIn("'10'",str(doc));self.assertIn("'9'",str(doc))
    def test_visibility_source_produces_no_backend_or_future_tree_allow(self):
        g=grant_for_source(self.source('profile:setting:view'),dict(conditions=[]),self.nav(),1,'Captured setting visibility only','a'*64)
        self.assertEqual(g['targetAction'],'navigation:menu:read')
        with self.assertRaises(ValueError):grant_for_source(self.source('system:user:edit'),dict(conditions=[]),self.nav(),1,'Not a visibility source','a'*64)
    def test_current_native_condition_is_not_discarded(self):
        original=dict(kind='constant',value=False)
        g=grant_for_source(self.source(),dict(conditions=[dict(role_permission_id=1,condition_document=json.dumps(original))]),self.nav(),1,'Exact projection','a'*64)
        self.assertEqual(json.loads(g['conditionDocument'])['conditions'][0],original)
    def test_business_read_projects_only_positive_captured_labels_not_data_owner(self):
        from navigation_conversion import grant_for_read_dependency_source
        source=self.source('system:user:list');source['role_data_scope']=[dict(scope_type='SELF')]
        g=grant_for_read_dependency_source(source,dict(conditions=[]),self.nav(),1,'HEAD old menu requirement exact permission presence, no row tuple consumer','a'*64)
        self.assertEqual(g['targetAction'],'navigation:menu:read')
        self.assertNotIn('creatorId',g['conditionDocument'])
        self.assertNotIn('userId',g['conditionDocument'])
        self.assertEqual(g['legacyExecutionBinding']['conditionId'],None)
    def test_write_and_uncaptured_read_do_not_create_navigation(self):
        from navigation_conversion import grant_for_read_dependency_source
        with self.assertRaisesRegex(ValueError,'WRITE'):grant_for_read_dependency_source(self.source('system:user:edit'),dict(conditions=[]),self.nav(),1,'No read effect','a'*64)
        nav=self.nav();nav['menu'][0]['required_permission_id']=None
        with self.assertRaisesRegex(ValueError,'No captured'):grant_for_read_dependency_source(self.source('system:user:list'),dict(conditions=[]),nav,1,'No positive menu binding','a'*64)
if __name__=='__main__':unittest.main()
