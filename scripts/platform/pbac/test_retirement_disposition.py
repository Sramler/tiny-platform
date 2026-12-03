import copy
import unittest
import test_conversion_mapping
from retirement_disposition import plan, reconcile
from authority_snapshot import digest

class RetirementDispositionTest(unittest.TestCase):
    def setUp(self):
        fixture=test_conversion_mapping.ConversionMappingTest();fixture.setUp();self.snapshot=fixture.snapshot
        permission=self.snapshot['relations']['permission'][0]
        self.review={'schemaVersion':1,'environment':self.snapshot['environment'],'database':self.snapshot['database'],
                     'sourceSha256':self.snapshot['sourceSha256'],'entries':[{
                         'permissionId':permission['id'],'sourceAction':permission['permission_code'],
                         'sourceScope':{'type':'PLATFORM' if permission['tenant_id'] is None else 'TENANT','tenantId':permission['tenant_id']},
                         'sourceRelationIds':[e['id'] for e in self.snapshot['relations']['role_permission'] if e['permission_id']==permission['id']],
                         'reason':'Fixture real endpoint removed with no replacement capability',
                         'codeEvidenceSha256':'1'*64,'runtimeEvidenceSha256':'2'*64,'targetAllowActions':[]}]}
    def test_retirement_is_separate_count_and_never_mapping_or_execution_success(self):
        result=plan(self.snapshot,self.review)
        self.assertEqual(1,result['retiredPermissionCount'])
        self.assertFalse(result['actionMappingComplete']);self.assertFalse(result['retirementExecutionComplete']);self.assertFalse(result['cutoverReady'])
        self.assertEqual([],result['dispositions'][0]['targetAllowActions'])
    def test_retirement_cannot_drop_edges_move_scope_or_create_allow(self):
        for key,value in [('sourceRelationIds',[]),('sourceScope',{'type':'PLATFORM','tenantId':None}),('targetAllowActions',['scheduling:run:read']),('runtimeEvidenceSha256','')]:
            changed=copy.deepcopy(self.review);changed['entries'][0][key]=value
            with self.assertRaises(ValueError):plan(self.snapshot,changed)
    def test_duplicate_permission_or_new_snapshot_invalidates_review(self):
        changed=copy.deepcopy(self.review);changed['entries']*=2
        with self.assertRaises(ValueError):plan(self.snapshot,changed)
        changed=copy.deepcopy(self.review);changed['sourceSha256']='0'*64
        with self.assertRaises(ValueError):plan(self.snapshot,changed)

    def test_post_state_only_allows_exact_retirement_and_never_proves_atomicity(self):
        result=plan(self.snapshot,self.review)
        after=copy.deepcopy(self.snapshot)
        ids=set(result['dispositions'][0]['sourceRelationIds'])
        after['relations']['role_permission']=[row for row in after['relations']['role_permission'] if row['id'] not in ids]
        permission=result['dispositions'][0]['permissionId']
        next(row for row in after['relations']['permission'] if row['id']==permission)['enabled']=False
        after['sourceSha256']=digest(after['relations'])
        evidence=reconcile(self.snapshot,after,result)
        self.assertTrue(evidence['retirementPostStateMatches']);self.assertFalse(evidence['retirementExecutionComplete'])
        after['relations']['role'][0]['enabled']=False;after['sourceSha256']=digest(after['relations'])
        with self.assertRaises(ValueError):reconcile(self.snapshot,after,result)
