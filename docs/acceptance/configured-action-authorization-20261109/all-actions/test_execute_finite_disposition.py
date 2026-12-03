"""Offline recovery regressions. Every database/HTTP boundary is replaced; no credentials or services used."""
import copy
import contextlib
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

SOURCE = Path(__file__).with_name('execute-finite-disposition.py')
spec = importlib.util.spec_from_file_location('finite_disposition_under_test', SOURCE)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class Session:
    def __init__(self, identity, store):
        self.actor = {'userId': identity, 'activeScopeType': 'PLATFORM', 'activeScopeId': None}
        self.store = store

    def call(self, path, body=None, method=None):
        return self.store.http(path, body, method)


class Store:
    def __init__(self, run, assigned=False, pending=False):
        self.run = run; self.enabled = True; self.bound = True; self.assigned = assigned
        self.current = True; self.lost_revoke_response = False; self.mutations = []
        self.foreign = False; self.requests = []
        if assigned or pending:
            self.requests.append(self.request(101, 'GRANT', 'PENDING' if pending else 'APPLIED'))

    def request(self, identity, action, status):
        return {'id':identity,'target':1481,'role':777,'action':action,'status':status,'requester':1481,
                'reviewer':3289 if status=='APPLIED' else None,'end':'2030-01-02 11:04:05' if action=='GRANT' else None}

    def dto(self, request):
        return {'id':request['id'],'targetUserId':request['target'],'roleId':request['role'],
                'actionType':request['action'],'status':request['status'],'requestedBy':1481,
                'reviewedBy':request['reviewer'],'requestedEndTime':self.run.end if request['action']=='GRANT' else None}

    def db(self, query):
        if 'DATABASE()' in query: return [{'database':'tiny_web','serverUuid':module.SERVER_UUID}]
        if 'FROM role WHERE' in query:
            return [{'id':777,'code':self.run.role_code,'name':'another role' if self.foreign else self.run.role_name,
                     'tenant':None,'scope':'PLATFORM','builtin':0,'enabled':int(self.enabled),'risk':'LOW','approval':'ONE_STEP'}]
        if 'FROM permission WHERE' in query: return [{'id':22194}]
        if 'FROM role_assignment WHERE' in query:
            return [{'id':888,'principal':1481,'kind':'USER','tenant':None,'scope':'PLATFORM','scopeId':None,
                     'status':'ACTIVE','start':'2030-01-02 10:40:00','end':'2030-01-02 11:04:05','current':int(self.current)}] if self.assigned else []
        if 'FROM platform_role_assignment_request WHERE' in query: return copy.deepcopy(self.requests)
        if 'FROM role_permission rp' in query:
            return [{'id':999,'permission':22194,'action':module.ACTION,'tenant':None,'permissionTenant':None,
                     'condition':copy.deepcopy(module.CONDITION)}] if self.bound else []
        if 'FROM pbac_source_authorization a' in query: return [{'id':999,'action':module.ACTION}] if self.bound else []
        if "'navigation'" in query: return [{'navigation':0,'hierarchy':0}]
        raise AssertionError('Unexpected database operation: '+query)

    def http(self, path, body, method):
        if body is not None: self.mutations.append((path,copy.deepcopy(body),method))
        if path == '/sys/roles/777/navigation-grants':
            return 200, {'selectedKeys':[],'businessPermissionIds':['22194'] if self.bound else []}
        if path == '/sys/roles/777':
            if method=='PUT': self.enabled=False; return 204,None
            return 200, {'code':self.run.role_code,'name':self.run.role_name,'builtin':False,'enabled':self.enabled}
        if path == '/sys/roles/777/permission-grants': self.bound=False; return 200,{}
        if path == '/platform/role-assignment-requests':
            request=self.request(200+len(self.requests),body['actionType'],'PENDING'); self.requests.append(request)
            return 200,[self.dto(request)]
        prefix='/platform/role-assignment-requests/'
        if path.startswith(prefix):
            rest=path[len(prefix):].split('/'); request=next(r for r in self.requests if r['id']==int(rest[0]))
            if len(rest)==1: return 200,self.dto(request)
            if rest[1]=='cancel': request['status']='CANCELLED'; return 204,None
            if rest[1]=='approve':
                request['status']='APPLIED'; request['reviewer']=3289; self.assigned=request['action']=='GRANT'
                if self.lost_revoke_response and request['action']=='REVOKE':
                    self.lost_revoke_response=False; raise OSError('Response lost after committed revoke')
                return 200,self.dto(request)
        raise AssertionError('Unexpected HTTP operation: '+path)


