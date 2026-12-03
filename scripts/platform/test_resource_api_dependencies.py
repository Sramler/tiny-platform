import unittest
import json
from pathlib import Path
from resource_api_dependencies import audit, generate_changelog, verify_evidence, applied, hierarchy_issues


class DependencyAuditTest(unittest.TestCase):
    def test_repository_manifests_reference_live_evidence(self):
        root = Path(__file__).resolve().parent
        manifests = []
        for path in root.glob('resource-api-dependencies-*.json'):
            document = json.loads(path.read_text())
            manifests.append({'owners': document.get('owners', document.get('nodes', []))})
        self.assertTrue(manifests)
        verify_evidence(manifests)

    def setUp(self):
        self.menus = [dict(id=1, type=1, level='PLATFORM', tenantId=None, path='/users', enabled=1, revision=3, declared=1)]
        self.apis = [dict(id=10, level='PLATFORM', tenantId=None, method='GET', uri='/users', enabled=1)]
        self.entry = dict(owner=dict(type='MENU', level='PLATFORM', tenantId=None, path='/users'), evidence=['page.vue:10'], apis=[dict(method='GET', uri='/users')])

    def run_audit(self, entries=None, endpoints=None, menus=None, actions=None, edges=()):
        return audit([dict(schemaVersion=1, owners=entries if entries is not None else [self.entry])], menus or self.menus, actions or [], endpoints or self.apis, edges)

    def test_declared_owner_still_reports_missing_and_preserves_extra(self):
        r = self.run_audit(edges=[dict(type='MENU', ownerId=1, apiEndpointId=99)])
        self.assertEqual([10], r['mapped'][0]['missingApiIds'])
        self.assertEqual([99], r['mapped'][0]['extraApiIds'])
        self.assertEqual(3, r['mapped'][0]['revision'])

    def test_duplicate_endpoint_rejected_as_ambiguity(self):
        r = self.run_audit(endpoints=self.apis + [{**self.apis[0], 'id': 11}])
        self.assertEqual('endpoint_missing_or_ambiguous', r['errors'][0]['error'])

    def test_cross_scope_cannot_resolve(self):
        r = self.run_audit(endpoints=[{**self.apis[0], 'level': 'TENANT', 'tenantId': 2}])
        self.assertEqual(0, r['errors'][0]['count'])

    def test_explicit_empty_requires_reason(self):
        with self.assertRaises(ValueError):
            self.run_audit(entries=[{**self.entry, 'apis': []}])
        self.assertEqual([], self.run_audit(entries=[{**self.entry, 'apis': [], 'noApiReason': 'local navigation'}])['errors'])

    def test_directory_excluded_and_orphan_reported(self):
        directory = {**self.menus[0], 'id': 2, 'type': 0, 'path': '/'}
        action = dict(id=20, kind='UI_ACTION', level='PLATFORM', tenantId=None, pagePath='', actionKey='old', enabled=1)
        r = self.run_audit(entries=[], menus=self.menus + [directory], actions=[action])
        self.assertEqual(1, len(r['excluded']))
        self.assertEqual(1, len(r['invalid']))
        self.assertEqual(2, len(r['unmapped']))

    def test_namespace_and_kind_are_part_of_identity(self):
        action = dict(id=1, kind='TAB', level='PLATFORM', tenantId=None, pagePath='/users', actionKey='tab', enabled=1)
        entry = dict(owner={**action, 'type': 'UI_ACTION'}, evidence=['page.vue:1'], apis=[] , noApiReason='local tab')
        r = self.run_audit(entries=[self.entry, entry], actions=[action])
        self.assertEqual(2, len(r['mapped']))

    def test_optional_gesture_must_remain_optional_in_deployment(self):
        action = dict(id=20, kind='UI_ACTION', level='PLATFORM', tenantId=None, pagePath='/users', actionKey='graph', enabled=1, declared=1)
        entry = dict(owner={**action, 'type': 'UI_ACTION'}, evidence=['scripts/platform/resource_api_dependencies.py'],
                     apis=[dict(method='GET', uri='/users', usage='OPTIONAL_GESTURE')])
        edge = dict(type='UI_ACTION', ownerId=20, apiEndpointId=10)
        wrong = self.run_audit([entry], actions=[action], edges=[edge])
        self.assertEqual('dependency_usage_mismatch', wrong['errors'][0]['error'])
        right = self.run_audit([entry], actions=[action], edges=[{**edge, 'usage': 'OPTIONAL_GESTURE'}])
        self.assertEqual([], right['errors'])
        self.assertEqual([10], right['mapped'][0]['optionalGestureApiIds'])
        sql = generate_changelog([dict(schemaVersion=1, owners=[entry])], 'gesture')['databaseChangeLog'][0]['changeSet']
        self.assertIn('dependency_usage', sql['changes'][0]['sql']['sql'])
        self.assertIn('dependency_usage<>', str(sql['preConditions']))
        with self.assertRaises(ValueError):
            self.run_audit([{**entry, 'owner': self.entry['owner']}])

    def test_wildcard_same_tenant_resolution(self):
        menus = [dict(id=2, type=1, level='TENANT', tenantId=5, path='/users', enabled=1)]
        entry = {**self.entry, 'owner': dict(type='MENU', level='TENANT', tenantId='*', path='/users')}
        apis = [{**self.apis[0], 'level': 'TENANT', 'tenantId': 5}]
        r = self.run_audit(entries=[entry], menus=menus, endpoints=apis)
        self.assertEqual([], r['errors'])
        self.assertEqual(5, r['mapped'][0]['owner']['tenantId'])

    def test_protocols_are_source_verified_and_not_business_edges(self):
        entry = {**self.entry, 'protocols': [dict(method='GET', uri='/sys/users/current', evidence='session.ts:1')]}
        r = self.run_audit(entries=[entry])
        self.assertEqual([10], r['mapped'][0]['expectedApiIds'])
        self.assertEqual(1, len(r['mapped'][0]['protocols']))
        with self.assertRaises(ValueError):
            self.run_audit(entries=[{**entry, 'protocols': [dict(method='POST', uri='/unsafe', evidence='x')]}])

    def test_generation_uses_natural_keys_additive_edges_and_scoped_checks(self):
        entry = {**self.entry, 'evidence': ['scripts/platform/resource_api_dependencies.py']}
        doc = generate_changelog([dict(schemaVersion=1, owners=[entry])], 'test-closure')
        change = doc['databaseChangeLog'][0]['changeSet']
        sql = change['changes'][0]['sql']['sql']
        self.assertIn('NOT EXISTS', sql)
        self.assertIn('dependency_revision=o.dependency_revision+1', sql)
        self.assertIn('tenant_id <=> o.tenant_id', sql)
        self.assertNotIn('DELETE ', sql)
        self.assertNotIn('role_permission', sql)
        self.assertNotIn('o.id=1', sql)
        self.assertIn('sqlCheck', str(change['preConditions']))

    def test_evidence_rejects_absence_and_escape(self):
        for source in ['missing/file.vue', '/etc/passwd']:
            with self.assertRaises(ValueError):
                verify_evidence([dict(owners=[dict(evidence=[source])])])

    def test_applied_requires_declared_complete_edges_and_valid_owners(self):
        self.assertFalse(applied(self.run_audit(), True))
        good = self.run_audit(edges=[dict(type='MENU', ownerId=1, apiEndpointId=10)])
        self.assertTrue(applied(good, True))
        self.assertFalse(applied(good, False))
        good['invalid'] = [dict(id=99)]
        self.assertFalse(applied(good, True))

    def test_runtime_bump_excludes_tenant_null_templates(self):
        entry = {**self.entry, 'owner': dict(type='MENU', level='TENANT', tenantId='*', path='/users'), 'evidence': ['scripts/platform/resource_api_dependencies.py']}
        sql = generate_changelog([dict(schemaVersion=1, owners=[entry])], 'template-scope')['databaseChangeLog'][0]['changeSet']['changes'][0]['sql']['sql']
        self.assertIn("o.resource_level='TENANT' AND o.tenant_id IS NOT NULL", sql)
        self.assertIn("o.resource_level='PLATFORM' AND o.tenant_id IS NULL", sql)
        self.assertNotIn("IF(o.tenant_id IS NULL,'PLATFORM'", sql)

    def test_hierarchy_requires_explicit_page_id_not_only_matching_path(self):
        row = dict(id=20, kind='UI_ACTION', level='PLATFORM', tenantId=None, pagePath='/users', actionKey='read', enabled=1, parentMenuId=99)
        self.assertEqual('missing_active_page', hierarchy_issues(self.menus, [row])[0]['reason'])
        row['parentMenuId'] = 1
        self.assertEqual([], hierarchy_issues(self.menus, [row]))

    def test_menu_cycle_missing_parent_and_cross_scope_rejected(self):
        for parent, reason in [(dict(id=2, parentId=1), 'menu_parent_cycle'), (dict(id=2, parentId=99), 'missing_active_menu_parent'), (dict(id=2, tenantId=7, level='TENANT'), 'cross_scope_menu_parent')]:
            first = {**self.menus[0], 'parentId': 2}
            second = {**self.menus[0], **parent}
            self.assertEqual(reason, hierarchy_issues([first, second], [])[0]['reason'])

    def test_action_parent_requires_same_scope_tab_and_no_cycle(self):
        child = dict(id=20, kind='UI_ACTION', level='PLATFORM', tenantId=None, pagePath='/users', actionKey='read', enabled=1, parentMenuId=1, parentUiActionId=21)
        tab = {**child, 'id': 21, 'kind': 'TAB', 'parentUiActionId': None}
        self.assertEqual([], hierarchy_issues(self.menus, [child, tab]))
        self.assertEqual('ui_action_parent_not_tab', hierarchy_issues(self.menus, [child, {**tab, 'kind': 'UI_ACTION'}])[0]['reason'])
        self.assertEqual('cross_scope_ui_action_parent', hierarchy_issues(self.menus, [child, {**tab, 'tenantId': 7, 'level': 'TENANT'}])[0]['reason'])
        self.assertEqual('ui_action_parent_cycle', hierarchy_issues(self.menus, [child, {**tab, 'parentUiActionId': 21}])[0]['reason'])
        self.assertEqual('missing_active_ui_action_parent', hierarchy_issues(self.menus, [child])[0]['reason'])

    def test_scope_override_and_missing_evidence_rejected(self):
        with self.assertRaises(ValueError):
            self.run_audit(entries=[{**self.entry, 'evidence': []}])
        with self.assertRaises(ValueError):
            self.run_audit(entries=[{**self.entry, 'apis': [dict(method='GET', uri='/users', tenantId=5)]}])


if __name__ == '__main__':
    unittest.main()
