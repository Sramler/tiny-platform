import copy
import unittest
from authority_snapshot import digest
from source_condition_inventory import assess
from source_condition_conversion import plan
import test_conversion_mapping

class NativeConditionConversionTest(unittest.TestCase):
    def setUp(self):
        fixture=test_conversion_mapping.ConversionMappingTest(); fixture.setUp()
        self.snapshot,self.catalog,self.mapping=fixture.snapshot,fixture.catalog,fixture.mapping
        self.review={'schemaVersion':1,'environment':'test','database':'owned_fixture',
            'sourceSha256':self.snapshot['sourceSha256'],'catalogSha256':digest(self.catalog),
            'mappingSha256':digest(self.mapping),
            'conditionEvidenceSha256':assess(self.snapshot)['conditionEvidenceSha256'],
            'entries':[{'sourceRelationId':4,'targetAction':'scheduling:run:read',
                'legacyExecutionBinding':{'module':'scheduling','accessType':'READ','conditionId':None,'consumerEvidence':'Fixture actual consumer SELF fallback'},
                'nativeCondition':{'kind':'same','left':{'source':'RESOURCE','name':'creatorId'},'right':{'source':'SUBJECT','name':'id'}},
                'evidence':'Fixture source-specific SELF stable ID required'}]}
    def test_partial_review_never_closes_write_condition_or_migration(self):
        result=plan(self.snapshot,self.catalog,self.mapping,self.review)
        self.assertEqual([{'sourceRelationId':4,'targetAction':'scheduling:run:cancel'}],result['missingSourceActionConditions'])
        self.assertFalse(result['sourceConditionBindingsComplete']);self.assertFalse(result['cutoverReady'])
        self.assertEqual(4,result['nativeGrantConditions'][0]['sourceRelationId'])
    def test_changed_mapping_or_source_evidence_rejected(self):
        for field in ('mappingSha256','conditionEvidenceSha256','sourceSha256'):
            changed=copy.deepcopy(self.review);changed[field]='0'*64
            with self.assertRaises(ValueError):plan(self.snapshot,self.catalog,self.mapping,changed)
    def test_review_cannot_add_unmapped_action_or_duplicate_source_condition(self):
        changed=copy.deepcopy(self.review);changed['entries'][0]['targetAction']='scheduling:run:delete'
        with self.assertRaises(ValueError):plan(self.snapshot,self.catalog,self.mapping,changed)
        changed=copy.deepcopy(self.review);changed['entries']*=2
        with self.assertRaises(ValueError):plan(self.snapshot,self.catalog,self.mapping,changed)
    def test_missing_rule_and_constant_predicate_are_never_synthesized(self):
        changed=copy.deepcopy(self.review);del changed['entries'][0]['nativeCondition']
        with self.assertRaises(ValueError):plan(self.snapshot,self.catalog,self.mapping,changed)
        changed=copy.deepcopy(self.review);changed['entries'][0]['legacyExecutionBinding']['consumerEvidence']=''
        with self.assertRaises(ValueError):plan(self.snapshot,self.catalog,self.mapping,changed)
