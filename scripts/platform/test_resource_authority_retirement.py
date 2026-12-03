import copy,json,unittest
from pathlib import Path
import resource_authority_retirement as retirement

class RetirementTest(unittest.TestCase):
    def setUp(self):
        self.plan=json.loads(Path(__file__).with_name('resource-authority-retirement-reviewed.json').read_text())
    def test_only_reviewed_twenty_menu_resource_carriers(self):
        rows=retirement.validate(self.plan)
        self.assertEqual(len(rows),20)
        self.assertEqual({r['tenantId'] for r in rows},{None,1})
        self.assertTrue(all(r['name'].startswith(('menu-','resource-','system-menu-','system-resource-')) for r in rows))
    def test_references_and_converted_retirement_are_mandatory(self):
        for row in retirement.validate(self.plan):
            sql=retirement.guard(row)
            for guard in ['u.enabled=0','role_navigation_grant','parent_ui_action_id=u.id','ui_action_api_dependency','pbac_platform_delete_initialization','RETIRE_NO_ALLOW','p.enabled=0','q.negated=0','COUNT(*)','resource_lineage_repair_receipt']:
                self.assertIn(guard,sql)
    def test_successors_require_same_scope_parent_active_permission_and_api(self):
        sql=retirement.guard(self.plan['entries'][12])
        for guard in ['n.tenant_id <=> u.tenant_id','n.resource_level=u.resource_level','m.enabled=1','m.type=1',"t.presentation_kind='TAB'",'e.enabled=1','p.enabled=1']:
            self.assertIn(guard,sql)
    def test_archives_before_deleting_and_never_transfers_grants(self):
        sql=retirement.sql(self.plan)
        self.assertLess(sql.index('INSERT INTO resource_lineage_repair_receipt'),sql.index('DELETE q'))
        for table in ['role_navigation_grant','role_permission','role_assignment','permission','pbac_grant_condition','api_endpoint']:
            for verb in ['UPDATE '+table+' ','INSERT INTO '+table+'(','DELETE FROM '+table+' ']: self.assertNotIn(verb,sql)
        self.assertIn("'MENU_CONFIG'",sql)
        self.assertNotIn("'PERMISSIONS'",sql)
    def test_rollback_restores_disabled_originals_without_overwriting_existing_carriers(self):
        sql=retirement.rollback()
        self.assertIn('JSON_TABLE',sql)
        self.assertIn('NOT EXISTS(SELECT 1 FROM ui_action u WHERE u.id=j.id',sql)
        self.assertNotIn('SET enabled=1',sql)
        self.assertNotIn('DELETE',sql)
    def test_unreviewed_expansion_rejected_and_migration_reproducible(self):
        plan=copy.deepcopy(self.plan);plan['entries'][0]['enabled']=True
        with self.assertRaises(ValueError):retirement.validate(plan)
        plan=copy.deepcopy(self.plan);plan['entries'].append(plan['entries'][0])
        with self.assertRaises(ValueError):retirement.validate(plan)
        root=Path(__file__).resolve().parents[2]
        self.assertEqual(json.loads((root/'tiny-platform-boot/src/main/resources/db/changelog/473-unreferenced-authority-carriers.json').read_text()),retirement.migration(self.plan))
if __name__=='__main__':unittest.main()
