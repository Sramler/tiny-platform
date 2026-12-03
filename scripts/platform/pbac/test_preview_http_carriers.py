import unittest
from preview_http_carriers import preview

class HttpPreviewTests(unittest.TestCase):
    def fixture(self, level='TENANT', owner=None):
        captured={'relations':{'api_endpoint':[dict(id=7,tenant_id=owner,resource_level=level,method='GET',uri='/object/{id}',enabled=True)],'api_endpoint_permission_requirement':[]}}
        runtime={'entries':[dict(method='GET',template='/object/{objectId}',byScope={'TENANT':dict(scopeType='TENANT',action='system:object:read'),'PLATFORM':None},protocolClassification='PBAC_BUSINESS_ENTRY')]}
        return captured,runtime
    def test_null_tenant_template_uses_tenant_binding(self):
        row=preview(*self.fixture())[0]
        self.assertEqual(row['status'],'EXACT_NATIVE_BINDING');self.assertTrue(row['tenantTemplate']);self.assertEqual(row['scopeType'],'TENANT')
    def test_platform_does_not_copy_tenant_binding(self):
        row=preview(*self.fixture('PLATFORM'))[0]
        self.assertEqual(row['status'],'NO_NATIVE_BINDING_IN_CARRIER_SCOPE');self.assertIsNone(row['binding'])
    def test_protocol_kept_separate_from_business_failure(self):
        c,r=self.fixture('PLATFORM');r['entries'][0]['protocolClassification']='AUTHENTICATED_SESSION_CONTROL'
        self.assertEqual(preview(c,r)[0]['status'],'REQUIRES_EXPLICIT_PROTOCOL_REVIEW')
    def test_exact_method_and_ambiguity(self):
        c,r=self.fixture();c['relations']['api_endpoint'][0]['method']='POST'
        self.assertEqual(preview(c,r)[0]['status'],'NO_CURRENT_EXACT_HANDLER')
        c,r=self.fixture();r['entries'].append(dict(r['entries'][0]))
        with self.assertRaises(ValueError):preview(c,r)
    def test_missing_level_or_actual_scope_evidence_blocks(self):
        c,r=self.fixture();del c['relations']['api_endpoint'][0]['resource_level']
        with self.assertRaises(ValueError):preview(c,r)
        c,r=self.fixture();del r['entries'][0]['byScope']
        with self.assertRaises(ValueError):preview(c,r)

if __name__=='__main__':unittest.main()
