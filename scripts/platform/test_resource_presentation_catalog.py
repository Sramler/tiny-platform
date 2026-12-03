import unittest
from resource_presentation_catalog import plan, generate, ordered_nodes, node_name

EVIDENCE = ['scripts/platform/resource_presentation_catalog.py']


class PresentationCatalogueTest(unittest.TestCase):
    def setUp(self):
        self.menu = dict(id=1, type=1, level='PLATFORM', tenantId=None, path='/users', enabled=1)
        self.node = dict(level='PLATFORM', tenantId=None, kind='UI_ACTION', pagePath='/users', parentActionKey=None, actionKey='export', title='Export', evidence=EVIDENCE, requirements=[dict(permissionCode='users:export', group=0, negated=False)], apis=[dict(method='POST', uri='/users/export')])
        self.endpoint = dict(id=2, level='PLATFORM', tenantId=None, method='POST', uri='/users/export', enabled=1)
        self.catalogue = dict(actions=[dict(permissionCode='users:export', evidence=EVIDENCE)])

    def run_plan(self, nodes=None, actions=None, endpoints=None, permissions=None, catalogue=None):
        return plan([dict(schemaVersion=1, nodes=nodes or [self.node])], [self.menu], actions or [], endpoints or [self.endpoint], permissions or [], self.catalogue if catalogue is None else catalogue)

    def test_missing_definition_requires_code_catalogue(self):
        self.assertEqual([], self.run_plan()['errors'])
        self.assertEqual('unknown_code_action', self.run_plan(catalogue={})['errors'][0]['error'])
        self.assertEqual([], self.run_plan(catalogue={}, permissions=[dict(permissionCode='users:export', tenantId=None, enabled=1)])['errors'])

    def test_wrong_scope_missing_endpoint_is_not_invented(self):
        r = self.run_plan(endpoints=[{**self.endpoint, 'level': 'TENANT', 'tenantId': 4}])
        self.assertEqual('endpoint_missing_or_ambiguous', r['errors'][0]['error'])

    def test_parent_tab_order_and_cycle(self):
        child = {**self.node, 'parentActionKey': 'tab'}
        tab = {**self.node, 'kind': 'TAB', 'actionKey': 'tab', 'apis': []}
        self.assertEqual('tab', ordered_nodes([dict(schemaVersion=1, nodes=[child, tab])])[0]['actionKey'])
        self.assertEqual([], self.run_plan(nodes=[child, tab])['errors'])
        with self.assertRaises(ValueError):
            ordered_nodes([dict(schemaVersion=1, nodes=[{**tab, 'parentActionKey': 'tab'}])])

    def test_existing_duplicate_or_disabled_rejected(self):
        row = {**self.node, 'id': 3, 'enabled': 1}
        self.assertEqual('ambiguous_or_disabled_node', self.run_plan(actions=[row, {**row, 'id': 4}])['errors'][0]['error'])
        self.assertEqual('ambiguous_or_disabled_node', self.run_plan(actions=[{**row, 'enabled': 0}])['errors'][0]['error'])

    def test_generate_no_grants_and_complete_groups(self):
        node = {**self.node, 'requirements': self.node['requirements'] + [dict(permissionCode='users:export', group=1, negated=True)]}
        doc = generate([dict(schemaVersion=1, nodes=[node])], self.catalogue, '464-test')
        sql = doc['databaseChangeLog'][0]['changeSet']['changes'][0]['sql']['sql']
        self.assertIn('INSERT INTO ui_action_permission_requirement', sql)
        self.assertIn('u.id,1,1,p.id,1', sql)
        for forbidden in ('role_permission', 'role_navigation_grant', 'role_assignment', 'DELETE ', 'UPDATE user'):
            self.assertNotIn(forbidden, sql)
        self.assertIn('NOT EXISTS', sql)
        self.assertIn("m.resource_level='TENANT' AND m.tenant_id IS NOT NULL", sql)

    def test_wildcard_overlap_and_existing_wrong_parent_rejected(self):
        overlapping = {**self.node, 'tenantId': '*'}
        self.assertEqual('overlapping_node_declaration', self.run_plan(nodes=[self.node, overlapping])['errors'][0]['error'])
        existing = {**self.node, 'id': 3, 'name': node_name(self.node), 'enabled': 1, 'parentMenuId': 99}
        self.assertEqual('existing_node_lineage_conflict', self.run_plan(actions=[existing])['errors'][0]['error'])

    def test_runtime_action_key_is_canonical_and_unique_across_kinds(self):
        for invalid in ['Export', 'user:read', 'bad_key', '']:
            with self.assertRaises(ValueError):
                ordered_nodes([dict(schemaVersion=1, nodes=[{**self.node, 'actionKey': invalid}])])
        with self.assertRaises(ValueError):
            ordered_nodes([dict(schemaVersion=1, nodes=[self.node, {**self.node, 'kind': 'TAB'}])])
        existing = {**self.node, 'kind': 'TAB', 'id': 3, 'enabled': 1, 'parentMenuId': 1}
        self.assertEqual('ambiguous_or_disabled_node', self.run_plan(actions=[existing])['errors'][0]['error'])
        text = str(generate([dict(schemaVersion=1, nodes=[self.node])], self.catalogue, '465-test'))
        self.assertTrue(node_name(self.node).startswith('presentation-catalogue-'))
        self.assertNotIn('presentation-464-', text)
        self.assertIn('465-test', text)

    def test_protocols_are_verified_and_only_catalogue_metadata(self):
        protocol = dict(method='GET', uri='/sys/users/current', evidence=EVIDENCE)
        node = {**self.node, 'protocols': [protocol]}
        result = self.run_plan(nodes=[node])
        self.assertEqual([protocol], result['catalogue']['owners'][0]['protocols'])
        document = generate([dict(schemaVersion=1, nodes=[node])], self.catalogue, '465-protocol')
        sql = document['databaseChangeLog'][0]['changeSet']['changes'][0]['sql']['sql']
        self.assertNotIn('/sys/users/current'.encode().hex(), sql)
        with self.assertRaises(ValueError):
            self.run_plan(nodes=[{**node, 'protocols': [dict(method='POST', uri='/unknown', evidence=EVIDENCE)]}])

    def test_existing_custom_key_is_rejected_but_own_node_is_idempotent(self):
        row = {**self.node, 'id': 3, 'enabled': 1, 'parentMenuId': 1, 'name': 'custom-node'}
        self.assertEqual('existing_custom_node_conflict', self.run_plan(actions=[row])['errors'][0]['error'])
        self.assertEqual([], self.run_plan(actions=[{**row, 'name': node_name(self.node)}])['errors'])
        document = generate([dict(schemaVersion=1, nodes=[self.node])], self.catalogue, '465-custom-check')
        check = str(document['databaseChangeLog'][0]['changeSet']['preConditions'])
        self.assertIn('BINARY u.name<>BINARY', check)
        self.assertIn(node_name(self.node).encode().hex(), check)

    def test_preflight_rejects_duplicate_api_invalid_http_and_scope(self):
        variants = [
            {**self.node, 'apis': self.node['apis'] * 2},
            {**self.node, 'apis': [dict(method='get', uri='/users')]},
            {**self.node, 'apis': [dict(method='GET', uri='/users?q=1')]},
            {**self.node, 'apis': [dict(method='GET', uri='/users', tenantId=7)]},
            {**self.node, 'level': 'TENANT', 'tenantId': '7'},
        ]
        for node in variants:
            with self.assertRaises(ValueError):
                ordered_nodes([dict(schemaVersion=1, nodes=[node])])

    def test_catalogue_owner_namespaces(self):
        r = self.run_plan()
        self.assertEqual('UI_ACTION', r['catalogue']['owners'][0]['owner']['type'])
        self.assertEqual('export', r['catalogue']['owners'][0]['owner']['actionKey'])


    def test_operation_verification_presentation_is_independent_and_adds_no_permission(self):
        import json
        from pathlib import Path
        manifest = json.loads(Path('scripts/platform/resource-operation-verification-presentation.json').read_text())
        self.assertEqual(2, len(manifest['nodes']))
        for node in manifest['nodes']:
            self.assertEqual('api-endpoint-operation-verification-change', node['actionKey'])
            self.assertEqual('resource-api-endpoints', node['parentActionKey'])
            self.assertEqual({'access:api-endpoint:list', 'access:api-endpoint:requirements:change'}, {r['permissionCode'] for r in node['requirements']})
            self.assertEqual({'GET', 'PUT'}, {r['method'] for r in node['apis']})
        generated = generate([manifest], {}, '471-operation-verification-dedicated-presentation')
        actual = json.loads(Path('tiny-platform-boot/src/main/resources/db/changelog/471-operation-verification-dedicated-presentation.json').read_text())
        change = actual['databaseChangeLog'][0]['changeSet']
        self.assertEqual(generated['databaseChangeLog'][0]['changeSet']['changes'][0], change['changes'][0])
        self.assertIn('role_navigation_grant', change['preConditions'][-1]['sqlCheck']['sql'])
        self.assertEqual('0', change['preConditions'][-1]['sqlCheck']['expectedResult'])
        self.assertIn('DELETE d FROM ui_action_api_dependency', change['changes'][1]['sql']['sql'])
        sql = actual['databaseChangeLog'][0]['changeSet']['changes'][0]['sql']['sql']
        for forbidden in ('INSERT INTO permission(', 'role_permission', 'role_navigation_grant', 'role_assignment', 'UPDATE user'):
            self.assertNotIn(forbidden, sql)


if __name__ == '__main__':
    unittest.main()
