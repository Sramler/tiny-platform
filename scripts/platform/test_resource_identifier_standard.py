import copy,json,unittest
from pathlib import Path
import resource_identifier_standard as m
class IdentifierStandardTest(unittest.TestCase):
 def setUp(self):self.plan=json.loads(Path(__file__).with_name('resource-identifier-standard-reviewed.json').read_text())
 def test_finite_namespaces_and_no_permission_or_action_mutations(self):
  rows=m.validate(self.plan);self.assertEqual({k:sum(r['carrier']==k for r in rows) for k in m.TABLES},{'MENU':21,'UI_ACTION':15,'API_ENDPOINT':141})
  for line in m.sql(self.plan).splitlines()[1:]:
   self.assertRegex(line,r'^UPDATE (menu|ui_action|api_endpoint) SET name=')
   self.assertNotIn('SET action_key=',line);self.assertNotIn('permission=',line)
 def test_normalization_is_explicit_and_idempotent(self):
  for before,after in [('platformUsers','platform-users'),('identity.global.create','identity-global-create'),('tenant-control-get--sys-tenants','tenant-control-get-sys-tenants')]:
   self.assertEqual(m.normalize(before),after);self.assertEqual(m.normalize(after),after)
 def test_collisions_halt_and_reverse_keeps_namespace_owner_and_path(self):
  change=m.migration(self.plan)['databaseChangeLog'][0]['changeSet'];self.assertEqual(change['preConditions'][0],{'onFail':'HALT'})
  self.assertIn('collisions',change['preConditions'][-1]['sqlCheck']['sql'])
  for r in self.plan['entries']:
   g=m.guard(r,True);self.assertIn('id='+str(r['id']),g);self.assertIn(m.lit(r['newName']),g);self.assertIn(m.lit(r['path']),g)
 def test_unsupported_scope_and_changes_rejected(self):
  p=copy.deepcopy(self.plan);p['entries'][0]['permission']='test'
  with self.assertRaises(ValueError):m.validate(p)
  p=copy.deepcopy(self.plan);p['entries'].append(p['entries'][0])
  with self.assertRaises(ValueError):m.validate(p)
 def test_checked_in_migration_is_reproducible(self):
  self.assertEqual(json.loads((m.ROOT/'tiny-platform-boot/src/main/resources/db/changelog/476-unified-resource-identifiers.json').read_text()),m.migration(self.plan))
if __name__=='__main__':unittest.main()
