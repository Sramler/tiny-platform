import copy
import unittest

from authority_snapshot import digest, parse_snapshot
from source_lineage_inventory import assess_lineage
from test_authority_snapshot import capture, row


class SourceLineageTest(unittest.TestCase):
    def setUp(self):
        self.snapshot = parse_snapshot(capture({
            'role': [row('role', id=i, tenant_id=9, role_level='TENANT', enabled=i != 2) for i in (1, 2, 3, 4)],
            'role_assignment': [row('role_assignment', id=i, role_id=1, tenant_id=9, principal_type='USER',
                principal_id=100, scope_type='TENANT', scope_id=9, status='ACTIVE' if i == 10 else 'REVOKED',
                start_time='2026-01-01 00:00:00', end_time='2026-10-01 00:00:00' if i == 10 else None) for i in (10, 11)],
            'role_hierarchy': [row('role_hierarchy', id=20, tenant_id=9, child_role_id=1, parent_role_id=2)],
            'permission': [row('permission', id=30, tenant_id=9, permission_code='scheduling:*', enabled=True)],
            'role_permission': [row('role_permission', id=40, tenant_id=9, role_id=2, permission_id=30)],
            'role_data_scope': [row('role_data_scope', id=50, tenant_id=9, role_id=2, module='scheduling', scope_type='SELF', access_type='READ'),
                                row('role_data_scope', id=51, tenant_id=9, role_id=1, module='scheduling', scope_type='ALL', access_type='READ')],
        }))
        self.snapshot.update(environment='test', database='owned_fixture')

    def rehash(self):
        self.snapshot['sourceSha256'] = digest(self.snapshot['relations'])

    def test_keeps_each_assignment_window_status_and_effective_role_conditions_separate(self):
        result = assess_lineage(self.snapshot)
        self.assertEqual(2, len(result['sources']))
        for source in result['sources']:
            parent = next(p for p in source['paths'] if p['effectiveRole']['id'] == 2)
            self.assertEqual([20], parent['hierarchyRelationIds'])
            self.assertEqual([50], parent['authorityEdges'][0]['candidateConditionIds'])
            self.assertFalse(parent['effectiveRole']['enabled'])
        self.assertEqual('2026-10-01 00:00:00', result['sources'][0]['assignment']['end_time'])
        self.assertIsNone(result['sources'][1]['assignment']['end_time'])
        self.assertEqual('REVOKED', result['sources'][1]['assignment']['status'])
        self.assertFalse(result['sourceResolutionComplete'])
        self.assertFalse(result['cutoverReady'])

    def test_diamond_retains_both_paths_without_merging_condition_owners(self):
        self.snapshot['relations']['role_hierarchy'] += [
            row('role_hierarchy', id=21, tenant_id=9, child_role_id=1, parent_role_id=3),
            row('role_hierarchy', id=22, tenant_id=9, child_role_id=3, parent_role_id=2)]
        self.rehash()
        result = assess_lineage(self.snapshot)
        parent = [p for p in result['sources'][0]['paths'] if p['effectiveRole']['id'] == 2]
        self.assertEqual([[20], [21, 22]], [p['hierarchyRelationIds'] for p in parent])
        self.assertTrue(all(p['authorityEdges'][0]['sourceRelationId'] == 40 for p in parent))

    def test_cycle_in_unused_disabled_subgraph_rejected(self):
        self.snapshot['relations']['role_hierarchy'] += [
            row('role_hierarchy', id=21, tenant_id=9, child_role_id=3, parent_role_id=4),
            row('role_hierarchy', id=22, tenant_id=9, child_role_id=4, parent_role_id=3)]
        self.rehash()
        with self.assertRaisesRegex(ValueError, 'Cyclic'):
            assess_lineage(self.snapshot)

    def test_cross_scope_and_dangling_hierarchy_rejected(self):
        for key, value in [('tenant_id', 10), ('parent_role_id', 999), ('child_role_id', True)]:
            with self.subTest(key=key):
                snapshot = copy.deepcopy(self.snapshot)
                snapshot['relations']['role_hierarchy'][0][key] = value
                snapshot['sourceSha256'] = digest(snapshot['relations'])
                with self.assertRaises(ValueError):
                    assess_lineage(snapshot)

    def test_unsupported_sources_are_preserved_and_never_interpreted_as_direct_users(self):
        for field, value in [('principal_type', 'POSITION'), ('scope_type', 'ORG'), ('scope_id', 10)]:
            with self.subTest(field=field):
                snapshot = copy.deepcopy(self.snapshot)
                snapshot['relations']['role_assignment'][0][field] = value
                snapshot['sourceSha256'] = digest(snapshot['relations'])
                result = assess_lineage(snapshot)
                self.assertEqual(1, len(result['unresolvedSources']))
                self.assertEqual(value, result['unresolvedSources'][0]['assignment'][field])
                self.assertFalse(result['sourceResolutionComplete'])

    def test_cross_tenant_and_dangling_assignment_rejected(self):
        for field, value in [('tenant_id', 10), ('role_id', 999), ('principal_id', True)]:
            with self.subTest(field=field):
                snapshot = copy.deepcopy(self.snapshot)
                snapshot['relations']['role_assignment'][0][field] = value
                snapshot['sourceSha256'] = digest(snapshot['relations'])
                with self.assertRaises(ValueError):
                    assess_lineage(snapshot)

    def test_platform_native_source_does_not_acquire_tenant_scope(self):
        for table in ('role', 'role_assignment', 'role_hierarchy', 'permission', 'role_permission', 'role_data_scope'):
            for record in self.snapshot['relations'][table]:
                record['tenant_id'] = None
        for record in self.snapshot['relations']['role']:
            record['role_level'] = 'PLATFORM'
        for record in self.snapshot['relations']['role_assignment']:
            record.update(scope_type='PLATFORM', scope_id=None)
        self.rehash()
        result = assess_lineage(self.snapshot)
        self.assertEqual(2, len(result['sources']))
        self.assertTrue(all(source['assignment']['tenant_id'] is None for source in result['sources']))

    def test_depth_overflow_rejected_even_without_assignments(self):
        relations = self.snapshot['relations']
        relations['role'] = [row('role', id=i, tenant_id=9, role_level='TENANT') for i in range(1, 35)]
        relations['role_hierarchy'] = [row('role_hierarchy', id=i, tenant_id=9, child_role_id=i, parent_role_id=i+1) for i in range(1, 34)]
        relations['role_assignment'] = []
        self.rehash()
        with self.assertRaisesRegex(ValueError, 'depth budget'):
            assess_lineage(self.snapshot)

    def test_path_explosion_is_bounded(self):
        relations = self.snapshot['relations']
        relations['role'] = [row('role', id=i, tenant_id=9, role_level='TENANT') for i in range(1, 31)]
        pairs = [(child, parent) for layer in range(14) for child in (2*layer+1, 2*layer+2)
                 for parent in (2*layer+3, 2*layer+4)]
        relations['role_hierarchy'] = [row('role_hierarchy', id=i+1, tenant_id=9, child_role_id=c, parent_role_id=p) for i, (c, p) in enumerate(pairs)]
        self.rehash()
        with self.assertRaisesRegex(ValueError, 'expansion'):
            assess_lineage(self.snapshot)

    def test_membership_is_bound_to_exact_subject_and_tenant_and_preserves_inactive_state(self):
        self.snapshot['relations']['tenant_user'] = [
            row('tenant_user', id=60, tenant_id=9, user_id=100, status='SUSPENDED',
                joined_at='2026-02-01 00:00:00', left_at='2026-03-01 00:00:00'),
            row('tenant_user', id=61, tenant_id=10, user_id=100, status='ACTIVE'),
            row('tenant_user', id=62, tenant_id=9, user_id=101, status='ACTIVE')]
        self.rehash()
        result = assess_lineage(self.snapshot)
        for source in result['sources']:
            self.assertEqual(60, source['membership']['id'])
            self.assertEqual('SUSPENDED', source['membership']['status'])
            self.assertEqual('2026-03-01 00:00:00', source['membership']['left_at'])
            self.assertEqual('TENANT_MEMBERSHIP', source['membershipRequirement'])
        self.assertEqual([61, 62], [row['id'] for row in result['unreferencedMemberships']])
        self.assertEqual([], result['membershipGaps'])
        self.assertFalse(result['sourceResolutionComplete'])

    def test_missing_membership_never_recreated_or_replaced_by_another_tenant(self):
        self.snapshot['relations']['tenant_user'] = [
            row('tenant_user', id=60, tenant_id=10, user_id=100, status='ACTIVE')]
        self.rehash()
        before = copy.deepcopy(self.snapshot)
        result = assess_lineage(self.snapshot)
        self.assertEqual([10, 11], [gap['assignmentId'] for gap in result['membershipGaps']])
        self.assertTrue(all(source['membership'] is None for source in result['sources']))
        self.assertEqual(before, self.snapshot)

    def test_ambiguous_membership_rejected_instead_of_choosing_active_row(self):
        self.snapshot['relations']['tenant_user'] = [
            row('tenant_user', id=60, tenant_id=9, user_id=100, status='LEFT'),
            row('tenant_user', id=61, tenant_id=9, user_id=100, status='ACTIVE')]
        self.rehash()
        with self.assertRaisesRegex(ValueError, 'Ambiguous'):
            assess_lineage(self.snapshot)

    def test_invalid_membership_identity_rejected_even_when_not_assigned(self):
        for field, value in [('tenant_id', None), ('tenant_id', True), ('user_id', 0), ('user_id', True)]:
            with self.subTest(field=field):
                self.snapshot['relations']['tenant_user'] = [
                    {**row('tenant_user', id=60, tenant_id=9, user_id=100, status='ACTIVE'), field: value}]
                self.rehash()
                with self.assertRaises(ValueError):
                    assess_lineage(self.snapshot)


if __name__ == '__main__':
    unittest.main()
