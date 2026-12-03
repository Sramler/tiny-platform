import unittest
from unittest.mock import patch
from authority_snapshot import digest
from unified_owner_plan import bind_execution_inputs

class UnifiedOwnerPlanTest(unittest.TestCase):
    def setUp(self):
        self.binding={'environment':'standard_cluster','database':'tiny_web','deploymentUid':'owned-deployment'}
        self.source={name:[] for name in ('role','role_permission','role_assignment','role_hierarchy','role_data_scope','role_data_scope_item','permission')}
        self.source['role_permission']=[{'id':1}]
        self.input={'sourceSha256':digest(self.source),'grants':[{'sourceRelationId':1,'targetAction':'test:read','conditionDocument':'{"kind":"constant","value":true}'}]}
    @patch('unified_owner_plan.compile_changes')
    def test_locked_condition_is_and_not_replaced(self,compile):
        condition={'kind':'constant','value':False}
        grants,_=bind_execution_inputs(self.source,self.source,{'conditions':[{'role_permission_id':1,'condition_document':'{"kind":"constant","value":false}'}]},[self.input],{}, {},self.binding,self.binding)
        import json
        self.assertEqual(json.loads(grants[0]['conditionDocument'])['conditions'][0],condition)
        compile.assert_called_once()
    def test_assignment_lifecycle_drift_rejected(self):
        current={**self.source,'role_permission':[{'id':1,'changed':True}]}
        with self.assertRaisesRegex(ValueError,'lifecycle drift'):
            bind_execution_inputs(self.source,current,{'conditions':[]},[self.input],{}, {},self.binding,self.binding)
    def test_missing_edge_cannot_be_hidden(self):
        with self.assertRaisesRegex(ValueError,'coverage incomplete'):
            bind_execution_inputs(self.source,self.source,{'conditions':[]},[{'sourceSha256':digest(self.source),'grants':[]}],{}, {},self.binding,self.binding)
    def test_unresolved_navigation_rejected(self):
        with self.assertRaisesRegex(ValueError,'Unresolved'):
            bind_execution_inputs(self.source,self.source,{'conditions':[]},[{**self.input,'finiteNavigationPendingBinding':[1]}],{}, {},self.binding,self.binding)

    def test_identical_rows_in_wrong_database_rejected(self):
        wrong={**self.binding,'database':'tiny_platform'}
        with self.assertRaisesRegex(ValueError,'database/deployment'):
            bind_execution_inputs(self.source,self.source,{'conditions':[]},[self.input],{}, {},wrong,self.binding)

class CatalogExtensionTests(unittest.TestCase):
    def schema(self):
        return {'evidenceLevel':'ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS','operations':[{'action':'test:read','resource':'test','executionPoints':['test.read'],'attributes':[]}]}
    def test_unrelated_module_addition_accepted(self):
        from unified_owner_plan import validate_catalog_extension
        a=self.schema();b=self.schema();b['operations'].append({'action':'other:read','resource':'other','executionPoints':['other.read'],'attributes':[]})
        validate_catalog_extension(a,b,{'test:read'})
    def test_existing_resource_changed_requires_review(self):
        from unified_owner_plan import validate_catalog_extension
        a=self.schema();b=self.schema();b['operations'][0]['resource']='other'
        with self.assertRaisesRegex(ValueError,'contract changed'):validate_catalog_extension(a,b,{'test:read'})

if __name__=='__main__':unittest.main()

class ExactExecutionReviewTests(unittest.TestCase):
    def fixture(self):
        source={'role_permission':[{'id':1,'permission_id':2}], 'permission':[{'id':2,'enabled':1}]}
        review={'sourceSha256':digest(source),'entries':[{'sourceRelationId':1,'originalRelation':source['role_permission'][0], 'originalPermission':source['permission'][0], 'status':'REVIEWED_EXECUTION_SEMANTICS','disposition':'RETIRE_NO_ALLOW','targetContributions':[]}]}
        return source,review
    def test_explicit_edge_retirement_retains_exact_owner_ids(self):
        from unified_owner_plan import execution_review_input
        source,review=self.fixture();result=execution_review_input(review,source,'a'*64)
        self.assertEqual(result['grants'],[])
        self.assertEqual(result['retirements'][0]['sourceRelationIds'],[1])
    def test_unresolved_target_cannot_be_hidden_by_review_count(self):
        from unified_owner_plan import execution_review_input
        source,review=self.fixture();review['entries'][0]['status']='OPEN_NATIVE_TARGET_CAPABILITY'
        with self.assertRaisesRegex(ValueError,'unresolved'):execution_review_input(review,source,'a'*64)
    def test_retirement_with_targets_is_not_no_allow(self):
        from unified_owner_plan import execution_review_input
        source,review=self.fixture();review['entries'][0]['targetContributions']=[{'targetAction':'test:read'}]
        with self.assertRaisesRegex(ValueError,'contains ALLOW'):execution_review_input(review,source,'a'*64)