class RecoveryTest(unittest.TestCase):
    def setUp(self):
        self.temporary=tempfile.TemporaryDirectory(); self.addCleanup(self.temporary.cleanup)
        self.here=patch.object(module,'HERE',Path(self.temporary.name)); self.here.start(); self.addCleanup(self.here.stop)
        self.run=module.Run(); self.run.end='2030-01-02T03:04:05Z'; self.run.mutation_attempted=True
        self.run.protected_before=[]; self.run.protected_snapshot=lambda: []

    def connect(self, assigned=False, pending=False):
        store=Store(self.run,assigned,pending)
        self.run.admin=Session(1481,store); self.run.reviewer=Session(3289,store)
        boundary=patch.object(module,'db',store.db); boundary.start(); self.addCleanup(boundary.stop)
        return store

    def test_lost_role_creation_response_recovers_exact_role_and_retires_it(self):
        store=self.connect(); self.assertIsNone(self.run.role)
        self.assertTrue(self.run.cleanup()); self.assertEqual(777,self.run.role)
        self.assertFalse(store.enabled); self.assertFalse(store.bound)

    def test_committed_grant_with_false_local_flag_is_recovered_and_revoked(self):
        store=self.connect(assigned=True); self.run.assigned=False
        self.assertTrue(self.run.cleanup()); self.assertFalse(store.assigned)
        actions=[body['actionType'] for path,body,_ in store.mutations if path=='/platform/role-assignment-requests']
        self.assertEqual(['REVOKE'],actions)

    def test_pending_request_with_lost_id_is_found_and_cancelled(self):
        store=self.connect(pending=True); self.run.pending=[]
        self.assertTrue(self.run.cleanup()); self.assertEqual('CANCELLED',store.requests[0]['status'])

    def test_lost_committed_revoke_response_is_confirmed_by_server_readback(self):
        store=self.connect(assigned=True); store.lost_revoke_response=True
        self.assertTrue(self.run.cleanup()); self.assertFalse(store.assigned)
        self.assertFalse(store.enabled); self.assertEqual([],self.run.errors)

    def test_expired_active_row_is_not_renewed_or_claimed_clean(self):
        store=self.connect(assigned=True); store.current=False
        self.assertFalse(self.run.cleanup()); self.assertTrue(store.assigned)
        self.assertFalse(store.bound); self.assertFalse(store.enabled)
        self.assertFalse(any(path=='/platform/role-assignment-requests' for path,_,_ in store.mutations))

    def test_foreign_role_identity_cannot_be_mutated(self):
        store=self.connect(); store.foreign=True
        self.assertFalse(self.run.cleanup()); self.assertEqual([],store.mutations)

    def test_account_and_existing_role_mutations_are_rejected(self):
        self.connect(); self.run.role=777; self.run.permission=22194
        for path in ('/sys/roles/1040','/platform/identities/1481','/sys/users/1481','/sys/roles/777/navigation-grants'):
            with self.assertRaises(RuntimeError): self.run.validate_write(self.run.admin,path,{},'PUT')

    def test_current_user_journal_keeps_only_required_summary(self):
        store=self.connect()
        store.http=lambda *args: (200,{'userId':1481,'activeScopeType':'PLATFORM','activeScopeId':None,
            'permissionsVersion':'v1','permissions':[module.ACTION,'some:other:action'],'username':'do-not-save','email':'do-not-save'})
        self.run.call(self.run.admin,'/sys/users/current')
        saved=self.run.events[-1]['response']
        self.assertEqual({'actorId','scope','scopeId','permissionsVersion','requiredActionPresent'},set(saved))
        self.assertTrue(saved['requiredActionPresent'])


