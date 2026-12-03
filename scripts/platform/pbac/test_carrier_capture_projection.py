import unittest
from carrier_formula import compile_carriers

class CaptureProjectionTests(unittest.TestCase):
    def fixture(self):
        return {'permission':[{'id':1,'tenant_id':11}], 'menu':[{'id':7,'tenant_id':11,'resource_level':'TENANT','enabled':True,'required_permission_id':1}], 'menu_permission_requirement':[{'id':9,'menu_id':7,'tenant_id':11,'permission_id':1,'requirement_group':2,'sort_order':4,'negated':False}], 'ui_action':[],'ui_action_permission_requirement':[],'api_endpoint':[],'api_endpoint_permission_requirement':[]}
    def test_offline_primary_only_normalization_requires_exact_enabled_scope_and_review(self):
        f=self.fixture();f['menu_permission_requirement']=[];f['permission'][0]['enabled']=True
        out=compile_carriers(f,{}, {'x'}, {('menu',7,1):['x']})[0]
        self.assertEqual(out['originalGroups'],[[dict(permissionId=1,negated=False)]])
        self.assertEqual(out['originalRequirementIds'],[])
        self.assertEqual(out['groups'],[[dict(action='x',negated=False)]])
        with self.assertRaises(ValueError):compile_carriers(f,{}, {'x'})
        f['permission'][0]['enabled']=False
        with self.assertRaises(ValueError):compile_carriers(f,{1:['x']},{'x'})
    def test_existing_group_is_not_augmented_with_primary(self):
        f=self.fixture();f['menu'][0]['required_permission_id']=99
        out=compile_carriers(f,{1:['x']},{'x'})[0]
        self.assertEqual(out['originalGroups'],[[dict(permissionId=1,negated=False)]])
    def test_namespace_and_original_receipt_preserved(self):
        out=compile_carriers(self.fixture(),{1:['a','b']},{'a','b'})[0]
        self.assertEqual(out['namespace'],'menu');self.assertEqual(out['originalRequirementIds'],[9]);self.assertEqual(len(out['groups'][0]),2)
    def test_retirement_requires_explicit_disable(self):
        self.assertEqual(compile_carriers(self.fixture(),{1:[]},set())[0]['disposition'],'FALSE_DISABLE_REQUIRED')
    def test_unknown_scope_catalog_block(self):
        with self.assertRaises(ValueError):compile_carriers(self.fixture(),{},set())
        with self.assertRaises(ValueError):compile_carriers(self.fixture(),{1:['platform:x']},{'platform:x'})
        with self.assertRaises(ValueError):compile_carriers(self.fixture(),{1:['x']},set())
        f=self.fixture();f['permission'][0]['tenant_id']=None
        with self.assertRaises(ValueError):compile_carriers(f,{1:['a']},{'a'})
    def test_exact_carrier_mapping_does_not_flatten_coarse_permission(self):
        out=compile_carriers(self.fixture(),{1:['read','write']},{'read','write'},{('menu',7,1):['read']})[0]
        self.assertEqual(out['groups'],[[{'action':'read','negated':False}]])
    def test_structural_directory_preserves_original_formula_without_target_grant(self):
        f=self.fixture();f['menu'][0]['type']=0
        out=compile_carriers(f,{},set(),{('menu',7,1):[]}, {7})[0]
        self.assertEqual(out['disposition'],'STRUCTURAL_DIRECTORY')
        self.assertEqual(out['groups'],[[{'permissionId':1,'negated':False}]])
        self.assertEqual(out['originalRequirementIds'],[9])
    def test_structural_marker_cannot_skip_unreviewed_original_formula(self):
        f=self.fixture();f['menu'][0]['type']=0
        with self.assertRaises(ValueError):compile_carriers(f,{},set(),{}, {7})
    def test_structural_marker_rejects_unknown_disabled_or_business_menu(self):
        for kind,enabled,ids in [(1,True,{7}),(0,False,{7}),(0,True,{8})]:
            f=self.fixture();f['menu'][0].update(type=kind,enabled=enabled)
            with self.assertRaises(ValueError):compile_carriers(f,{},set(),{},ids)
    def test_namespace_collision_cannot_apply_other_carrier_review(self):
        out=compile_carriers(self.fixture(),{1:['read','write']},{'read','write'},{('api_endpoint',7,1):['read']})[0]
        self.assertEqual(len(out['groups'][0]),2)
    def test_null_owner_tenant_template_is_not_platform(self):
        f=self.fixture();f['menu'][0]['tenant_id']=None;f['permission'][0]['tenant_id']=None;f['menu_permission_requirement'][0]['tenant_id']=None
        with self.assertRaisesRegex(ValueError,'Tenant carrier'):compile_carriers(f,{1:['platform:x']},{'platform:x'})
        self.assertEqual(compile_carriers(f,{1:['x']},{'x'})[0]['tenantId'],None)
    def test_platform_with_tenant_owner_and_missing_level_rejected(self):
        f=self.fixture();f['menu'][0]['resource_level']='PLATFORM'
        with self.assertRaises(ValueError):compile_carriers(f,{1:['x']},{'x'})
    def test_protocol_has_no_business_groups_and_keeps_original_formula(self):
        f=self.fixture();c=f['menu'].pop();c.update(method='POST',uri='/sys/users/current/active-scope')
        f['api_endpoint']=[c];req=f['menu_permission_requirement'].pop();req['api_endpoint_id']=req.pop('menu_id');req['negated']=True;f['api_endpoint_permission_requirement']=[req]
        out=compile_carriers(f,{},set(),{('api_endpoint',7,1):[]},set(),{7})[0]
        self.assertEqual(out['disposition'],'AUTHENTICATION_PROTOCOL');self.assertEqual(out['groups'],[])
        self.assertEqual(out['originalGroups'],[[{'permissionId':1,'negated':True}]])
        with self.assertRaises(ValueError):compile_carriers(f,{},set(),{('api_endpoint',7,1):['x']},set(),{7})
        f['api_endpoint'][0]['uri']='/business'
        with self.assertRaises(ValueError):compile_carriers(f,{},set(),{('api_endpoint',7,1):[]},set(),{7})
        f=self.fixture();del f['menu'][0]['resource_level']
        with self.assertRaises(ValueError):compile_carriers(f,{1:['x']},{'x'})
if __name__=='__main__':unittest.main()
