import copy
import unittest

from authority_snapshot import digest, parse_snapshot
from source_condition_inventory import assess
from test_authority_snapshot import capture, row


class SourceConditionInventoryTest(unittest.TestCase):
    def setUp(self):
        self.snapshot = parse_snapshot(capture({
            'role': [row('role', id=1, tenant_id=9, role_level='TENANT'),
                     row('role', id=2, tenant_id=9, role_level='TENANT')],
            'permission': [row('permission', id=3, tenant_id=9, permission_code='scheduling:*')],
            'role_permission': [row('role_permission', id=4, tenant_id=9, role_id=1, permission_id=3),
                                row('role_permission', id=5, tenant_id=9, role_id=2, permission_id=3)],
            'role_data_scope': [row('role_data_scope', id=6, tenant_id=9, role_id=1,
                                   module='scheduling', scope_type='ALL', access_type='READ')],
        }))
        self.snapshot.update(environment='test', database='owned_fixture')

    def rehash(self):
        self.snapshot['sourceSha256'] = digest(self.snapshot['relations'])

    def test_read_all_never_produces_write_allow_or_cross_role_range_union(self):
        result = assess(self.snapshot)
        self.assertEqual([6], result['authorityEdges'][0]['candidateConditionIds'])
        self.assertEqual([], result['authorityEdges'][1]['candidateConditionIds'])
        self.assertEqual('READ', result['conditions'][0]['sourceCondition']['access_type'])
        self.assertEqual('REVIEW_LEGACY_SELF_AT_EACH_EXECUTION_POINT', result['missingRuleSemantics'])
        self.assertFalse(result['dataConditionConversionComplete'])
        self.assertFalse(result['cutoverReady'])
        self.assertNotIn('predicate', result['authorityEdges'][0])

    def test_module_is_evidence_and_not_inferred_from_permission_prefix(self):
        self.snapshot['relations']['role_data_scope'][0]['module'] = 'unrelated'
        self.rehash()
        result = assess(self.snapshot)
        self.assertEqual([6], result['authorityEdges'][0]['candidateConditionIds'])
        self.assertEqual('REQUIRES_REVIEWED_OPERATION_BINDING', result['authorityEdges'][0]['conversionStatus'])

    def test_custom_and_ignored_non_custom_items_remain_bound_to_original_row(self):
        relations = self.snapshot['relations']
        relations['role_data_scope'].append(row('role_data_scope', id=7, tenant_id=9, role_id=2,
            module='scheduling', scope_type='CUSTOM', access_type='WRITE'))
        relations['role_data_scope_item'] = [
            row('role_data_scope_item', id=8, role_data_scope_id=7, target_type='USER', target_id=99),
            row('role_data_scope_item', id=9, role_data_scope_id=6, target_type='ORG', target_id=88)]
        self.rehash()
        result = assess(self.snapshot)
        self.assertEqual([9], [r['id'] for r in result['conditions'][0]['items']])
        self.assertEqual([8], [r['id'] for r in result['conditions'][1]['items']])
        self.assertEqual([7], result['authorityEdges'][1]['candidateConditionIds'])

    def test_dangling_cross_tenant_and_unknown_conditions_rejected(self):
        for field, value in [('role_id', 999), ('role_id', True), ('tenant_id', 10), ('access_type', 'EXECUTE'),
                             ('scope_type', 'ANY'), ('module', '')]:
            with self.subTest(field=field):
                snapshot = copy.deepcopy(self.snapshot)
                snapshot['relations']['role_data_scope'][0][field] = value
                snapshot['sourceSha256'] = digest(snapshot['relations'])
                with self.assertRaises(ValueError):
                    assess(snapshot)

    def test_duplicate_tuple_rejected(self):
        self.snapshot['relations']['role_data_scope'].append(
            {**self.snapshot['relations']['role_data_scope'][0], 'id': 7})
        self.rehash()
        with self.assertRaises(ValueError):
            assess(self.snapshot)

    def test_item_dangling_and_invalid_target_rejected(self):
        for source, target in [(99, 1), (6, 0), (6, True), (6, 9223372036854775808)]:
            with self.subTest(source=source, target=target):
                self.snapshot['relations']['role_data_scope_item'] = [
                    row('role_data_scope_item', id=9, role_data_scope_id=source, target_type='USER', target_id=target)]
                self.rehash()
                with self.assertRaises(ValueError):
                    assess(self.snapshot)

    def test_empty_conditions_and_empty_edges_are_not_conversion_proof(self):
        self.snapshot['relations']['role_data_scope'] = []
        self.snapshot['relations']['role_permission'] = []
        self.rehash()
        result = assess(self.snapshot)
        self.assertFalse(result['dataConditionConversionComplete'])
        self.assertFalse(result['cutoverReady'])

    def test_tampered_snapshot_rejected(self):
        self.snapshot['relations']['role_data_scope'][0]['scope_type'] = 'SELF'
        with self.assertRaises(ValueError):
            assess(self.snapshot)


if __name__ == '__main__':
    unittest.main()