class ResumeTest(unittest.TestCase):
    ORIGINAL = SOURCE.with_name('finite-disposition-20261110004937_A6F6CB58.json')
    OBSERVED = module.instant('2026-11-09T17:00:00Z')

    def setUp(self):
        self.temporary=tempfile.TemporaryDirectory(); self.addCleanup(self.temporary.cleanup)
        self.here=patch.object(module,'HERE',Path(self.temporary.name)); self.here.start(); self.addCleanup(self.here.stop)
        actual_window_open=module.window_open
        self.clock=patch.object(module,'window_open',side_effect=lambda deadline,observed_at=None:
            actual_window_open(deadline,observed_at or self.OBSERVED))
        self.clock.start(); self.addCleanup(self.clock.stop)
        self.resume=module.load_resume(self.ORIGINAL,module.ORIGINAL_DEADLINE,module.ORIGINAL_JOURNAL_SHA256,self.OBSERVED)
        self.run=module.Run(self.resume)
        self.run.admin=Session(1481,None)

    def baseline(self):
        rows=copy.deepcopy(self.resume['baseline'])
        rows[0].update(receiptCount=1,controlCount=1,logCount=1,reconcileState='BLOCKED',nextRetry=None)
        return rows

    def test_original_successful_command_is_selected_instead_of_pregrant_negative_command(self):
        self.assertEqual(module.ORIGINAL_COMMAND,self.resume['replayRequest']['commandId'])
        self.assertEqual('759',self.resume['replayRequest']['expectedReconcileRevision'])
        self.assertEqual('0',self.resume['replayRequest']['expectedVersion'])
        self.assertEqual(module.ORIGINAL_DEADLINE,self.run.end)
        self.assertNotEqual(self.resume['roleCode'],self.run.role_code)
        self.assertRegex(self.run.role_code,r'^ROLE_E2E_DISCARD_[0-9]{14}_[0-9A-F]{8}$')

    def test_extended_or_changed_deadline_is_rejected(self):
        for deadline in ('2026-11-09T17:49:39Z','2026-11-09T17:19:40Z','2026-11-09T17:19:38Z'):
            with self.assertRaisesRegex(RuntimeError,'exact original deadline'):
                module.load_resume(self.ORIGINAL,deadline,module.ORIGINAL_JOURNAL_SHA256,self.OBSERVED)

    def test_expired_original_window_is_rejected_without_renewal(self):
        with self.assertRaisesRegex(RuntimeError,'expired'):
            module.load_resume(self.ORIGINAL,module.ORIGINAL_DEADLINE,module.ORIGINAL_JOURNAL_SHA256,
                               module.instant(module.ORIGINAL_DEADLINE))

    def test_mutated_journal_and_unbound_hash_are_rejected(self):
        with self.assertRaisesRegex(RuntimeError,'SHA-256'):
            module.load_resume(self.ORIGINAL,module.ORIGINAL_DEADLINE,'0'*64,self.OBSERVED)
        altered=Path(self.temporary.name)/'altered.json'; altered.write_text(self.ORIGINAL.read_text()+' ')
        with self.assertRaisesRegex(RuntimeError,'SHA-256'):
            module.load_resume(altered,module.ORIGINAL_DEADLINE,module.ORIGINAL_JOURNAL_SHA256,self.OBSERVED)

    def test_prepare_is_offline_and_requires_all_three_resume_parameters(self):
        with patch.object(module,'db',side_effect=AssertionError('No database in prepare')), \
             patch.object(module.helper,'Session',side_effect=AssertionError('No HTTP in prepare')), \
             patch.object(module,'Run',side_effect=AssertionError('No new run or journal in prepare')), \
             patch.object(module,'window_open'), contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(0,module.main(['--resume-journal',str(self.ORIGINAL),'--original-deadline',module.ORIGINAL_DEADLINE,
                                          '--original-journal-sha256',module.ORIGINAL_JOURNAL_SHA256]))
            prepared=json.loads(output.getvalue())
            self.assertEqual('prepare-only',prepared['mode']); self.assertEqual(0,prepared['networkCalls'])
            self.assertFalse(prepared['newAuthorizationWindow'])
            self.assertEqual(module.ORIGINAL_DEADLINE,prepared['linkedOriginalJournal']['deadline'])
        with self.assertRaisesRegex(RuntimeError,'together'):
            module.main(['--resume-journal',str(self.ORIGINAL)])
        with self.assertRaisesRegex(RuntimeError,'no new window'):
            module.main(['--execute'])

    def test_916_never_allocates_a_new_command_or_fetches_replacement_body(self):
        with patch.object(module,'cid',side_effect=AssertionError('916 must reuse original command')), \
             patch.object(self.run,'check',side_effect=AssertionError('916 must not generate from fresh GET')):
            first=self.run.request(916); first['expectedVersion']='changed'
            self.assertEqual(self.resume['replayRequest'],self.run.request(916))

    def test_916_any_body_change_is_rejected_at_http_boundary(self):
        body=self.run.request(916)
        self.run.validate_write(self.run.admin,'/scheduling/execution-log/916/control',body,'POST')
        for key in body:
            changed=copy.deepcopy(body); changed[key]='changed'
            with self.assertRaises(RuntimeError):
                self.run.validate_write(self.run.admin,'/scheduling/execution-log/916/control',changed,'POST')
        with self.assertRaises(RuntimeError):
            self.run.validate_write(self.run.admin,'/scheduling/execution-log/916/control',dict(body,extra=True),'POST')

    def test_920_still_uses_current_facts_and_new_command(self):
        state={'attemptNo':1,'executionEpoch':'1','version':'0','pendingResult':{
            'resultDigest':module.TARGETS[920],'requiredAction':module.ACTION,'reconcileRevision':'800'}}
        with patch.object(self.run,'check',return_value=state) as read, patch.object(module,'cid',return_value='fresh-920'):
            request=self.run.request(920)
        self.assertEqual('fresh-920',request['commandId']); self.assertEqual('800',request['expectedReconcileRevision'])
        read.assert_called_once_with(self.run.admin,'/scheduling/execution-log/920/control')

    def test_resume_baseline_accepts_only_completed_916_and_pending_920(self):
        rows=self.baseline(); self.run.validate_baseline(rows)
        for instance,field,value in ((1,'receiptCount',1),(0,'controlCount',2),(0,'reconcileState','RETRY'),
                                     (1,'reconcileState','BLOCKED'),(0,'leaseDigest','changed'),(1,'executionActive',0)):
            altered=copy.deepcopy(rows); altered[instance][field]=value
            with self.assertRaises(RuntimeError): self.run.validate_baseline(altered)

    def test_old_role_is_read_only_and_old_source_must_remain_absent(self):
        row={'id':4201,'code':self.resume['roleCode'],'enabled':0,'builtin':0,'tenant':None,'scope':'PLATFORM',
             'active':0,'pending':0,'bindings':0,'oldSource':0,'oldCondition':0,'navigation':0,'hierarchy':0}
        with patch.object(module,'db',return_value=[row]) as database:
            self.run.verify_original_cleanup()
            self.assertTrue(database.call_args.args[0].lstrip().startswith('SELECT '))
        for field in ('active','pending','bindings','oldSource','oldCondition','navigation','hierarchy','enabled'):
            with patch.object(module,'db',return_value=[dict(row,**{field:1})]):
                with self.assertRaises(RuntimeError): self.run.verify_original_cleanup()
        self.run.role=777;self.run.permission=22194
        with self.assertRaises(RuntimeError):
            self.run.validate_write(self.run.admin,'/sys/roles/4201',self.run.definition(),'PUT')

    def test_persisted_916_receipt_must_match_original_scope_body_and_hash(self):
        row={'id':3,'commandId':module.ORIGINAL_COMMAND,'instance':916,'attempt':1,'epoch':1,'tenant':None,'scope':0,
             'actor':'1481','subject':1481,'action':'DISCARD_RESULT','phase':'RESULT_DISCARDED','target':'RESULT_DISCARDED_ISOLATED',
             'receiptInstance':916,'receiptAttempt':1,'receiptEpoch':1,'receiptTenant':None,'receiptScope':0,
             'resultDigest':module.TARGETS[916],'requestDigest':'a'*64,'receiptHash':'b'*64,'hashValid':1,
             'request':copy.deepcopy(self.resume['replayRequest'])}
        with patch.object(module,'db',return_value=[row]):
            proof=self.run.original_receipt();self.assertNotIn('request',proof)
        for field,value in (('subject',3289),('tenant',1),('receiptScope',1),('hashValid',0),('receiptEpoch',2),
                            ('commandId','another'),('resultDigest',module.TARGETS[920]),
                            ('request',dict(self.resume['replayRequest'],expectedVersion='3'))):
            with patch.object(module,'db',return_value=[dict(row,**{field:value})]):
                with self.assertRaises(RuntimeError): self.run.original_receipt()

    def test_post_cleanup_denial_proof_cannot_issue_a_new_920_command(self):
        self.run.revocation_proof=True;self.run.requests={916:self.run.request(916)}
        with patch.object(module,'window_open',side_effect=AssertionError('Denied replay is allowed after cleanup')):
            self.run.validate_write(self.run.admin,'/scheduling/execution-log/916/control',self.run.requests[916],'POST')
            with self.assertRaises(RuntimeError):
                self.run.validate_write(self.run.admin,'/scheduling/execution-log/920/control',self.run.requests[916],'POST')
            with self.assertRaisesRegex(RuntimeError,'require denial'):
                self.run.check(self.run.admin,'/scheduling/execution-log/916/control',self.run.requests[916])

    def test_replacement_source_rejects_wider_scope_and_later_expiry(self):
        self.run.role=777;self.run.permission=22194
        widened=copy.deepcopy(module.CONDITION); widened['conditions'].pop()
        with self.assertRaises(RuntimeError):
            self.run.validate_write(self.run.admin,'/sys/roles/777/permission-grants/22194',
                {'commandId':'new','expectedRevision':'ABSENT','conditionDocument':json.dumps(widened)},'PUT')
        with self.assertRaises(RuntimeError):
            self.run.validate_write(self.run.admin,'/platform/role-assignment-requests',
                {'targetUserId':1481,'roleIds':[777],'actionType':'GRANT','requestedEndTime':'2026-11-09T17:49:39Z'},'POST')

    def test_expiry_blocks_new_authority_but_allows_formal_revoke_and_cleanup(self):
        self.run.role=777;self.run.permission=22194;self.run.pending=[101,102]
        self.run.approval_actions={101:'GRANT',102:'REVOKE'}
        reviewer=Session(3289,None)
        with patch.object(module,'window_open',side_effect=RuntimeError('Fixed authorization window expired')):
            for session,path,body,method in (
                (self.run.admin,'/sys/roles',self.run.definition(),'POST'),
                (self.run.admin,'/sys/roles/777/permission-grants/22194',{'expectedRevision':'ABSENT','conditionDocument':json.dumps(module.CONDITION)},'PUT'),
                (self.run.admin,'/platform/role-assignment-requests',{'targetUserId':1481,'roleIds':[777],'actionType':'GRANT','requestedEndTime':self.run.end},'POST'),
                (reviewer,'/platform/role-assignment-requests/101/approve',{},'POST'),
                (self.run.admin,'/scheduling/execution-log/916/control',self.run.request(916),'POST')):
                with self.assertRaisesRegex(RuntimeError,'expired'): self.run.validate_write(session,path,body,method)
            self.run.validate_write(self.run.admin,'/platform/role-assignment-requests',
                {'targetUserId':1481,'roleIds':[777],'actionType':'REVOKE'},'POST')
            self.run.validate_write(reviewer,'/platform/role-assignment-requests/102/approve',{},'POST')
            self.run.validate_write(self.run.admin,'/platform/role-assignment-requests/101/cancel',{},'POST')
            self.run.validate_write(self.run.admin,'/sys/roles/777/permission-grants',{'additions':[],'removePermissionIds':['22194']},'PUT')
            self.run.validate_write(self.run.admin,'/sys/roles/777',self.run.definition(False),'PUT')

    def mock_complete_run(self, fail_replay=False):
        (Path(self.temporary.name)/'scheduling-disposition-scoped-proposal.json').write_text(json.dumps({'condition':module.CONDITION}))
        before=self.baseline();after=copy.deepcopy(before)
        after[1].update(receiptCount=1,controlCount=1,logCount=1,reconcileState='BLOCKED',nextRetry=None)
        calls=[];source_written=False;cleaned=[];deadlines=[]
        def check(session,path,body=None,method=None,expected=200):
            nonlocal source_written
            if body is not None:
                self.run.validate_write(session,path,body,method or 'POST')
                self.run.mutation_attempted=True
            calls.append((path,copy.deepcopy(body),expected))
            if path.startswith('/sys/permissions/options'): return [{'permissionCode':module.ACTION,'id':22194}]
            if path=='/sys/roles': return {'id':777}
            if path.endswith('/navigation-grants'): return {'selectedKeys':[],'businessPermissionIds':[]}
            if path.endswith('/permission-grants/22194'):
                if body is not None: source_written=True;return {}
                return {'revision':'1' if source_written else 'ABSENT','conditionDocument':json.dumps(module.CONDITION)}
            if path=='/sys/users/current': return {}
            instance=int(path.split('/')[3])
            if body is None:
                self.assertEqual(920,instance)
                return {'attemptNo':1,'executionEpoch':'1','version':'0','pendingResult':{
                    'resultDigest':module.TARGETS[920],'requiredAction':module.ACTION,'reconcileRevision':'800'}}
            if expected==403: return {}
            if fail_replay and instance==916: raise RuntimeError('916 replay 409')
            return {'pendingResult':{'eligible':False,'occupancyRetained':True,'receiptId':str(3 if instance==916 else 4)},
                    'reconciliation':{'state':'BLOCKED'}}
        def assignment(action):
            self.assertEqual('GRANT',action);deadlines.append(self.run.end)
        def database(query):
            if 'DATABASE()' in query: return [{'database':'tiny_web','serverUuid':module.SERVER_UUID}]
            if 'FROM role_assignment WHERE role_id=777' in query:
                return [{'id':999,'roleId':777,'userId':1481,'principalType':'USER','startTime':'2026-11-10 01:00:00',
                         'endTime':'2026-11-10 01:19:39','status':'ACTIVE'}]
            raise AssertionError('Unexpected SQL in complete offline mock')
        def cleanup(): cleaned.append(True);return True
        with patch.dict(module.os.environ,{'ACCEPTANCE_PASSWORD':'offline','REVIEWER_PASSWORD':'offline'}), \
             patch.object(module.helper,'Session',side_effect=[Session(1481,None),Session(3289,None)]), \
             patch.object(module,'db',side_effect=database),patch.object(module,'execution_snapshot',side_effect=[before,after]), \
             patch.object(self.run,'verify_original_cleanup'),patch.object(self.run,'original_receipt',return_value={'id':3,'receiptHash':'same'}), \
             patch.object(self.run,'reconcile',return_value=None),patch.object(self.run,'protected_snapshot',return_value=[]), \
             patch.object(self.run,'check',side_effect=check),patch.object(self.run,'assignment',side_effect=assignment), \
             patch.object(self.run,'cleanup',side_effect=cleanup), \
             patch.object(module,'reject_retired_execution'),contextlib.redirect_stdout(io.StringIO()):
            # Historical orchestration is exercised only behind fully replaced HTTP/DB boundaries.
            status=self.run.run_all()
        return status,calls,cleaned,deadlines

    def test_complete_offline_resume_keeps_deadline_and_only_replays_original_916(self):
        status,calls,cleaned,deadlines=self.mock_complete_run()
        self.assertEqual(0,status);self.assertEqual([True],cleaned);self.assertEqual([module.ORIGINAL_DEADLINE],deadlines)
        original=[body for path,body,_ in calls if path=='/scheduling/execution-log/916/control' and body is not None]
        self.assertEqual(4,len(original));self.assertTrue(all(body==self.resume['replayRequest'] for body in original))
        self.assertFalse(any(e['kind']=='finite-window-start' for e in self.run.events))
        self.assertTrue(any(e['kind']=='finite-window-resumed' for e in self.run.events))
        self.assertEqual(module.ORIGINAL_DEADLINE,self.run.end)

    def test_916_replay_failure_stops_new_920_write_and_still_cleans_up(self):
        status,calls,cleaned,_=self.mock_complete_run(fail_replay=True)
        self.assertEqual(1,status);self.assertEqual([True],cleaned)
        self.assertFalse(any(path=='/scheduling/execution-log/920/control' and body is not None and expected==200
                             for path,body,expected in calls))
        self.assertTrue(any(path=='/scheduling/execution-log/916/control' and expected==403 for path,_,expected in calls))


