import copy,json,unittest
from pathlib import Path
import resource_identifier_names as m
class IdentifierTest(unittest.TestCase):
 def setUp(self):self.plan=json.loads(Path(__file__).with_name('resource-identifier-names-reviewed.json').read_text())
 def test_all_17_are_explicit_and_historical_nodes_remain_separate(self):
  rows=m.validate(self.plan);self.assertEqual(len(rows),17)
  self.assertEqual(sum(not r['enabled'] for r in rows),4)
  self.assertTrue(all(r['newName'].startswith('retired-') for r in rows if not r['enabled']))
 def test_only_identifier_fields_are_written(self):
  for line in m.sql(self.plan).splitlines()[1:]:
   self.assertTrue(line.startswith('UPDATE ui_action SET name='));self.assertIn(',action_key=',line);self.assertNotIn('SET enabled',line);self.assertNotIn('permission=',line)
  self.assertIn("'MENU_CONFIG'",m.sql(self.plan))
 def test_collision_halts_instead_of_merging(self):
  changeset=m.migration(self.plan)['databaseChangeLog'][0]['changeSet']
  self.assertEqual(changeset['preConditions'][0],{'onFail':'HALT'})
  sql=changeset['preConditions'][-1]['sqlCheck']['sql'];self.assertIn('id<>',sql);self.assertIn('action_key',sql)
 def test_reverse_is_guarded_by_new_identity_and_preserves_owner_id(self):
  for r in self.plan['entries']:
   s=m.guard(r,True);self.assertIn('id='+str(r['id']),s);self.assertIn(m.lit(r['newName']),s);self.assertIn('enabled='+str(r['enabled']),s)
 def test_unsupported_changes_rejected_and_migration_reproducible(self):
  p=copy.deepcopy(self.plan);p['entries'][0]['permission']='new:permission:grant'
  with self.assertRaises(ValueError):m.validate(p)
  self.assertEqual(json.loads((m.ROOT/'tiny-platform-boot/src/main/resources/db/changelog/475-normalize-presentation-identifiers.json').read_text()),m.migration(self.plan))
if __name__=='__main__':unittest.main()
