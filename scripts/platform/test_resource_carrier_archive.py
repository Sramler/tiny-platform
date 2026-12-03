import copy,json,unittest
from pathlib import Path
import resource_carrier_archive as a

class CarrierArchiveTest(unittest.TestCase):
 @classmethod
 def setUpClass(cls):cls.plan=json.loads(Path(__file__).with_name('resource-retired-carriers-reviewed.json').read_text())
 def test_every_disabled_carrier_is_classified_and_referenced_four_are_preserved(self):
  rows=a.validate(self.plan)
  self.assertEqual({t:sum(r['namespace']==t for r in rows) for t in a.NAMES},{'menu':22,'ui_action':114,'api_endpoint':264})
  self.assertEqual({r['source']['id'] for r in self.plan['preserved']},{64,66,68,70})
  self.assertFalse({r['source']['id'] for r in self.plan['preserved']} & {r['source']['id'] for r in rows if r['namespace']=='ui_action'})
 def test_schema_and_all_requirement_fields_are_lossless(self):
  for r in a.validate(self.plan):
   self.assertEqual(set(r['source']),set(a.SCHEMA[r['namespace']]))
   for req in r['requirements']:self.assertEqual(set(req),set(a.SCHEMA[r['namespace']+'_permission_requirement']))
  sql=a.rollback()
  for field in ('created_by','updated_by','requirement_group','sort_order','negated','requirements_revision'):self.assertIn('`'+field+'`',sql)
 def test_enabled_or_unreviewed_or_duplicate_sources_are_rejected(self):
  for field,value in [('enabled',1)]:
   p=copy.deepcopy(self.plan);p['entries'][0]['source'][field]=value
   with self.assertRaises(ValueError):a.validate(p)
  p=copy.deepcopy(self.plan);p['entries'][0]['grantRoles']=[1040]
  with self.assertRaises(ValueError):a.validate(p)
  p=copy.deepcopy(self.plan);p['entries'].append(p['entries'][0])
  with self.assertRaises(ValueError):a.validate(p)
 def test_reference_and_deployment_guards_prevent_active_or_referenced_deletion(self):
  for t in a.NAMES:
   r=next(r for r in self.plan['entries'] if r['namespace']==t);g=a.guard(r)
   self.assertIn('o.enabled=0',g);self.assertIn('role_navigation_grant',g);self.assertIn('COUNT(*)',g)
   if t=='ui_action':self.assertIn('parent_ui_action_id=o.id',g)
   if t=='api_endpoint':
    for fragment in ['api_resource_binding','PLATFORM_OR_TENANT','menu_api_dependency','ui_action_api_dependency']:self.assertIn(fragment,g)
 def test_compatible_api_deployment_is_not_a_retirement(self):
  p=copy.deepcopy(self.plan);r=next(r for r in p['entries'] if r['namespace']=='api_endpoint');r['deploymentProof']['binding']={'scope':'PLATFORM_OR_TENANT'}
  with self.assertRaises(ValueError):a.validate(p)
 def test_archive_is_immutable_and_parent_requires_all_children_eligible(self):
  self.assertTrue(all('immutable' in s for s in a.structure()[1:]))
  sql=a.sql(self.plan)
  self.assertLess(sql.index('INSERT INTO resource_carrier_archive'),sql.index('DELETE q'))
  self.assertIn('u.parent_menu_id=p.id AND c.id IS NULL',sql)
  for tab in ['role_permission','role_assignment','role_navigation_grant','permission','pbac_grant_condition','api_resource_binding']:
   for verb in ('UPDATE '+tab+' ','INSERT INTO '+tab+'(','DELETE FROM '+tab+' '):self.assertNotIn(verb,sql)
  self.assertNotIn('SET enabled=1',sql);self.assertNotIn('PERMISSIONS',sql)
 def test_checked_in_migration_is_reproducible(self):
  expected=json.loads((a.ROOT/'tiny-platform-boot/src/main/resources/db/changelog/474-reviewed-retired-carriers.json').read_text())
  self.assertEqual(expected,a.migration(self.plan))
if __name__=='__main__':unittest.main()
