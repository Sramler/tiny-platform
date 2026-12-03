import copy,unittest,uuid
from build_generation_governance_plan import build

class BuilderTests(unittest.TestCase):
 def setUp(self):
  self.points=['workload-source.read','workload-source.propose','workload-source.revoke','workload-source.approve','demo.usage.native.platform.generate','demo.usage.native.platform.create','demo.generation.technical.platform.fail','demo.generation.technical.platform.expire','demo.generation.technical.platform.cleanup']
  self.registry={'database':'tiny_web','serverUuid':'same','head':{'revision':10,'digest':'a'*64},'definitions':[{'action':'from-config-'+str(i),'resourceType':'from-config-resource','revision':10,'fieldCapabilities':{'readable':[],'writable':['configured-field']} if p.endswith('.create') else None} for i,p in enumerate(self.points)],'bindings':[{'executionPoint':p,'action':'from-config-'+str(i),'revision':10} for i,p in enumerate(self.points)]}
  self.snapshot={'mode':'SNAPSHOT','registryVersion':'10:'+'a'*64,'binding':{'database':'tiny_web','serverUuid':'same'},'runtimeSha256':'b'*64,'proposer':{'userId':1481},'reviewer':{'userId':3289},'navigationCatalog':{'catalogRevision':'c'*64,'nodes':[{'key':'MENU:1','actionKey':'','parentKey':None,'enabled':True}]+[{'key':'UI_ACTION:'+str(i+2),'actionKey':p,'parentKey':'MENU:1','enabled':True} for i,p in enumerate(['workload-sources-tab','workload-source-propose','workload-source-revoke','workload-source-approve'])]}}
  self.reservation={'plan':{'jobId':str(uuid.UUID(int=1)),'commandId':str(uuid.UUID(int=2)),'productCode':'RV20261031DEMOAUTH','expectedRows':2,'firstRowId':'101','lastRowId':'102','inputHash':'1'*64,'definitionHash':'2'*64},'status':'RESERVED','expiresAt':'2026-11-17T06:30:00Z','sourceHash':'3'*64,'releaseEpoch':'17','preparation':None}
 def run_build(self):return build(self.reservation,self.registry,self.snapshot,str(uuid.UUID(int=3)),'PURE_TEST','2026-11-17T06:00:00Z','2026-11-17T06:30:00Z')
 def test_config_actions_fields_not_hardcoded(self):
  p=self.run_build();self.assertEqual(p['grantLimits']['limits'][1]['action'],'from-config-5');self.assertEqual(p['grantLimits']['limits'][1]['fieldRules']['writable'],['configured-field']);self.assertEqual(len(p['grantLimits']['limits']),5)
 def test_exact_rows_and_job(self):
  p=self.run_build();self.assertIn('101',str(p['grantLimits']));self.assertIn(self.reservation['plan']['jobId'],str(p['grantLimits']));self.assertIn('MENU:1',p['proposerNavigation']['selectedKeys'])
 def test_changed_window_rejected(self):
  self.reservation['expiresAt']='2026-11-17T06:31:00Z'
  with self.assertRaises(ValueError):self.run_build()
 def test_partial_registry_rejected(self):
  self.registry['bindings'][0]['revision']=9
  with self.assertRaises(ValueError):self.run_build()
 def test_duplicate_binding_rejected(self):
  self.registry['bindings'].append(copy.deepcopy(self.registry['bindings'][0]))
  with self.assertRaises(ValueError):self.run_build()
 def test_missing_parent_rejected(self):
  self.snapshot['navigationCatalog']['nodes'].pop(0)
  with self.assertRaises(ValueError):self.run_build()
 def test_already_prepared_rejected(self):
  self.reservation['preparation']={'previewId':'old'}
  with self.assertRaises(ValueError):self.run_build()
 def test_wrong_row_range_rejected(self):
  self.reservation['plan']['lastRowId']='103'
  with self.assertRaises(ValueError):self.run_build()
