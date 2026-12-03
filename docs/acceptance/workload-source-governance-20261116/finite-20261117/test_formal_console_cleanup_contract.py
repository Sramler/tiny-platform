import importlib.util, unittest, tempfile, datetime as dt, json
from pathlib import Path
spec=importlib.util.spec_from_file_location('cleanup_contract',Path(__file__).with_name('formal_console.py'));m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
class UnknownCleanupTest(unittest.TestCase):
 def test_unknown_commit_blocks_replay_and_all_other_writes_but_allows_reads(self):
  for failure in ('transport','500','bad200'):
   with self.subTest(failure=failure),tempfile.TemporaryDirectory() as directory:
    now=dt.datetime.now(dt.timezone.utc);c=m.Console(directory,clock=lambda:now);command='bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb';calls=[]
    c.state.update(started=True,endsAt=(now+dt.timedelta(minutes=5)).isoformat(),prepared={'jobId':'job','firstRowId':'13','lastRowId':'14','expectedRows':2},deleteAttempts={'13':{'request':{'commandId':command,'input':{'targets':[{'id':'13','revision':'7'}]}},'prepareResult':{'status':200,'response':{'commandId':command,'previewId':'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','verb':'delete','expiresAt':(now+dt.timedelta(minutes=5)).isoformat()}}}})
    class Session:
     def call(self,path,body=None,method=None):
      calls.append(path)
      if body is None:return 200,{'id':'13','revision':'7','definition':{'productCode':m.CODE}}
      if failure=='transport':raise TimeoutError('lost response')
      if failure=='500':return 500,{'message':'unknown'}
      return 200,{'mutation':{'affectedIds':['14']}}
    c.sessions={'admin':Session()}
    if failure=='500':self.assertEqual(500,c.commit_row_delete('13')[0])
    else:
     with self.assertRaises((TimeoutError,ValueError)):c.commit_row_delete('13')
    saved=json.loads((Path(directory)/'journal.json').read_text());self.assertTrue(saved['unresolved']);self.assertTrue(saved['deleteAttempts']['13']['commitAttempted'])
    with self.assertRaises(ValueError):c.commit_row_delete('13')
    with self.assertRaises(ValueError):c._write('admin','/platform/workload-sources/proposals',{})
    self.assertEqual(1,len(calls));self.assertEqual(200,c.read_generated_row('13')[0]);self.assertEqual(2,len(calls))
if __name__=='__main__':unittest.main()
