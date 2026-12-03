"""Real owned TCP child lifecycle; cluster transport/MySQL identity response explicitly controlled."""
import unittest,tempfile,json,os,socket,subprocess,sys,types,time
from pathlib import Path
from unittest.mock import patch
import with_maintenance_port_forward as wrapper
class PortLifecycleTests(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.root=Path(self.tmp.name);self.pid=self.root/'owned.pid';self.output=self.root/'child.json'
  self.fake=self.root/'fake_pf.py';self.fake.write_text("import sys,socket,os,time\nfrom pathlib import Path\nPath(sys.argv[1]).write_text(str(os.getpid()))\ns=socket.socket();s.bind(('127.0.0.1',int(sys.argv[-1].split(':')[0])));s.listen();time.sleep(60)\n")
  with socket.socket()as s:s.bind(('127.0.0.1',0));self.port=s.getsockname()[1]
  self.binding=self.root/'binding.json';self.binding.write_text(json.dumps({'database':'tiny_web','serverUuid':'owned-server'}));self.binding.chmod(0o600)
  self.transport=self.root/'transport.json';self.transport.write_text(json.dumps({'jdbcUrl':f'jdbc:mysql://127.0.0.1:{self.port}/tiny_web','username':'owned-root','password':'owned-secret-not-emitted','storedTimeZone':'UTC'}));self.transport.chmod(0o600)
  self.child=self.root/'child.py';self.child.write_text("import os,json,sys\nfrom pathlib import Path\nPath(sys.argv[1]).write_text(json.dumps({k:os.environ[k] for k in ('DB_HOST','DB_PORT','DB_USER','DB_PASSWORD','MYSQL_PWD')}))\n")
  self.mysql_server='owned-server';self.original_run=subprocess.run
  loader=types.SimpleNamespace(exec_module=lambda module:None);self.spec=types.SimpleNamespace(loader=loader);self.cluster=types.SimpleNamespace(KUBE=[sys.executable,str(self.fake),str(self.pid)])
 def tearDown(self):self.tmp.cleanup()
 def execute(self):
  def controlled_run(argv,**kw):
   if argv[0]=='mysql':
    self.assertTrue(kw['capture_output']);self.assertNotIn('owned-secret-not-emitted',' '.join(argv));return subprocess.CompletedProcess(argv,0,('tiny_web\t'+self.mysql_server+'\n').encode(),b'')
   return self.original_run(argv,**kw)
  argv=['wrapper','--binding',str(self.binding),'--transport',str(self.transport),'--port',str(self.port),'--',sys.executable,str(self.child),str(self.output)]
  with patch.object(sys,'argv',argv),patch.object(wrapper.importlib.util,'spec_from_file_location',return_value=self.spec),patch.object(wrapper.importlib.util,'module_from_spec',return_value=self.cluster),patch.object(wrapper.subprocess,'run',side_effect=controlled_run):return wrapper.main()
 def dead_owned(self):
  pid=int(self.pid.read_text())
  with self.assertRaises(ProcessLookupError):os.kill(pid,0)
 def test_success_exact_env_and_only_owned_process_stopped(self):
  other=subprocess.Popen([sys.executable,'-c','import time;time.sleep(60)'])
  try:
   self.assertEqual(self.execute(),0);data=json.loads(self.output.read_text());self.assertEqual(data,{'DB_HOST':'127.0.0.1','DB_PORT':str(self.port),'DB_USER':'owned-root','DB_PASSWORD':'owned-secret-not-emitted','MYSQL_PWD':'owned-secret-not-emitted'});self.dead_owned();self.assertIsNone(other.poll())
  finally:other.terminate();other.wait()
 def test_wrong_server_refuses_child_and_cleans_owned(self):
  self.mysql_server='foreign-server';self.assertRaises(ValueError,self.execute);self.assertFalse(self.output.exists());self.dead_owned()
 def test_occupied_port_starts_no_process(self):
  with socket.socket()as s:s.bind(('127.0.0.1',self.port));s.listen();self.assertRaises(OSError,self.execute)
  self.assertFalse(self.pid.exists());self.assertFalse(self.output.exists())
 def test_wrong_database_refuses_before_process(self):
  d=json.loads(self.transport.read_text());d['jdbcUrl']=d['jdbcUrl'].replace('tiny_web','tiny_platform');self.transport.write_text(json.dumps(d));self.assertRaises(ValueError,self.execute);self.assertFalse(self.pid.exists())
if __name__=='__main__':unittest.main()
