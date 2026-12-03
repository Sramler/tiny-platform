"""Local acceptance-tool contracts: no network, accounts, grants or database writes."""
import copy, datetime as dt, importlib.util, tempfile, unittest
from pathlib import Path
spec=importlib.util.spec_from_file_location('generation_console',Path(__file__).with_name('formal_console.py'))
m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
class GenerationReceiptTest(unittest.TestCase):
 def fixture(self,result,status=200):
  temporary=tempfile.TemporaryDirectory();self.addCleanup(temporary.cleanup)
  now=dt.datetime(2026,11,17,tzinfo=dt.timezone.utc);c=m.Console(temporary.name,clock=lambda:now)
  preview={'previewId':'preview','commandId':'command','expiresAt':(now+dt.timedelta(minutes=4)).isoformat()}
  c.state.update(started=True,endsAt=(now+dt.timedelta(minutes=30)).isoformat(),prepared=dict(preview,jobId='job',firstRowId='1',lastRowId='2'),prepareResponse=preview,generationCommandId='command',source={'sourceId':'source'},proposal={'sourceId':'source','startsAt':now.isoformat()})
  calls=[]
  class Session:
   def call(self,*args):calls.append(args);return status,result
  c.sessions={'admin':Session()};return c,calls
 def test_closed_approval_cannot_create_a_fresh_run(self):
  import json, uuid
  with tempfile.TemporaryDirectory() as directory:
   root=Path(directory);artifact=root/'approval.json'
   for reference in ('call_29585d25c23345d6b7d28c580dd0a0dc','call_47e5372e930147ddb913c584cd6f8148','call_d663f4db74a043aeaffe5b81255989d1'):
    artifact.write_text(json.dumps({'status':'APPROVED','userApprovalReference':reference,'runId':str(uuid.uuid4()),'scope':m.Console.approved_scope()}))
    with self.assertRaises(ValueError):m.Console.new_approved_run(root/'new-run',artifact)
    self.assertFalse((root/'new-run'/'journal.json').exists())
 def receipt(self):
  return {'mutation':None,'generation':{'jobId':'job','revision':'2','status':'PENDING','expectedRows':2,'stagedRows':0,'authorityUntil':'2026-11-17T00:20:00+00:00'}}
 def test_complete_exact_receipt_allows_observation_but_never_second_commit(self):
  c,calls=self.fixture(self.receipt());self.assertEqual(200,c.commit_generation()[0]);self.assertNotIn('unresolved',c.state)
  with self.assertRaises(ValueError):c.commit_generation()
  self.assertEqual(1,len(calls))
 def test_malformed_success_preserves_unknown_and_blocks_all_next_writes(self):
  invalid=[]
  for key,value in [('jobId','other'),('revision','02'),('expectedRows',3),('stagedRows',3),('authorityUntil','2026-11-17T00:31:00+00:00'),('authorityUntil','2026-11-17T00:20:00'),('status','PREPARING')]:
   r=copy.deepcopy(self.receipt());r['generation'][key]=value;invalid.append(r)
  invalid.extend([{},None,{'mutation':{},'generation':self.receipt()['generation']}])
  for r in invalid:
   with self.subTest(receipt=r):
    c,calls=self.fixture(r)
    with self.assertRaises(ValueError):c.commit_generation()
    self.assertIn('unresolved',c.state)
    with self.assertRaises(ValueError):c._write('admin','/platform/workload-sources/proposals',{})
    self.assertEqual(1,len(calls))
 def test_server_failure_remains_unknown(self):
  c,calls=self.fixture({'error':'failure'},500);self.assertEqual(500,c.commit_generation()[0]);self.assertIn('unresolved',c.state)
  with self.assertRaises(ValueError):c.commit_generation()
  self.assertEqual(1,len(calls))
if __name__=='__main__':unittest.main()
