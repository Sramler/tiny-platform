import copy
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from authority_snapshot import digest, parse_snapshot
from conversion_mapping import plan, draft_mapping
from draft_action_mapping import bundle
from test_authority_snapshot import capture, row


class ConversionMappingTest(unittest.TestCase):
    def setUp(self):
        self.snapshot = parse_snapshot(capture({
            'permission': [row('permission', id=2, tenant_id=9, permission_code='scheduling:*', enabled=1)],
            'role': [row('role', id=3, tenant_id=9, role_level='TENANT', enabled=1)],
            'role_permission': [row('role_permission', id=4, tenant_id=9, role_id=3, permission_id=2)],
        }))
        self.snapshot.update(environment='test', database='owned_fixture')
        self.catalog = {'schemaVersion': 1, 'operations': [
            {'action': 'scheduling:run:read', 'resource': 'scheduled-run'},
            {'action': 'scheduling:run:cancel', 'resource': 'scheduled-run'},
        ]}
        self.mapping = {'schemaVersion': 1, 'environment': 'test', 'database': 'owned_fixture', 'sourceSha256': self.snapshot['sourceSha256'],
                        'catalogSha256': digest(self.catalog), 'entries': [
                            {'permissionId': 2, 'sourceAction': 'scheduling:*',
                             'targetActions': ['scheduling:run:read', 'scheduling:run:cancel'],
                             'evidence': 'Fixture only: explicit bounded old-entry mapping'}]}

    def test_reviewed_rules_match_exact_codes_without_automatic_wildcard_expansion(self):
        rule = {key: value for key, value in self.mapping['entries'][0].items() if key != 'permissionId'}
        rules = {'schemaVersion': 1, 'rules': [rule]}
        draft = draft_mapping(self.snapshot, self.catalog, rules)
        self.assertEqual(self.mapping, draft)
        changed = copy.deepcopy(self.catalog)
        changed['operations'].append({'action': 'scheduling:run:delete', 'resource': 'scheduled-run'})
        draft = draft_mapping(self.snapshot, changed, rules)
        self.assertNotIn('scheduling:run:delete', draft['entries'][0]['targetActions'])
        rule['sourceAction'] = 'scheduling:run:read'
        self.assertEqual([], draft_mapping(self.snapshot, self.catalog, rules)['entries'])

    def test_same_old_audit_code_maps_to_exact_owner_scope(self):
        snapshot = parse_snapshot(capture({
            'permission': [row('permission', id=2, tenant_id=9, permission_code='scheduling:audit:view', enabled=1),
                           row('permission', id=5, tenant_id=None, permission_code='scheduling:audit:view', enabled=1)],
            'role': [row('role', id=3, tenant_id=9, role_level='TENANT', enabled=1),
                     row('role', id=6, tenant_id=None, role_level='PLATFORM', enabled=1)],
            'role_permission': [row('role_permission', id=4, tenant_id=9, role_id=3, permission_id=2),
                                row('role_permission', id=7, tenant_id=None, role_id=6, permission_id=5)],
        }))
        snapshot.update(environment='test', database='owned_fixture')
        reviewed = json.loads(Path(__file__).with_name('reviewed_action_rules.json').read_text())
        rules = {'schemaVersion': 1, 'rules': [r for r in reviewed['rules'] if r['sourceAction'] == 'scheduling:audit:view']}
        catalog = {'schemaVersion': 1, 'operations': [
            {'action': prefix + 'scheduling:audit:' + verb, 'resource': 'scheduling-audit'}
            for prefix in ('', 'platform:') for verb in ('list', 'read')]}
        mapped = draft_mapping(snapshot, catalog, rules)
        by_id = {entry['permissionId']: entry['targetActions'] for entry in mapped['entries']}
        self.assertEqual(['scheduling:audit:list', 'scheduling:audit:read'], by_id[2])
        self.assertEqual(['platform:scheduling:audit:list', 'platform:scheduling:audit:read'], by_id[5])
        result = plan(snapshot, catalog, mapped)
        self.assertTrue(result['actionMappingComplete'])
        self.assertFalse(result['cutoverReady'])
        rules['rules'] = [r for r in rules['rules'] if r['sourceScope'] == 'PLATFORM']
        partial = draft_mapping(snapshot, catalog, rules)
        self.assertEqual([2], plan(snapshot, catalog, partial)['missingPermissionIds'])

    def test_scope_rules_reject_overlap_in_either_order_and_unknown_scope(self):
        base = {key: value for key, value in self.mapping['entries'][0].items() if key != 'permissionId'}
        scoped = {**base, 'sourceScope': 'TENANT'}
        for rules in ([base, scoped], [scoped, base], [scoped, scoped], [{**base, 'sourceScope': 'ORG'}]):
            with self.subTest(rules=rules), self.assertRaises(ValueError):
                draft_mapping(self.snapshot, self.catalog, {'schemaVersion': 1, 'rules': rules})

    def test_reviewed_audit_reads_never_imply_export_and_platform_ops_do_not_map_tenant_grants(self):
        reviewed = json.loads(Path(__file__).with_name('reviewed_action_rules.json').read_text())
        targets = {a for rule in reviewed['rules'] for a in rule['targetActions']}
        catalog = {'schemaVersion': 1, 'operations': [
            {'action': a, 'resource': 'fixture-resource'} for a in sorted(targets | {'platform:dict:item:future', 'platform:idempotent:record:future'})]}
        for old in ('system:audit:auth:view', 'system:audit:authentication:view', 'dict:platform:manage', 'idempotent:ops:view', 'scheduling:cluster:view'):
            snapshot = parse_snapshot(capture({
                'permission': [row('permission', id=2, tenant_id=9, permission_code=old, enabled=1),
                               row('permission', id=5, tenant_id=None, permission_code=old, enabled=1)],
                'role': [row('role', id=3, tenant_id=9, role_level='TENANT', enabled=1),
                         row('role', id=6, tenant_id=None, role_level='PLATFORM', enabled=1)],
                'role_permission': [row('role_permission', id=4, tenant_id=9, role_id=3, permission_id=2),
                                    row('role_permission', id=7, tenant_id=None, role_id=6, permission_id=5)],
            }))
            snapshot.update(environment='test', database='owned_fixture')
            mapped = draft_mapping(snapshot, catalog, reviewed)
            result = plan(snapshot, catalog, mapped)
            if old.startswith('system:audit:'):
                self.assertEqual([], result['missingPermissionIds'])
                self.assertTrue(all(a.endswith(':read') for entry in mapped['entries'] for a in entry['targetActions']))
            else:
                self.assertEqual([2], result['missingPermissionIds'])
                self.assertEqual([5], [entry['permissionId'] for entry in mapped['entries']])
                self.assertTrue(all(a.startswith('platform:') and not a.endswith(':future') for a in mapped['entries'][0]['targetActions']))
            self.assertFalse(result['cutoverReady'])

    def test_bundle_binds_mapping_and_assessment_and_keeps_missing_sources(self):
        result = bundle(self.snapshot, self.catalog, {'schemaVersion': 1, 'rules': []})
        self.assertEqual([2], result['assessment']['missingPermissionIds'])
        self.assertEqual(digest(result['mapping']), result['assessment']['mappingSha256'])
        self.assertEqual(self.snapshot['sourceSha256'], result['mapping']['sourceSha256'])
        self.assertFalse(result['cutoverReady'])
        self.assertFalse(result['assessment']['actionMappingComplete'])
        self.assertEqual(self.snapshot['sourceSha256'], result['sourceConditions']['sourceSha256'])
        self.assertFalse(result['sourceConditions']['dataConditionConversionComplete'])
        self.assertEqual([4], [edge['sourceRelationId'] for edge in result['sourceConditions']['authorityEdges']])

    def test_draft_cli_persists_gaps_with_failure_exit_without_exposing_source_ids(self):
        with tempfile.TemporaryDirectory() as folder:
            args = [sys.executable, str(Path(__file__).with_name('draft_action_mapping.py'))]
            for name, data in [('snapshot', self.snapshot), ('catalog', self.catalog),
                               ('rules', {'schemaVersion': 1, 'rules': []})]:
                path = Path(folder) / (name + '.json')
                path.write_text(json.dumps(data))
                args += ['--' + name, str(path)]
            output = Path(folder) / 'bundle.json'
            args += ['--output', str(output)]
            completed = subprocess.run(args, capture_output=True, text=True)
            self.assertEqual(1, completed.returncode)
            summary = json.loads(completed.stdout)
            self.assertEqual(1, summary['missingPermissionCount'])
            self.assertNotIn('missingPermissionIds', summary)
            self.assertNotIn('mappedEdges', summary)
            self.assertEqual(0o600, output.stat().st_mode & 0o777)
            saved = output.read_bytes()
            self.assertEqual([2], json.loads(saved)['assessment']['missingPermissionIds'])
            rejected = subprocess.run(args, capture_output=True, text=True)
            self.assertNotEqual(0, rejected.returncode)
            self.assertEqual(saved, output.read_bytes())

    def test_unused_rules_are_still_validated_and_duplicate_source_rules_rejected(self):
        rule = {'sourceAction': 'unused:source:action', 'targetActions': ['missing:target:action'], 'evidence': 'reviewed'}
        with self.assertRaises(ValueError):
            draft_mapping(self.snapshot, self.catalog, {'schemaVersion': 1, 'rules': [rule]})
        rule['targetActions'] = ['scheduling:run:read']
        with self.assertRaises(ValueError):
            draft_mapping(self.snapshot, self.catalog, {'schemaVersion': 1, 'rules': [rule, rule]})

    def test_explicit_finite_mapping_preserves_each_relation_without_claiming_equivalence(self):
        result = plan(self.snapshot, self.catalog, self.mapping)
        self.assertTrue(result['actionMappingComplete'])
        self.assertFalse(result['cutoverReady'])
        self.assertEqual(4, result['mappedEdges'][0]['sourceRelationId'])
        self.assertEqual(9, result['mappedEdges'][0]['tenantId'])
        self.assertEqual(2, len(result['mappedEdges'][0]['targets']))
        self.assertIn('semantic-equivalence', result['remainingGates'])

    def test_missing_mapping_blocks_without_silently_discarding_relation(self):
        self.mapping['entries'] = []
        result = plan(self.snapshot, self.catalog, self.mapping)
        self.assertFalse(result['actionMappingComplete'])
        self.assertEqual([2], result['missingPermissionIds'])

    def test_new_catalog_actions_never_get_implicitly_granted_by_old_wildcard(self):
        changed = copy.deepcopy(self.catalog)
        changed['operations'].append({'action': 'scheduling:run:delete', 'resource': 'scheduled-run'})
        with self.assertRaises(ValueError):
            plan(self.snapshot, changed, self.mapping)
        self.mapping['catalogSha256'] = digest(changed)
        result = plan(self.snapshot, changed, self.mapping)
        self.assertEqual(2, len(result['mappedEdges'][0]['targets']))

    def test_unknown_empty_duplicate_or_wildcard_target_is_rejected(self):
        for targets in [[], ['scheduling:*'], ['scheduling:run:unknown'],
                        ['scheduling:run:read', 'scheduling:run:read']]:
            with self.subTest(targets=targets), self.assertRaises(ValueError):
                changed = copy.deepcopy(self.mapping)
                changed['entries'][0]['targetActions'] = targets
                plan(self.snapshot, self.catalog, changed)

    def test_source_tampering_cross_scope_and_dangling_edges_rejected(self):
        for field, value in [('tenant_id', 99), ('permission_id', 999), ('role_id', 999)]:
            changed = copy.deepcopy(self.snapshot)
            changed['relations']['role_permission'][0][field] = value
            changed['sourceSha256'] = digest(changed['relations'])
            mapping = {**self.mapping, 'sourceSha256': changed['sourceSha256']}
            with self.subTest(field=field), self.assertRaises(ValueError):
                plan(changed, self.catalog, mapping)
        changed = copy.deepcopy(self.snapshot)
        changed['relations']['permission'][0]['permission_code'] = 'scheduling:other:read'
        with self.assertRaises(ValueError):
            plan(changed, self.catalog, self.mapping)

    def test_identical_relations_in_another_environment_are_not_interchangeable(self):
        changed = {**self.snapshot, 'environment': 'different'}
        with self.assertRaises(ValueError):
            plan(changed, self.catalog, self.mapping)

    def test_disabled_authority_is_not_enabled_by_mapping(self):
        self.snapshot['relations']['permission'][0]['enabled'] = 0
        self.snapshot['sourceSha256'] = digest(self.snapshot['relations'])
        self.mapping['sourceSha256'] = self.snapshot['sourceSha256']
        result = plan(self.snapshot, self.catalog, self.mapping)
        self.assertEqual(0, result['mappedEdges'][0]['sourceEnabled'])
        self.assertFalse(result['cutoverReady'])

    def test_reviewed_numbering_splits_do_not_expand_to_other_operations(self):
        rules = json.loads(Path(__file__).with_name('reviewed_action_rules.json').read_text())
        actions = {action for rule in rules['rules'] for action in rule['targetActions']}
        catalog = {'schemaVersion': 1, 'operations': [
            {'action': action, 'resource': 'fixture-resource'} for action in sorted(actions)
        ] + [{'action': 'numbering:allocation:future', 'resource': 'fixture-resource'}]}
        expected = {
            'numbering:rule:read': {'numbering:rule:read', 'numbering:rule:audit:read'},
            'numbering:rule:publish': {'numbering:rule:publish'},
            'numbering:rule:create': {'numbering:rule:create'},
            'numbering:number:read': {'numbering:allocation:list', 'numbering:allocation:history:read',
                                     'numbering:allocation:export', 'numbering:sequence:read'},
            'numbering:flow:write': {'numbering:flow:external:register', 'numbering:flow:relation:link'},
            'numbering:governance:read': {'numbering:governance:quota:read', 'numbering:governance:template:diff'},
            'numbering:regulatory:approve': {'numbering:regulatory:approve', 'numbering:regulatory:reject'},
        }
        for source, targets in expected.items():
            with self.subTest(source=source):
                snapshot = copy.deepcopy(self.snapshot)
                snapshot['relations']['permission'][0]['permission_code'] = source
                snapshot['sourceSha256'] = digest(snapshot['relations'])
                draft = draft_mapping(snapshot, catalog, rules)
                result = plan(snapshot, catalog, draft)
                self.assertEqual(targets, {x['action'] for x in result['mappedEdges'][0]['targets']})
                self.assertEqual(9, result['mappedEdges'][0]['tenantId'])
                self.assertFalse(result['cutoverReady'])

    def test_reviewed_lifecycle_commands_preserve_scope_and_do_not_imply_other_commands(self):
        rules = json.loads(Path(__file__).with_name('reviewed_action_rules.json').read_text())
        catalog = {'schemaVersion': 1, 'operations': [
            {'action': action, 'resource': 'fixture-resource'}
            for action in sorted({a for rule in rules['rules'] for a in rule['targetActions']})
        ] + [{'action': 'platform:tenant:profile:update', 'resource': 'tenant-profile'},
             {'action': 'platform:tenant:lifecycle:future', 'resource': 'tenant-lifecycle'}]}
        for verb in ('freeze', 'unfreeze', 'decommission', 'delete'):
            with self.subTest(verb=verb):
                snapshot = copy.deepcopy(self.snapshot)
                for table in ('permission', 'role', 'role_permission'):
                    snapshot['relations'][table][0]['tenant_id'] = None
                snapshot['relations']['permission'][0]['permission_code'] = 'system:tenant:' + verb
                snapshot['sourceSha256'] = digest(snapshot['relations'])
                result = plan(snapshot, catalog, draft_mapping(snapshot, catalog, rules))
                edge = result['mappedEdges'][0]
                self.assertIsNone(edge['tenantId'])
                self.assertEqual({'platform:tenant:' + verb}, {x['action'] for x in edge['targets']})
                self.assertEqual(self.snapshot['relations']['role_permission'][0]['id'], edge['sourceRelationId'])
                self.assertFalse(result['cutoverReady'])

    def test_cli_writes_restricted_file_refuses_overwrite_and_hides_relation_ids(self):
        with tempfile.TemporaryDirectory() as folder:
            args = [sys.executable, str(Path(__file__).with_name('conversion_mapping.py'))]
            for name, data in [('snapshot', self.snapshot), ('catalog', self.catalog), ('mapping', self.mapping)]:
                path = Path(folder) / (name + '.json')
                path.write_text(json.dumps(data))
                args += ['--' + name, str(path)]
            output = Path(folder) / 'result.json'
            args += ['--output', str(output)]
            process = subprocess.run(args, capture_output=True, text=True)
            self.assertEqual(0, process.returncode, process.stderr)
            self.assertEqual(0o600, os.stat(output).st_mode & 0o777)
            self.assertNotIn('roleId', process.stdout)
            self.assertNotIn('sourceRelationId', process.stdout)
            self.assertFalse(json.loads(process.stdout)['cutoverReady'])
            self.assertNotEqual(0, subprocess.run(args, capture_output=True).returncode)


if __name__ == '__main__':
    unittest.main()
