import copy
import json
from pathlib import Path
import unittest
import resource_display_names as titles


class DisplayNamesTest(unittest.TestCase):
    def setUp(self):
        self.plan = json.loads(Path(__file__).with_name('resource-display-names-reviewed.json').read_text())

    def test_only_title_and_update_time_change_on_exact_old_metadata(self):
        rows = titles.validate(self.plan)
        for row in rows:
            command = titles.sql([row]).splitlines()[-1]
            self.assertRegex(command, r'^UPDATE (menu|ui_action|api_endpoint) SET title=')
            self.assertNotIn('SET name=', command)
            self.assertIn('updated_at=NOW() WHERE BINARY resource_level=', command)
            self.assertIn('BINARY title=BINARY ' + titles.literal(row['oldTitle']), command)
            self.assertIn(titles.literal(row['name']), command)
            self.assertIn(titles.literal(row['path']), command)
            self.assertIn('tenant_id <=> ' + ('NULL' if row['tenantId'] is None else str(row['tenantId'])), command)
            if row['carrier'] == 'API_ENDPOINT':
                self.assertIn('BINARY method=BINARY ' + titles.literal(row['method']), command)

    def test_reverse_is_guarded_by_exact_new_title(self):
        for row in titles.validate(self.plan):
            command = titles.sql([row], True).splitlines()[-1]
            self.assertIn('SET title=' + titles.literal(row['oldTitle']), command)
            self.assertIn('BINARY title=BINARY ' + titles.literal(row['newTitle']), command)

    def test_customized_or_renamed_resources_do_not_match_old_identity(self):
        row = self.plan['entries'][0]
        guard = titles.predicate(row)
        custom = copy.deepcopy(row); custom['oldTitle'] = '客户自定义展示名称'
        self.assertNotEqual(guard, titles.predicate(custom))
        custom = copy.deepcopy(row); custom['tenantId'] = 99999
        self.assertNotEqual(guard, titles.predicate(custom))
        custom = copy.deepcopy(row); custom['name'] += '-custom'
        self.assertNotEqual(guard, titles.predicate(custom))

    def test_invalid_or_expanded_mutations_are_rejected(self):
        for key, value in [('permission', 'anything'), ('enabled', True), ('id', 12)]:
            plan = copy.deepcopy(self.plan); plan['entries'][0][key] = value
            with self.assertRaises(ValueError): titles.validate(plan)
        plan = copy.deepcopy(self.plan); plan['entries'].append(plan['entries'][0])
        with self.assertRaises(ValueError): titles.validate(plan)

    def test_navigation_changes_signal_menu_config_only(self):
        for kind in titles.TABLES:
            row = next(r for r in self.plan['entries'] if r['carrier'] == kind)
            signal = titles.version_signal([row])
            self.assertEqual(bool(signal), kind != 'API_ENDPOINT')
            if signal:
                self.assertIn('MENU_CONFIG', signal)
                self.assertNotIn('PERMISSIONS', signal)

    def test_checked_in_migration_is_reproducible(self):
        root = Path(__file__).resolve().parents[2]
        path = root / 'tiny-platform-boot/src/main/resources/db/changelog/472-reviewed-resource-display-names.json'
        self.assertEqual(json.loads(path.read_text()), titles.migration(self.plan))


if __name__ == '__main__': unittest.main()
