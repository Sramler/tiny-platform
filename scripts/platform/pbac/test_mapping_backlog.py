import copy
import unittest

from authority_snapshot import parse_snapshot
from mapping_backlog import backlog
from test_authority_snapshot import capture, row


class MappingBacklogTest(unittest.TestCase):
    def fixture(self, code, tenant=9):
        snapshot = parse_snapshot(capture({
            'permission': [row('permission', id=2, tenant_id=tenant, permission_code=code, enabled=0)],
            'role': [row('role', id=3, tenant_id=tenant, role_level='PLATFORM' if tenant is None else 'TENANT', enabled=1)],
            'role_permission': [row('role_permission', id=4, tenant_id=tenant, role_id=3, permission_id=2)],
        }))
        snapshot.update(environment='test', database='owned_fixture')
        return snapshot

    def assess(self, snapshot, rules=None):
        return backlog(snapshot, {'schemaVersion': 1, 'operations': [
            {'action': 'scheduling:task-type:read', 'resource': 'scheduling-task-type'}]},
            rules or {'schemaVersion': 1, 'rules': []})

    def test_disabled_bundled_permission_remains_blocked_with_its_edge(self):
        snapshot = self.fixture('scheduling:*')
        original = copy.deepcopy(snapshot)
        result = self.assess(snapshot)
        self.assertEqual(original, snapshot)
        self.assertEqual(1, result['missingPermissionCount'])
        item = result['items'][0]
        self.assertEqual([4], item['sourceRelationIds'])
        self.assertFalse(item['sourceEnabled'])
        self.assertEqual([], item['targetActions'])
        self.assertEqual('BLOCKED', item['status'])
        self.assertIn('persisted-worker-delegation-and-revocation', item['requiredEvidence'])
        self.assertFalse(result['cutoverReady'])

    def test_unknown_code_cannot_disappear_or_be_inferred_from_prefix(self):
        result = self.assess(self.fixture('scheduling:future:admin'))
        self.assertEqual({'unreviewed': 1}, result['countsByGroup'])
        self.assertEqual(1, len(result['items']))

    def test_cluster_retirement_is_not_applied_to_platform_scope(self):
        self.assertEqual({'retired-tenant-infrastructure-access': 1}, self.assess(self.fixture('scheduling:cluster:view'))['countsByGroup'])
        self.assertEqual({'unreviewed': 1}, self.assess(self.fixture('scheduling:cluster:view', None))['countsByGroup'])

    def test_explicit_mapped_code_leaves_queue_without_claiming_conversion(self):
        rules = {'schemaVersion': 1, 'rules': [{'sourceAction': 'scheduling:task-type:read',
            'targetActions': ['scheduling:task-type:read'], 'evidence': 'Fixture exact mapping'}]}
        result = self.assess(self.fixture('scheduling:task-type:read'), rules)
        self.assertEqual([], result['items'])
        self.assertFalse(result['conversionComplete'])

    def test_corrupt_snapshot_does_not_produce_work_queue(self):
        snapshot = self.fixture('scheduling:*')
        snapshot['relations']['permission'][0]['permission_code'] = 'system:user:delete'
        with self.assertRaises(ValueError):
            self.assess(snapshot)


if __name__ == '__main__':
    unittest.main()