class RetirementTest(unittest.TestCase):
    def test_completed_receipt_is_bound_and_keeps_fixed_deadline(self):
        proof=module.completed_review()
        self.assertEqual(module.COMPLETION_JOURNAL_SHA256,proof['sha256'])
        self.assertEqual(module.ORIGINAL_DEADLINE,proof['originalDeadline'])
        self.assertEqual([916,920],proof['targets'])
        self.assertTrue(proof['cleanupComplete']);self.assertTrue(proof['executionRetired'])

    def test_execute_is_always_rejected_before_run_network_or_database(self):
        with patch.object(module,'Run',side_effect=AssertionError('No new run')), \
             patch.object(module,'db',side_effect=AssertionError('No database')), \
             patch.object(module.helper,'Session',side_effect=AssertionError('No HTTP')):
            for args in (['--execute'],['--execute','--resume-journal',str(ResumeTest.ORIGINAL),
                    '--original-deadline',module.ORIGINAL_DEADLINE,'--original-journal-sha256',module.ORIGINAL_JOURNAL_SHA256]):
                with self.assertRaisesRegex(RuntimeError,'Execution retired'): module.main(args)

    def test_missing_or_modified_completed_receipt_never_enables_execution(self):
        with tempfile.TemporaryDirectory() as directory, \
             patch.object(module,'Run',side_effect=AssertionError('No new run')), \
             patch.object(module,'db',side_effect=AssertionError('No database')), \
             patch.object(module.helper,'Session',side_effect=AssertionError('No HTTP')):
            evidence=Path(directory)/'completion.json'
            with patch.object(module,'COMPLETION_JOURNAL',evidence):
                with self.assertRaises(FileNotFoundError): module.main(['--execute'])
                evidence.write_text('{}')
                with self.assertRaisesRegex(RuntimeError,'SHA-256 differs'): module.main(['--execute'])

    def test_prepare_remains_offline_and_reviews_expired_original_window(self):
        original=module.COMPLETION_JOURNAL.read_bytes()
        with patch.object(module,'Run',side_effect=AssertionError('No new run')), \
             patch.object(module,'db',side_effect=AssertionError('No database')), \
             patch.object(module.helper,'Session',side_effect=AssertionError('No HTTP')), \
             patch.object(module,'window_open',side_effect=AssertionError('Historical review must not require a live window')), \
             contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(0,module.main(['--resume-journal',str(ResumeTest.ORIGINAL),
                '--original-deadline',module.ORIGINAL_DEADLINE,'--original-journal-sha256',module.ORIGINAL_JOURNAL_SHA256]))
        report=json.loads(output.getvalue())
        self.assertTrue(report['executionRetired']);self.assertFalse(report['newAuthorizationWindow'])
        self.assertEqual(0,report['networkCalls'])
        self.assertEqual(original,module.COMPLETION_JOURNAL.read_bytes())

    def test_direct_run_entry_also_rejects_before_http_or_database(self):
        with tempfile.TemporaryDirectory() as directory,patch.object(module,'HERE',Path(directory)), \
             patch.object(module,'db',side_effect=AssertionError('No database')), \
             patch.object(module.helper,'Session',side_effect=AssertionError('No HTTP')):
            run=module.Run()
            with self.assertRaisesRegex(RuntimeError,'Execution retired'): run.run_all()
            self.assertEqual([],run.events);self.assertFalse(run.mutation_attempted)


if __name__=='__main__': unittest.main()
