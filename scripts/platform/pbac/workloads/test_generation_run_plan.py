import datetime as dt
import tempfile
import unittest
import uuid
from generation_run_plan import Journal, plan, digest
from generation_run_console import GenerationRun

class FakeSession:
    def __init__(self): self.calls=[]
    def call(self,*args): self.calls.append(args);raise TimeoutError('unknown transport result')

class PlanTests(unittest.TestCase):
    def setUp(self):
        self.start=dt.datetime(2026,11,17,tzinfo=dt.timezone.utc)
        self.p=plan(str(uuid.uuid4()),self.start.isoformat(),(self.start+dt.timedelta(minutes=30)).isoformat())
        self.approval={'status':'APPROVED','reference':'UNIT_TEST_ONLY','planSha256':digest(self.p)}
    def test_plan_has_no_authority(self): self.assertEqual(self.p['authority'],'NONE')
    def test_window_not_extendable(self):
        with self.assertRaises(ValueError): plan(str(uuid.uuid4()),self.start.isoformat(),(self.start+dt.timedelta(minutes=31)).isoformat())
    def test_exact_approval_required(self):
        with tempfile.TemporaryDirectory() as d:
            with self.assertRaises(ValueError): Journal(d,self.p,{**self.approval,'planSha256':'changed'},lambda:self.start)
    def test_unknown_never_replays(self):
        with tempfile.TemporaryDirectory() as d:
            j=Journal(d,self.p,self.approval,lambda:self.start)
            j.intent('execution_role',{'id':'test'})
            with self.assertRaises(ValueError):j.intent('execution_role',{'id':'test'})
            with self.assertRaises(ValueError):j.intent('reservation',{})
            self.assertTrue(j.cleanup_report()[2]['blockedByUnknown'])
    def test_construction_does_not_call_network(self):
        with tempfile.TemporaryDirectory() as d:
            s=FakeSession();GenerationRun(d,self.p,self.approval,{'admin':s,'reviewer':FakeSession()},lambda:self.start)
            self.assertEqual(s.calls,[])
    def test_timeout_records_original_request_and_blocks_retry(self):
        with tempfile.TemporaryDirectory() as d:
            s=FakeSession();c=GenerationRun(d,self.p,self.approval,{'admin':s,'reviewer':FakeSession()},lambda:self.start)
            c.state['executionAssignment']={'id':'TEST_ONLY'}
            with self.assertRaises(TimeoutError): c.reserve('2026-11-17')
            self.assertEqual(s.calls[0][0],'/demo/export-usage/reserve/generate')
            self.assertEqual(s.calls[0][1]['expiresAt'],self.p['endsAt'])
            with self.assertRaises(ValueError): c.reserve('2026-11-17')
            self.assertEqual(len(s.calls),1)
    def test_old_permission_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            with self.assertRaises(ValueError): GenerationRun(d,self.p,{**self.approval,'reference':'call_d663f4db74a043aeaffe5b81255989d1'},{'admin':FakeSession(),'reviewer':FakeSession()})

if __name__=='__main__': unittest.main()

class ResponseSession:
    def __init__(self,responses):self.responses=list(responses);self.calls=[]
    def call(self,*args):self.calls.append(args);return self.responses.pop(0)

