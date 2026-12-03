import importlib.util, unittest, tempfile, datetime as dt
from pathlib import Path
spec=importlib.util.spec_from_file_location('formal',Path(__file__).with_name('formal_console.py'));m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
class GuardTest(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.c=m.Console(self.tmp.name);self.addCleanup(self.tmp.cleanup)
 def test_no_arbitrary_actor(self):
  with self.assertRaises(ValueError):self.c.login('other','x','x')
 def test_no_window_without_two_empty_roles(self):
  with self.assertRaises(ValueError):self.c.start({})
 def test_reject_old_shared_role_permission_ids(self):
  self.c.permissions={'read':'22199','propose':'22200','revoke':'22202'}
  with self.assertRaises(ValueError):self.c.save_grants('admin',{'read':'21340','propose':'22200','revoke':'22202'})
 def test_targets_bind_only_fixed_rows_and_job(self):
  self.c.state['prepared']={'jobId':'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','firstRowId':'1','lastRowId':'2','inputHash':'a'*64}
  values=self.c.targets();self.assertEqual(5,len(values));self.assertEqual(2,len(values[1]['condition']['conditions'][0]['conditions']))
  for target in values[2:]:self.assertEqual('aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',target['condition']['conditions'][0]['expected']['value'])
 def test_existing_journal_cannot_be_overwritten(self):
  self.c.persist()
  with self.assertRaises(ValueError):m.Console(self.tmp.name)
class ExpiryCleanupTest(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
  self.now=dt.datetime(2026,11,17,1,tzinfo=dt.timezone.utc)
  self.c=m.Console(self.tmp.name,clock=lambda:self.now)
  self.calls=[]
  class Session:
   def call(inner,path,body=None,method=None):
    self.calls.append((path,body,method));return (200,{'items':[{'principalId':'demo-generator','currentSource':{'sourceId':'new-source','generation':2,'revision':3,'status':'ACTIVE'}}]}) if path.endswith('/workloads?targetScopeType=PLATFORM') else (200,{})
  self.c.sessions={'admin':Session(),'reviewer':Session()}
  self.c.state.update(started=True,endsAt=(self.now-dt.timedelta(seconds=1)).isoformat(),roles={'admin':'5001','reviewer':'5002'},source={'sourceId':'new-source','generation':2},assignments={'admin':{'roleId':5001,'assignmentId':'new-assignment','expectedRevision':'1'}},requests={})
 def test_expired_new_grant_rejected(self):
  with self.assertRaises(ValueError):self.c._write('admin','/platform/workload-sources/proposals',{})
  self.assertEqual([],self.calls)
 def test_expired_exact_source_revoke_allowed_without_renewal(self):
  self.c.revoke_source();self.assertEqual('/platform/workload-sources/workloads?targetScopeType=PLATFORM',self.calls[0][0]);self.assertEqual('/platform/workload-sources/revoke',self.calls[-1][0]);self.assertEqual(3,self.calls[-1][1]['expectedRevision']);self.assertNotIn('endsAt',self.calls[-1][1])
 def test_expired_wrong_source_or_expiry_extension_rejected(self):
  for body in ({'sourceId':'old-source','generation':2,'expectedRevision':1,'reason':'test'}, {'sourceId':'new-source','generation':2,'expectedRevision':1,'reason':'test','endsAt':self.now.isoformat()}):
   with self.assertRaises(ValueError):self.c._write('admin','/platform/workload-sources/revoke',body,cleanup=True)
  self.assertEqual([],self.calls)
 def test_cleanup_flag_cannot_bypass_grant(self):
  with self.assertRaises(ValueError):self.c._write('admin','/platform/role-assignment-requests',{'actionType':'GRANT','targetUserId':1481,'roleIds':[5001]},cleanup=True)
  self.assertEqual([],self.calls)
 def test_expired_exact_assignment_revoke_allowed(self):
  self.c.precheck_assignment('admin','REVOKE');self.assertEqual('REVOKE',self.calls[0][1]['actionType']);self.assertNotIn('requestedEndTime',self.calls[0][1])
 def test_no_existing_role_cleanup(self):
  with self.assertRaises(ValueError):self.c._write('admin','/sys/roles/1040',{},'PUT',True)
  self.assertEqual([],self.calls)
class SupplementTest(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup);self.path=Path(self.tmp.name)
  self.state={'roles':{'admin':'4254','reviewer':'4255'},'requests':{},'assignments':{},'events':[],'started':False,'run':'test'}
  import json
  (self.path/'journal.json').write_text(json.dumps(self.state))
 def test_explicit_approval_required(self):
  with self.assertRaises(ValueError):m.Console.resume_generation_approval(self.path,'old-approval')
 def test_started_run_cannot_restart(self):
  import json
  self.state['started']=True;(self.path/'journal.json').write_text(json.dumps(self.state))
  with self.assertRaises(ValueError):m.Console.resume_generation_approval(self.path,'call_29585d25c23345d6b7d28c580dd0a0dc')
 def test_impossible_two_actor_route_refuses_before_window_and_grant(self):
  now=dt.datetime(2026,11,17,1,tzinfo=dt.timezone.utc)
  c=m.Console.resume_generation_approval(self.path,'call_29585d25c23345d6b7d28c580dd0a0dc',clock=lambda:now)
  class Session:
   def call(self,path,body=None,method=None):
    if method=='PUT':return 403,{'code':'DENIED'}
    if '/options?' in path:return 200,[{'id':'123','permissionCode':'platform:demo:usage:generate'}]
    return 200,{'selectedKeys':[],'businessPermissionIds':[]}
  c.sessions={'admin':Session(),'reviewer':Session()};c.permissions={}
  with self.assertRaisesRegex(ValueError,'cannot initialize its own reviewer'):c.begin_generation('123')
  self.assertFalse(c.state['started']);self.assertNotIn('endsAt',c.state)
  with self.assertRaises(ValueError):c.begin_generation('123')
 def test_binding_prepared_keeps_original_deadline(self):
  now=dt.datetime(2026,11,17,1,tzinfo=dt.timezone.utc)
  c=m.Console.resume_generation_approval(self.path,'call_29585d25c23345d6b7d28c580dd0a0dc',clock=lambda:now)
  end=(now+dt.timedelta(minutes=29)).isoformat();expiry=(now+dt.timedelta(minutes=4)).isoformat();cmd='aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'
  c.state.update(started=True,endsAt=end,generationCommandId=cmd,prepareResponse={'commandId':cmd,'previewId':'preview','expiresAt':expiry})
  result=c.bind_prepared_generation({'commandId':cmd,'previewId':'preview','expiresAt':expiry,'origin':'READ_ONLY_DATABASE_OF_FORMAL_PREPARE','productCode':m.CODE,'firstRowId':'1','lastRowId':'2','jobId':cmd,'inputHash':'a'*64})
  self.assertEqual(end,result['endsAt'])
  with self.assertRaises(ValueError):c.bind_prepared_generation(c.state['prepared'])
class HttpEnvelopeTest(unittest.TestCase):
 def test_console_body_matches_real_controller_fixture(self):
  import json
  with tempfile.TemporaryDirectory() as directory:
   c=m.Console(directory);c.state.update(started=True,endsAt=(dt.datetime.now(dt.timezone.utc)+dt.timedelta(minutes=1)).isoformat(),generationGrantSaved=True,generationCommandId='aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',approvalResults={'admin:GRANT':{'status':'APPLIED'}})
   bodies=[]
   class Session:
    def call(self,path,body,method):bodies.append(body);return 400,{}
   c.sessions={'admin':Session()};c.prepare_generation('2026-11-17')
   root=Path(__file__).resolve().parents[4]
   fixture=json.loads((root/'tiny-export/tiny-export-web/src/test/resources/workload-generation-prepare.json').read_text())
   self.assertEqual(fixture,bodies[0]);self.assertNotIn('verb',bodies[0]);self.assertNotIn('expected',bodies[0])
class ExactCommitTest(unittest.TestCase):
 def test_one_commit_retains_exact_preview_command_and_never_retries(self):
  now=dt.datetime.now(dt.timezone.utc)
  with tempfile.TemporaryDirectory() as directory:
   c=m.Console(directory,clock=lambda:now);response={'previewId':'preview','commandId':'command','expiresAt':(now+dt.timedelta(seconds=30)).isoformat()}
   c.state.update(started=True,endsAt=(now+dt.timedelta(minutes=5)).isoformat(),prepared=response,prepareResponse=response,generationCommandId='command',source={'sourceId':'source'},proposal={'sourceId':'source','startsAt':(now-dt.timedelta(seconds=1)).isoformat()})
   calls=[]
   class Session:
    def call(self,path,body,method):calls.append((path,body));return 202,{'generation':{}}
   c.sessions={'admin':Session()}
   with self.assertRaises(ValueError):c.commit_generation()
   self.assertIn('unresolved',c.state)
   self.assertEqual([('/demo/export-usage/commit/generate',{'previewId':'preview','commandId':'command'})],calls)
   with self.assertRaises(ValueError):c.commit_generation()
class UnassignedCleanupTest(unittest.TestCase):
 def test_unassigned_cleanup_does_not_fabricate_revocation(self):
  import json
  now=dt.datetime.now(dt.timezone.utc)
  with tempfile.TemporaryDirectory() as directory:
   c=m.Console(directory,clock=lambda:now);c.permissions={'read':'22199','approve':'22201'};c.state.update(started=True,endsAt=(now-dt.timedelta(seconds=1)).isoformat(),roles={'admin':'4254','reviewer':'4255'})
   calls=[]
   class Session:
    def call(self,path,body=None,method=None):
     calls.append((path,body,method));return (403,{}) if body is None else (200,{})
   c.sessions={'admin':Session()}
   proof={'origin':'READ_ONLY_DATABASE','database':'tiny_web','serverUuid':'dc67ad14-9914-11f0-8286-9863279b9310','roleId':'4255','targetUserId':'3289','assignmentRows':0,'pendingOrAppliedRequests':0,'capturedAt':now.isoformat()}
   path=Path(directory)/'proof.json';path.write_text(json.dumps(proof));c.clear_unassigned_reviewer(path)
   self.assertEqual(1,len(calls));self.assertEqual({},c.state['requests']);self.assertNotIn('approvalResults',c.state);self.assertEqual(['22199','22201'],calls[-1][1]['removePermissionIds'])
   proof['assignmentRows']=1;path.write_text(json.dumps(proof))
   with self.assertRaises(ValueError):c.clear_unassigned_reviewer(path)
class FormalPlanTest(unittest.TestCase):
 def test_formal_summary_binds_original_request_without_database(self):
  import copy
  now=dt.datetime.now(dt.timezone.utc)
  with tempfile.TemporaryDirectory() as directory:
   c=m.Console(directory,clock=lambda:now);command='763d7c08-a6f8-463a-875f-1e2becc4d279'
   c.state.update(started=True,generationBootstrap=True,generationCommandId=command,endsAt=(now+dt.timedelta(minutes=30)).isoformat(),prepareRequest={'commandId':command,'input':{'productCode':m.CODE,'days':1,'rowsPerDay':2}},prepareResponse={'commandId':command,'previewId':'80b6fd26-5f67-43c5-bb26-9ea85d6da868','verb':'generate','expiresAt':(now+dt.timedelta(minutes=5)).isoformat(),'inputHash':'a'*64,'sourceHash':'b'*64,'releaseEpoch':'17','generationPlan':{'jobId':'6b5c4039-97aa-4dc0-a859-6d7f9323c1c0','commandId':command,'productCode':m.CODE,'expectedRows':2,'firstRowId':'13','lastRowId':'14','inputHash':'c'*64,'definitionHash':'d'*64}})
   initial=copy.deepcopy(c.state);deadline=c.state['endsAt']
   for field,value in [('commandId','wrong'),('productCode','other'),('expectedRows',3),('lastRowId','15'),('inputHash','bad')]:
    c.state=copy.deepcopy(initial);c.state['prepareResponse']['generationPlan'][field]=value
    with self.assertRaises(ValueError):c.bind_formal_generation_plan()
   c.state=copy.deepcopy(initial);bound=c.bind_formal_generation_plan();self.assertEqual('FORMAL_PREPARE_RESPONSE',bound['origin']);self.assertEqual('c'*64,bound['inputHash']);self.assertEqual('a'*64,bound['publicInputHash']);self.assertEqual(deadline,c.state['endsAt'])
   with self.assertRaises(ValueError):c.bind_formal_generation_plan()
class NewRunApprovalTest(unittest.TestCase):
 def test_explicit_new_approval_required_and_scope_cannot_expand(self):
  import json,uuid,copy
  with tempfile.TemporaryDirectory() as directory:
   root=Path(directory);artifact=root/'approval.json';base={'status':'DRAFT','runId':str(uuid.uuid4()),'userApprovalReference':'new-user-message','scope':m.Console.approved_scope()}
   artifact.write_text(json.dumps(base))
   with self.assertRaises(ValueError):m.Console.new_approved_run(root/'run',artifact)
   base['status']='APPROVED';bad=copy.deepcopy(base);bad['scope']['maxRows']=3;artifact.write_text(json.dumps(bad))
   with self.assertRaises(ValueError):m.Console.new_approved_run(root/'run',artifact)
   artifact.write_text(json.dumps(base));c=m.Console.new_approved_run(root/'run',artifact)
   self.assertFalse(c.state['started']);self.assertEqual({},c.state['roles'])
   with self.assertRaises(ValueError):m.Console.new_approved_run(root/'run',artifact)
   now=dt.datetime.now(dt.timezone.utc);c.state.update(started=True,startsAt=now.isoformat(),endsAt=(now+dt.timedelta(minutes=30)).isoformat());c.persist()
   recovered=m.Console.resume_approved_run(root/'run');self.assertEqual(c.state['endsAt'],recovered.state['endsAt'])
   with self.assertRaises(ValueError):recovered.begin_generation('1')
   c.state['endsAt']=(now+dt.timedelta(minutes=31)).isoformat();c.persist()
   with self.assertRaises(ValueError):m.Console.resume_approved_run(root/'run')
class GeneratedCleanupTest(unittest.TestCase):
 def test_current_revision_delete_is_explicit_exact_and_not_replayed(self):
  now=dt.datetime.now(dt.timezone.utc)
  with tempfile.TemporaryDirectory() as directory:
   c=m.Console(directory,clock=lambda:now);c.state.update(started=True,endsAt=(now-dt.timedelta(seconds=1)).isoformat(),prepared={'jobId':'job','expectedRows':2,'firstRowId':'13','lastRowId':'14'})
   calls=[]
   class Session:
    def call(self,path,body=None,method=None):
     calls.append((path,body,method))
     if path.endswith('/generate/job'):return 200,{'jobId':'job','expectedRows':'2','stagedRows':'2','revision':'1','status':'PUBLISHED'}
     if path.endswith('/13'):return 200,{'id':'13','revision':'7','definition':{'productCode':m.CODE}}
     if '/prepare/delete' in path:return 200,{'commandId':body['commandId'],'previewId':'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','verb':'delete','inputHash':'a'*64,'sourceHash':'b'*64,'releaseEpoch':'1','expiresAt':(now+dt.timedelta(minutes=5)).isoformat()}
     return 200,{'mutation':{'commandId':body['commandId'],'resultRevision':'8','affectedIds':['13']},'generation':None}
   c.sessions={'admin':Session()};c.generation_status();c.prepare_row_delete('13')
   self.assertFalse(any('/commit/' in entry[0] for entry in calls));self.assertEqual([{'id':'13','revision':'7'}],calls[-1][1]['input']['targets'])
   c.commit_row_delete('13');self.assertEqual({'commandId','previewId'},set(calls[-1][1]))
   with self.assertRaises(ValueError):c.commit_row_delete('13')
   with self.assertRaises(ValueError):c.read_generated_row('15')
   c.state['generationStatus']['status']='FAILED'
   with self.assertRaises(ValueError):c.prepare_row_delete('14')
if __name__=='__main__':unittest.main()
