"""Local body-contract checks only; no HTTP session or authorization write."""
import importlib.util, unittest, tempfile, datetime as dt, json
from pathlib import Path
spec=importlib.util.spec_from_file_location('formal_contract',Path(__file__).with_name('formal_console.py'));m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
class ContractTest(unittest.TestCase):
 def setUp(self):
  tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup)
  self.c=m.Console(tmp.name);self.sent=[]
  self.c._write=lambda actor,path,body,*args,**kwargs:(self.sent.append((actor,path,body,args,kwargs)) or (400,{}))
  self.c.state.update(roles={'admin':'9001','reviewer':'9002'},endsAt=(dt.datetime.now(dt.timezone.utc)+dt.timedelta(minutes=10)).isoformat(),prepared={'jobId':'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa','firstRowId':'1','lastRowId':'2','inputHash':'a'*64})
 def test_proposal_exact_usecase_fields_and_encoded_conditions(self):
  self.c.propose_source('2');body=self.sent[-1][2]
  self.assertEqual(set(body),{'principalId','expectedHeadRevision','startsAt','endsAt','grants'})
  self.assertEqual(body['expectedHeadRevision'],2)
  for g in body['grants']:
   self.assertEqual(set(g),{'scopeType','scopeId','action','resourceType','conditionDocument'})
   self.assertEqual(g['scopeType'],'PLATFORM');self.assertIsNone(g['scopeId']);self.assertIsInstance(json.loads(g['conditionDocument']),dict)
 def test_grant_limits_and_permission_ids_match_atomic_batch_parser(self):
  self.c.permissions={'read':'22199','propose':'22200','revoke':'22202'}
  self.c.save_grants('admin',self.c.permissions);body=self.sent[-1][2]
  self.assertEqual(set(body),{'commandId','additions','removePermissionIds'})
  for item in body['additions']:
   self.assertIsInstance(item['permissionId'],str);self.assertEqual(item['expectedRevision'],'ABSENT')
   if item['permissionId']=='22200':
    limits=json.loads(item['grantLimitsDocument']);self.assertEqual(limits['mode'],'BOUNDED')
    for entry in limits['limits']:self.assertEqual(set(entry),{'action','resourceType','condition'})
 def test_assignment_revoke_requires_exact_original_string_identity(self):
  self.c.state['assignments']={'admin':{'roleId':9001,'assignmentId':'888','expectedRevision':'3'}}
  body=self.c.assignment('admin','REVOKE')
  self.assertNotIn('requestedEndTime',body);self.assertEqual(body['assignmentTargets'],[self.c.state['assignments']['admin']])
  self.assertIsInstance(body['targetUserId'],int);self.assertEqual(body['roleIds'],[9001])
 def test_approval_body_uses_reviewed_hash_and_head_revision(self):
  p={'proposalId':'proposal','definitionSha256':'a'*64,'expectedHeadRevision':'2'};self.c.state['proposal']=p
  self.c.read=lambda *args:(200,p)
  self.c.approve_source();self.assertEqual(self.sent[-1][2],{'definitionSha256':'a'*64,'expectedHeadRevision':'2'})
if __name__=='__main__':unittest.main()