class RecoveryTests(unittest.TestCase):
    setUp=PlanTests.setUp
    def make_run(self,d,responses):
        session=ResponseSession(responses)
        run=GenerationRun(d,self.p,self.approval,{'admin':session,'reviewer':FakeSession()},lambda:self.start)
        job=str(uuid.uuid4())
        run.state['prepared']={'jobId':job,'commandId':run.state['generationCommandId'],'productCode':'RV20261031DEMOAUTH','expectedRows':2,'firstRowId':'100','lastRowId':'101'}
        return run,session
    def test_commit_unknown_recovered_only_by_get(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.make_run(d,[])
            reservation={'plan':run.state['prepared'],'status':'SUBMITTED','expiresAt':self.p['endsAt']}
            result={'jobId':run.state['prepared']['jobId'],'expectedRows':2,'stagedRows':2,'status':'PUBLISHED','revision':'2'}
            s.responses=[(200,reservation),(200,result)]
            run.state['unresolved']={'path':'/demo/export-usage/commit/generate'}
            run.recover_commit()
            self.assertNotIn('unresolved',run.state)
            self.assertTrue(all(len(call)==1 for call in s.calls))
    def test_recovery_403_keeps_unknown(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.make_run(d,[(403,{})]);run.state['unresolved']={'path':'/demo/export-usage/commit/generate'}
            with self.assertRaises(ValueError):run.recover_commit()
            self.assertIn('unresolved',run.state)
    def test_switched_head_does_not_prove_revoke(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.make_run(d,[(200,{'items':[{'principalId':'demo-generator','currentSource':{'sourceId':'different','generation':2,'status':'REVOKED'}}]})])
            run.state['source']={'sourceId':'original','generation':1};run.state['unresolved']={'path':'/platform/workload-sources/revoke'}
            with self.assertRaises(ValueError):run.read_source_revocation()
            self.assertIn('unresolved',run.state)
    def test_failed_cleanup_403_not_absence(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.make_run(d,[])
            s.responses=[(200,{'jobId':run.state['prepared']['jobId'],'expectedRows':2,'stagedRows':1,'status':'FAILED','revision':'2'}),(403,{})]
            with self.assertRaises(ValueError):run.observe_failed_cleanup()
            self.assertFalse(run.state['failedCleanupObservation']['verified'])
    def test_failed_api_absence_not_private_zero_proof(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.make_run(d,[])
            s.responses=[(200,{'jobId':run.state['prepared']['jobId'],'expectedRows':2,'stagedRows':0,'status':'EXPIRED','revision':'2'}),(404,{}),(404,{})]
            with self.assertRaises(ValueError):run.observe_failed_cleanup()
            self.assertFalse(run.state['failedCleanupObservation']['verified'])
            self.assertEqual(len(s.calls),1)

    def test_formal_private_zero_is_proof(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.make_run(d,[])
            s.responses=[(200,{'jobId':run.state['prepared']['jobId'],'expectedRows':2,'stagedRows':0,'status':'EXPIRED','revision':'2','privateRowsRemaining':'0'})]
            self.assertTrue(run.observe_failed_cleanup()['verified'])
            self.assertEqual(len(s.calls),1)

class RolePayloadTests(unittest.TestCase):
    def test_reservation_bootstrap_requires_both_generate_and_create(self):
        from generation_role_payloads import role_payload,VERBS
        options=[{'id':str(i+1),'permissionCode':'platform:demo:usage:'+verb} for i,verb in enumerate(VERBS)]
        registry={'definitions':[{'action':p['permissionCode'],'fieldCapabilities':{'readable':[],'writable':['productCode']} if p['permissionCode'].endswith(':create') else None} for p in options]}
        payload=role_payload(options,{str(i+1):'ABSENT' for i in range(5)},registry=registry)
        self.assertIn('fieldRulesDocument',payload['additions'][1])
        self.assertEqual([x['permissionId'] for x in payload['additions']],['1','2'])
        for row in payload['additions']:
            self.assertIn('RV20261031DEMOAUTH',row['conditionDocument'])
            self.assertIn('selectedCount',row['conditionDocument'])
        with self.assertRaisesRegex(ValueError, 'Exactly one current permission required: platform:demo:usage:create'):
            role_payload([x for x in options if x['permissionCode'] != 'platform:demo:usage:create'],{'1':'ABSENT'},registry=registry)

class ExpiredCleanupTests(RecoveryTests):
    def expired_run(self,d,responses):
        run,session=self.make_run(d,responses)
        run.now=lambda:self.start+dt.timedelta(minutes=31)
        run.state['source']={'principalId':'demo-generator','sourceId':'original','generation':1}
        run.state['generationStatus']={'status':'EXPIRED'}
        run.state['failedCleanupObservation']={'verified':True,'privateRowsRemaining':0}
        return run,session

    def test_expired_revocation_still_requires_backend_and_readback(self):
        with tempfile.TemporaryDirectory() as d:
            current={'sourceId':'original','generation':1,'revision':1,'status':'ACTIVE'}
            run,s=self.expired_run(d,[(200,{'items':[{'principalId':'demo-generator','currentSource':current}]}),(403,{'code':'DENIED'})])
            self.assertEqual(run.revoke_source()[0],403)
            self.assertEqual(len(s.calls),2)
            self.assertEqual(s.calls[1][0],'/platform/workload-sources/revoke')
            self.assertIn('unresolved',run.state)
            self.assertEqual(run.state['endsAt'],self.p['endsAt'])

    def test_expired_cleanup_flag_cannot_allow_new_business_write(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.expired_run(d,[])
            with self.assertRaises(ValueError):
                run._write('admin','/demo/export-usage/commit/generate',{},cleanup=True)
            self.assertEqual(s.calls,[])

    def test_expired_cleanup_cannot_revoke_other_source(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.expired_run(d,[]);run.state['sourceCleanupRevision']=1
            with self.assertRaises(ValueError):
                run._write('admin','/platform/workload-sources/revoke',{'sourceId':'other','generation':1,'expectedRevision':1,'reason':'cleanup'},cleanup=True)
            self.assertEqual(s.calls,[])

    def test_cleanup_must_be_proven_before_expired_revocation(self):
        with tempfile.TemporaryDirectory() as d:
            run,s=self.expired_run(d,[]);run.state['failedCleanupObservation']['verified']=False
            with self.assertRaises(ValueError):run.revoke_source()
            self.assertEqual(s.calls,[])
