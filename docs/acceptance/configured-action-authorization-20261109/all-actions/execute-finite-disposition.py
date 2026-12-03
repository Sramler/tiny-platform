#!/usr/bin/env python3
"""Retired: approved 1481/3289 disposition of 916/920 completed and cleaned up.
Prepare-only review remains available. Every execute attempt is rejected locally;
the successful completion journal is SHA-bound and never edited by this script.
"""
import argparse, copy, datetime as dt, hashlib, importlib.util, json, os, re, subprocess, uuid
from pathlib import Path
from urllib.parse import urlencode

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
spec = importlib.util.spec_from_file_location('normal_session', ROOT / 'docs/acceptance/authorization-product-review-20261105/http_session.py')
helper = importlib.util.module_from_spec(spec); spec.loader.exec_module(helper)
ACTION = 'platform:scheduling:result:discard'
TARGETS = {916: 'de48dda6da82287eef686f19e0cf56c7a20b9a90e9527adb2f4f99b6652ed434',
           920: '2b5c08207b857a9db4d63d56293f726123b9713f0bac628102eecf251fbd1da6'}
SERVER_UUID = 'dc67ad14-9914-11f0-8286-9863279b9310'
ORIGINAL_DEADLINE = '2026-11-09T17:19:39Z'
ORIGINAL_JOURNAL_SHA256 = '5443961e7b1300d14e5802cb52e51e5c1760206d3b9b49a92fd759e4c45967d6'
ORIGINAL_COMMAND = '895febf7-06bb-46ee-a70f-66c3260331ac'
COMPLETION_JOURNAL = Path(__file__).with_name('finite-disposition-20261110010459_7A8ABAB7.json')
COMPLETION_JOURNAL_SHA256 = '1d4c5c4ea7bdfafe3ff0f0fa67e86e24afd959389358b501316d153358c171fe'
STABLE_EXECUTION = ('id','taskId','attempt','epoch','status','executionActive','phase','consumed','localExited',
                    'inputDigest','resultDigest','leaseDigest','callbackDigest')
def equal(namespace, name, value):
    return {'kind':'equal','attribute':{'namespace':namespace,'name':name},'expected':{'kind':'text','value':value}}
CONDITION = {'kind':'all','conditions':[equal('SUBJECT','id','1481'),
    {'kind':'any','conditions':[equal('RESOURCE','instanceId','916'),equal('RESOURCE','instanceId','920')]},
    equal('RESOURCE','attemptNo','1'),equal('RESOURCE','executionEpoch','1'),equal('RESOURCE','proposedState','RESULT_DISCARDED_ISOLATED')]}

def require(ok, message):
    if not ok: raise RuntimeError(message)

def now(): return dt.datetime.now(dt.timezone.utc).isoformat()
def instant(value): return dt.datetime.fromisoformat(value.replace('Z','+00:00'))
def window_open(deadline, observed_at=None):
    require((observed_at or dt.datetime.now(dt.timezone.utc)) < instant(deadline), 'Fixed authorization window expired')

def load_resume(path, deadline, journal_sha256, observed_at=None, require_open_window=True):
    """Only this reviewed, already-cleaned run can resume; no new consent window."""
    require(deadline == ORIGINAL_DEADLINE, 'Resume must retain the exact original deadline')
    raw = Path(path).read_bytes()
    digest = hashlib.sha256(raw).hexdigest()
    require(digest == journal_sha256 == ORIGINAL_JOURNAL_SHA256, 'Original journal SHA-256 differs')
    document = json.loads(raw)
    require(document['roleId']==4201 and document['roleCode']=='ROLE_E2E_DISCARD_20261110004937_A6F6CB58'
            and document['permissionId']==22194 and document['requestedEndTime']==deadline
            and not document['cleanupErrors'] and not document['pendingApprovalIds'] and not document['assignmentApplied'],
            'Original journal identity/deadline/cleanup differs')
    events = document['events']
    require(events[-1]['kind']=='complete' and events[-1]['cleanupComplete'] is True,
            'Original run has not completed cleanup')
    windows = [e for e in events if e['kind']=='finite-window-start']
    require(len(windows)==1 and windows[0]['requestedEndTime']==deadline and windows[0]['maximumMinutes']==30
            and dt.timedelta(0)<instant(deadline)-instant(windows[0]['at'])<=dt.timedelta(minutes=30), 'Original finite window differs')
    clean = [e for e in events if e['kind']=='cleanup-verified-from-server']
    require(clean and clean[-1]['roleId']==4201 and clean[-1]['roleEnabled'] is False
            and all(clean[-1][key]==0 for key in ('activeAssignments','pendingRequests','permissionBindings','sources','navigation'))
            and clean[-1]['preexistingProtectedRowsUnchanged'] is True, 'Original cleanup proof is incomplete')
    source = [e for e in events if e['kind']=='http-start' and e['method']=='PUT'
              and e['path']=='/sys/roles/4201/permission-grants/22194']
    require(len(source)==1 and source[0]['actor']==1481 and source[0]['body']['expectedRevision']=='ABSENT'
            and json.loads(source[0]['body']['conditionDocument'])==CONDITION, 'Original source scope differs')
    successes = []; pending = None
    for event in events:
        if event['kind']=='http-start': pending = event
        elif event['kind']=='http-end':
            require(pending is not None and pending['path']==event['path'], 'Unpaired original HTTP receipt')
            if pending['method']=='POST' and pending['path'].startswith('/scheduling/execution-log/') and event['status']==200:
                successes.append((pending,event))
            pending = None
    require(len(successes)==1 and successes[0][0]['path']=='/scheduling/execution-log/916/control'
            and successes[0][0]['actor']==1481, 'Only original 916 may already be completed')
    body = successes[0][0]['body']; result = successes[0][1]['response']
    require(set(body)=={'commandId','action','resultDisposition','expectedVersion','reason','expectedAttempt',
                       'expectedExecutionEpoch','expectedReconcileRevision','expectedResultDigest'}
            and body['commandId']==ORIGINAL_COMMAND and body['action']=='DISCARD_RESULT'
            and body['resultDisposition']=='DISCARD_AND_ISOLATE' and body['expectedAttempt']=='1'
            and body['expectedExecutionEpoch']=='1' and body['expectedResultDigest']==TARGETS[916]
            and result['pendingResult']['receiptId']=='3' and result['pendingResult']['occupancyRetained'] is True,
            'Original 916 command/receipt differs')
    baselines = [e['rows'] for e in events if e['kind']=='execution-baseline']
    require(len(baselines)==1 and [r['id'] for r in baselines[0]]==[916,920], 'Original execution baseline missing')
    if require_open_window: window_open(deadline, observed_at)
    return {'journal':str(Path(path).resolve()),'sha256':digest,'deadline':deadline,'roleId':4201,
            'roleCode':document['roleCode'],'permissionBindingId':52214,'receiptId':3,
            'replayRequest':copy.deepcopy(body),'baseline':baselines[0]}

def completed_review():
    """Immutable local completion evidence; a missing/changed file never enables execution."""
    raw=COMPLETION_JOURNAL.read_bytes()
    require(hashlib.sha256(raw).hexdigest()==COMPLETION_JOURNAL_SHA256, 'Completed journal SHA-256 differs; execution remains retired')
    document=json.loads(raw); events=document['events']
    require(document['roleId']==4202 and document['roleCode']=='ROLE_E2E_DISCARD_20261110010459_7A8ABAB7'
            and document['permissionId']==22194 and document['requestedEndTime']==ORIGINAL_DEADLINE
            and not document['assignmentApplied'] and not document['pendingApprovalIds'] and not document['cleanupErrors']
            and document['linkedOriginalJournal']['sha256']==ORIGINAL_JOURNAL_SHA256
            and document['linkedOriginalJournal']['deadline']==ORIGINAL_DEADLINE
            and events[-1]['kind']=='complete' and events[-1]['passed'] is True and events[-1]['cleanupComplete'] is True,
            'Completion identity/deadline/cleanup proof differs; execution remains retired')
    after=[e for e in events if e['kind']=='execution-after']
    require(len(after)==1 and [r['id'] for r in after[0]['rows']]==[916,920]
            and all(r['attempt']==r['epoch']==r['receiptCount']==r['controlCount']==r['logCount']==1
                    and r['reconcileState']=='BLOCKED' and r['nextRetry'] is None
                    and r['consumed']==0 and r['executionActive']==1 and r['resultDigest']==TARGETS[r['id']]
                    for r in after[0]['rows']), 'Completed object/occupancy proof differs; execution remains retired')
    cleanup=[e for e in events if e['kind']=='cleanup-verified-from-server']
    require(len(cleanup)==1 and cleanup[0]['roleId']==4202 and cleanup[0]['roleEnabled'] is False
            and cleanup[0]['preexistingProtectedRowsUnchanged'] is True
            and all(cleanup[0][k]==0 for k in ('activeAssignments','pendingRequests','permissionBindings','sources','navigation')),
            'Completed source cleanup differs; execution remains retired')
    require(any(e['kind']=='same-session-revocation-proved' and e['authenticatedStatus']==200 and e['dispositionStatus']==403 for e in events),
            'Completed revocation proof missing; execution remains retired')
    return {'journal':str(COMPLETION_JOURNAL.resolve()),'sha256':COMPLETION_JOURNAL_SHA256,
            'completedAt':events[-1]['at'],'originalDeadline':ORIGINAL_DEADLINE,'targets':[916,920],
            'roleId':4202,'cleanupComplete':True,'executionRetired':True}

def reject_retired_execution():
    completed_review()
    raise RuntimeError('Execution retired: 916/920 completed and sources revoked; no new window or repeated execution is permitted')

def cid(): return str(uuid.uuid4())
def actor(session): return int(session.actor.get('userId', session.actor.get('id')))
def db(query):
    require(query.lstrip().upper().startswith('SELECT ') and ';' not in query, 'One read-only SELECT required')
    env = dict(os.environ, MYSQL_PWD=os.environ.get('DB_PASSWORD') or os.environ.get('E2E_DB_PASSWORD', ''))
    require(env['MYSQL_PWD'], 'Read-only database verification requires DB_PASSWORD')
    result = subprocess.run(['mysql', '-h127.0.0.1', '-u', env.get('DB_USER', 'root'), '-N', '-B', '--raw', 'tiny_web', '-e',
       'START TRANSACTION READ ONLY;\n'+query+';\nROLLBACK;'], env=env, capture_output=True, text=True, timeout=45)
    require(result.returncode == 0, 'Read-only verification failed: ' + result.stderr[:400])
    return [json.loads(row) for row in result.stdout.splitlines() if row]

def db_target():
    require(db("SELECT JSON_OBJECT('database',DATABASE(),'serverUuid',@@server_uuid)") ==
            [{'database':'tiny_web','serverUuid':SERVER_UUID}], 'Read-only database target differs')

def stored_instant(value):
    return dt.datetime.fromisoformat(value).replace(tzinfo=dt.timezone(dt.timedelta(hours=8))).astimezone(dt.timezone.utc)

def execution_snapshot():
    return db("""SELECT JSON_OBJECT('id',i.id,'taskId',i.task_id,'attempt',h.attempt_no,'epoch',h.execution_epoch,
       'status',i.status,'executionActive',i.execution_active,'phase',h.phase,'consumed',h.consumed,'localExited',h.local_exited,
       'inputDigest',h.input_digest,'resultDigest',SHA2(COALESCE(CAST(h.result_json AS CHAR),'null'),256),
       'leaseDigest',SHA2(COALESCE(CAST(h.authorization_lease AS CHAR),'null'),256),'callbackDigest',SHA2(COALESCE(h.callback_hash,''),256),
       'reconcileState',h.reconcile_state,'reconcileReason',h.reconcile_reason,'nextRetry',h.reconcile_next_at,
       'reconcileRevision',h.reconcile_revision,'reconcileAttempts',h.reconcile_attempts,
       'receiptCount',(SELECT COUNT(*) FROM scheduling_handler_result_disposition d WHERE d.instance_id=i.id),
       'controlCount',(SELECT COUNT(*) FROM scheduling_handler_control c WHERE c.instance_id=i.id),
       'logCount',(SELECT COUNT(*) FROM scheduling_execution_log l WHERE l.instance_id=i.id AND l.event_code='RESULT_DISCARDED'))
       FROM scheduling_task_instance i JOIN scheduling_handler_execution h ON h.instance_id=i.id
       WHERE i.id IN(916,920) AND i.tenant_id IS NULL AND h.attempt_no=1 ORDER BY i.id""")

class Run:
    def __init__(self, resume=None):
        self.run = dt.datetime.now().strftime('%Y%m%d%H%M%S') + '_' + uuid.uuid4().hex[:8].upper()
        self.role_code = 'ROLE_E2E_DISCARD_' + self.run
        self.role_name = '两实例有限结果处置 ' + self.run
        self.journal = HERE / ('finite-disposition-' + self.run + '.json')
        self.resume = copy.deepcopy(resume)
        self.role = None; self.permission = None; self.end = resume['deadline'] if resume else None; self.assigned = False
        self.events = []; self.pending = []; self.requests = {}; self.errors = []
        self.approval_actions = {}; self.revocation_proof = False
        self.admin = self.reviewer = None; self.mutation_attempted = False; self.inflight = None
        self.server = None; self.protected_before = None
        self.persist()
    def persist(self):
        document = json.dumps({'run': self.run, 'roleId': self.role, 'roleCode': self.role_code, 'roleName':self.role_name,
          'permissionId': self.permission, 'requestedEndTime': self.end, 'assignmentApplied': self.assigned,
          'mutationAttempted':self.mutation_attempted, 'inflight':self.inflight, 'protectedBefore':self.protected_before,
          'pendingApprovalIds': self.pending, 'approvalActions': self.approval_actions, 'linkedOriginalJournal': self.resume,
          'events': self.events, 'cleanupErrors': self.errors}, ensure_ascii=False, indent=2) + '\n'
        temporary = self.journal.with_suffix('.json.tmp'); temporary.write_text(document); temporary.replace(self.journal)
    def event(self, kind, **data):
        self.events.append({'at': now(), 'kind': kind, **data}); self.persist()
    def call(self, session, path, body=None, method=None):
        verb = method or ('POST' if body is not None else 'GET')
        if verb != 'GET': self.validate_write(session,path,body,verb)
        self.inflight = {'actor':actor(session),'path':path,'method':verb,'body':body}
        if verb != 'GET': self.mutation_attempted = True
        self.event('http-start', **self.inflight)
        status, response = session.call(path, body, method)
        self.inflight = None
        recorded = response
        if path == '/sys/users/current' and isinstance(response,dict):
            authorities = list(response.get('permissions') or []) + list(response.get('authorities') or [])
            actions = [item.get('authority') if isinstance(item,dict) else item for item in authorities]
            recorded = {'actorId':response.get('userId',response.get('id')),'scope':response.get('activeScopeType'),
                'scopeId':response.get('activeScopeId'),'permissionsVersion':response.get('permissionsVersion'),
                'requiredActionPresent':ACTION in actions}
        self.event('http-end', path=path, status=status, response=recorded)
        return status, response

    def validate_write(self, session, path, body, method):
        require(isinstance(body,dict), 'Exact mutation body required')
        if self.revocation_proof:
            match=re.fullmatch(r'/scheduling/execution-log/(916|920)/control',path)
            require(match and method=='POST' and self.requests.get(int(match[1]))==body,
                    'Post-cleanup proof may replay only the already attempted exact commands')
        if path == '/sys/roles':
            require(method=='POST' and actor(session)==1481 and body==self.definition(), 'Only the new empty role may be created')
            if self.resume: window_open(self.end)
            return
        if path == '/platform/role-assignment-requests':
            require(method=='POST' and actor(session)==1481 and body.get('targetUserId')==1481
                    and body.get('roleIds')==[self.role] and body.get('actionType') in ('GRANT','REVOKE'), 'Exact new-role request required')
            require((body.get('requestedEndTime')==self.end and self.end is not None) if body['actionType']=='GRANT'
                    else 'requestedEndTime' not in body, 'Fixed request deadline required')
            if body['actionType']=='GRANT': window_open(self.end)
            return
        match = re.fullmatch(r'/platform/role-assignment-requests/([0-9]+)/(approve|cancel)',path)
        if match:
            require(method=='POST' and int(match[1]) in self.pending
                    and actor(session)==(3289 if match[2]=='approve' else 1481), 'Exact tracked independent approval required')
            if match[2]=='approve':
                action=self.approval_actions.get(int(match[1]))
                require(action in ('GRANT','REVOKE'), 'Persisted request action required before approval')
                if action=='GRANT': window_open(self.end)
            return
        if path == f'/sys/roles/{self.role}/permission-grants/{self.permission}':
            require(method=='PUT' and actor(session)==1481 and body.get('expectedRevision')=='ABSENT'
                    and json.loads(body.get('conditionDocument','null'))==CONDITION, 'Only the exact new administrative source may be created')
            window_open(self.end)
            return
        if path == f'/sys/roles/{self.role}/permission-grants':
            require(method=='PUT' and actor(session)==1481 and body.get('additions')==[]
                    and body.get('removePermissionIds')==[str(self.permission)], 'Only the new administrative source may be revoked'); return
        if path == f'/sys/roles/{self.role}':
            require(method=='PUT' and actor(session)==1481 and body==self.definition(False), 'Only the exact new role may be retired'); return
        match = re.fullmatch(r'/scheduling/execution-log/(916|920)/control',path)
        if match:
            require(method=='POST' and actor(session)==1481 and body.get('action')=='DISCARD_RESULT'
                    and body.get('resultDisposition')=='DISCARD_AND_ISOLATE' and body.get('expectedAttempt')=='1'
                    and body.get('expectedExecutionEpoch')=='1' and body.get('expectedResultDigest')==TARGETS[int(match[1])], 'Exact approved result required')
            if self.resume and int(match[1])==916:
                require(body==self.resume['replayRequest'], '916 resume is restricted to the original command and full body')
            if self.resume and not self.revocation_proof: window_open(self.end)
            return
        raise RuntimeError('Mutation outside approved endpoints refused: '+method+' '+path)
    def check(self, session, path, body=None, method=None, expected=200):
        if self.revocation_proof and body is not None:
            require(expected==403, 'Post-cleanup replay must require denial')
        status, response = self.call(session, path, body, method)
        require(status == expected, f'{path}: expected {expected}, got {status}')
        return response
    def definition(self, enabled=True):
        return {'name': self.role_name, 'code': self.role_code, 'description': '仅916/920第1次epoch1结果处置；完成撤销，保留历史',
                'builtin': False, 'enabled': enabled, 'riskLevel': 'LOW', 'approvalMode': 'ONE_STEP'}

    def verify_original_cleanup(self):
        require(self.resume is not None, 'Resume context required')
        # The old source is read only. Cleanup methods can address only this run's new role.
        rows = db("""SELECT JSON_OBJECT('id',r.id,'code',r.code,'enabled',r.enabled,'builtin',r.builtin,
          'tenant',r.tenant_id,'scope',r.role_level,
          'active',(SELECT COUNT(*) FROM role_assignment WHERE role_id=r.id AND status='ACTIVE'),
          'pending',(SELECT COUNT(*) FROM platform_role_assignment_request WHERE role_id=r.id AND status='PENDING'),
          'bindings',(SELECT COUNT(*) FROM role_permission WHERE role_id=r.id),
          'oldSource',(SELECT COUNT(*) FROM pbac_source_authorization WHERE role_permission_id=52214),
          'oldCondition',(SELECT COUNT(*) FROM pbac_grant_condition WHERE role_permission_id=52214),
          'navigation',(SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=r.id),
          'hierarchy',(SELECT COUNT(*) FROM role_hierarchy WHERE parent_role_id=r.id OR child_role_id=r.id))
          FROM role r WHERE r.id=4201 AND BINARY r.code=BINARY 'ROLE_E2E_DISCARD_20261110004937_A6F6CB58'""")
        require(len(rows)==1 and rows[0]['id']==4201 and rows[0]['code']==self.resume['roleCode']
                and not rows[0]['enabled'] and not rows[0]['builtin'] and rows[0]['tenant'] is None and rows[0]['scope']=='PLATFORM'
                and all(rows[0][k]==0 for k in ('active','pending','bindings','oldSource','oldCondition','navigation','hierarchy')),
                'Original role/source cleanup must remain complete; never reactivate it')
        self.event('original-source-still-retired', **rows[0])

    def original_receipt(self):
        rows = db("""SELECT JSON_OBJECT('id',c.id,'commandId',c.command_id,'instance',c.instance_id,
          'attempt',c.attempt_no,'epoch',c.execution_epoch,'tenant',c.tenant_id,'scope',c.scope_id,
          'actor',c.actor,'subject',c.subject_id,'action',c.action,'phase',c.phase,'target',c.target_state,
          'receiptInstance',d.instance_id,'receiptAttempt',d.attempt_no,'receiptEpoch',d.execution_epoch,
          'receiptTenant',d.tenant_id,'receiptScope',d.scope_id,'resultDigest',d.result_digest,
          'requestDigest',d.request_digest,'receiptHash',d.receipt_sha256,
          'hashValid',SHA2(d.receipt_document,256)=d.receipt_sha256,
          'request',JSON_EXTRACT(d.receipt_document,'$.request'))
          FROM scheduling_handler_control c JOIN scheduling_handler_result_disposition d ON d.control_id=c.id
          WHERE c.id=3 AND c.instance_id=916 AND c.tenant_id IS NULL""")
        require(len(rows)==1, 'Original 916 receipt missing')
        row = rows[0]
        request = row['request'] if isinstance(row['request'],dict) else json.loads(row['request'])
        require(row['id']==3 and row['commandId']==ORIGINAL_COMMAND and row['instance']==row['receiptInstance']==916
                and row['attempt']==row['receiptAttempt']==row['epoch']==row['receiptEpoch']==1
                and row['tenant'] is None and row['receiptTenant'] is None and row['scope']==row['receiptScope']==0
                and str(row['actor'])==str(row['subject'])=='1481' and row['action']=='DISCARD_RESULT'
                and row['phase']=='RESULT_DISCARDED' and row['target']=='RESULT_DISCARDED_ISOLATED'
                and row['resultDigest']==TARGETS[916] and row['hashValid']==1
                and request==self.resume['replayRequest'], 'Original 916 persisted receipt identity/body differs')
        return {key:value for key,value in row.items() if key!='request'}

    def validate_baseline(self, rows):
        require([r['id'] for r in rows]==[916,920] and all(r['status']=='RUNNING' and r['executionActive']==1
                and r['consumed']==0 and r['attempt']==1 and r['epoch']==1 and r['resultDigest']==TARGETS[r['id']]
                for r in rows), 'Unexpected original execution state')
        if self.resume:
            for original, current in zip(self.resume['baseline'],rows):
                require(all(original[k]==current[k] for k in STABLE_EXECUTION), 'Original execution or occupancy changed before resume')
            require(rows[0]['receiptCount']==rows[0]['controlCount']==rows[0]['logCount']==1
                    and rows[0]['reconcileState']=='BLOCKED' and rows[0]['nextRetry'] is None
                    and rows[1]['receiptCount']==rows[1]['controlCount']==rows[1]['logCount']==0
                    and rows[1]['reconcileState']=='RETRY', 'Resume requires only 916 completed and 920 still pending')
        else:
            require(all(r['receiptCount']==r['controlCount']==r['logCount']==0 for r in rows), 'Unexpected prior disposition')

    def reconcile(self):
        """Recover committed writes by the unique run identity; never infer state from local flags."""
        db_target()
        require(re.fullmatch(r'ROLE_E2E_DISCARD_[0-9]{14}_[0-9A-F]{8}',self.role_code), 'Exact unique run role code required')
        roles = db("SELECT JSON_OBJECT('id',id,'code',code,'name',name,'tenant',tenant_id,'scope',role_level,'builtin',builtin,'enabled',enabled,'risk',risk_level,'approval',approval_mode) FROM role WHERE BINARY code=BINARY '"+self.role_code+"'")
        require(len(roles)<=1, 'Ambiguous run role')
        if not roles:
            require(self.role is None, 'Previously observed run role disappeared')
            self.server = None; self.assigned = False; self.pending = []
            self.event('server-reconciled', roleExists=False); return None
        role = roles[0]
        require(role['code']==self.role_code and role['name']==self.role_name and role['tenant'] is None
                and role['scope']=='PLATFORM' and not role['builtin'] and role['risk']=='LOW' and role['approval']=='ONE_STEP', 'Refusing a different role identity')
        require(self.role is None or self.role==int(role['id']), 'Role response differs from unique persisted role')
        self.role = int(role['id']); rid = str(self.role)
        permissions = db("SELECT JSON_OBJECT('id',id) FROM permission WHERE tenant_id IS NULL AND BINARY permission_code=BINARY '"+ACTION+"'")
        require(len(permissions)==1, 'Exact platform permission missing')
        require(self.permission is None or self.permission==int(permissions[0]['id']), 'Permission identity changed')
        self.permission = int(permissions[0]['id'])
        assignments = db("SELECT JSON_OBJECT('id',id,'principal',principal_id,'kind',principal_type,'tenant',tenant_id,'scope',scope_type,'scopeId',scope_id,'status',status,'start',start_time,'end',end_time,'current',status='ACTIVE' AND start_time<=NOW() AND (end_time IS NULL OR end_time>NOW())) FROM role_assignment WHERE role_id="+rid+" ORDER BY id")
        require(all(str(r['principal'])=='1481' and r['kind']=='USER' and r['tenant'] is None and r['scope']=='PLATFORM' and r['scopeId'] is None for r in assignments), 'Unexpected principal/scope on new role')
        require(len(assignments)<=1, 'Unexpected multiple assignments on new role')
        for assignment in assignments:
            require(self.end and assignment['end'] and stored_instant(assignment['end'])==dt.datetime.fromisoformat(self.end.replace('Z','+00:00')), 'Recovered assignment changed the original deadline')
        requests = db("SELECT JSON_OBJECT('id',id,'target',target_user_id,'role',role_id,'action',action_type,'status',status,'requester',requested_by,'reviewer',reviewed_by,'end',requested_end_time) FROM platform_role_assignment_request WHERE role_id="+rid+" ORDER BY id")
        for request in requests:
            require(str(request['target'])=='1481' and int(request['role'])==self.role and str(request['requester'])=='1481'
                    and request['action'] in ('GRANT','REVOKE') and (request['reviewer'] is None or str(request['reviewer'])=='3289'), 'Unexpected request ownership on new role')
            require((self.end and request['end'] and stored_instant(request['end'])==dt.datetime.fromisoformat(self.end.replace('Z','+00:00')))
                    if request['action']=='GRANT' else request['end'] is None, 'Recovered request changed the fixed deadline')
        grants = db("SELECT JSON_OBJECT('id',rp.id,'permission',rp.permission_id,'action',p.permission_code,'tenant',rp.tenant_id,'permissionTenant',p.tenant_id,'condition',c.condition_document) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id WHERE rp.role_id="+rid+" ORDER BY rp.id")
        require(len(grants)<=1 and all(int(g['permission'])==self.permission and g['action']==ACTION and g['tenant'] is None and g['permissionTenant'] is None for g in grants), 'Unexpected permission on new role')
        for grant in grants:
            condition = grant['condition'] if isinstance(grant['condition'],dict) else json.loads(grant['condition'] or 'null')
            require(condition==CONDITION, 'Recovered source condition is outside the approved scope')
        sources = db("SELECT JSON_OBJECT('id',a.role_permission_id,'action',a.action) FROM pbac_source_authorization a JOIN role_permission rp ON rp.id=a.role_permission_id WHERE rp.role_id="+rid)
        require(len(sources)<=1 and all(r['action']==ACTION for r in sources), 'Unexpected activated source')
        edges = db("SELECT JSON_OBJECT('navigation',(SELECT COUNT(*) FROM role_navigation_grant WHERE role_id="+rid+"),'hierarchy',(SELECT COUNT(*) FROM role_hierarchy WHERE parent_role_id="+rid+" OR child_role_id="+rid+"))")[0]
        require(edges['navigation']==0 and edges['hierarchy']==0, 'Unexpected navigation or inheritance on new role')
        self.pending = [int(r['id']) for r in requests if r['status']=='PENDING']
        self.approval_actions = {int(r['id']):r['action'] for r in requests}
        self.assigned = any(r['status']=='ACTIVE' for r in assignments)
        self.server = {'role':role,'assignments':assignments,'requests':requests,'grants':grants,'sources':sources,**edges}
        self.event('server-reconciled', roleExists=True, roleId=self.role, assignments=assignments, requests=requests,
                   permissionBindings=[g['id'] for g in grants], sourceCount=len(sources), **edges)
        return self.server

    def protected_snapshot(self):
        """Hash preexisting role authority and account security fields; never emit credential material."""
        require(re.fullmatch(r'ROLE_E2E_DISCARD_[0-9]{14}_[0-9A-F]{8}',self.role_code), 'Invalid run code')
        exclude = "BINARY r.code<>BINARY '"+self.role_code+"'"
        queries = [
          "SELECT JSON_OBJECT('kind','role','id',r.id,'hash',SHA2(CAST(JSON_OBJECT('code',r.code,'name',r.name,'enabled',r.enabled,'builtin',r.builtin,'tenant',r.tenant_id,'scope',r.role_level,'risk',r.risk_level,'approval',r.approval_mode,'description',r.description) AS CHAR),256)) FROM role r WHERE "+exclude+" ORDER BY r.id",
          "SELECT JSON_OBJECT('kind','binding','id',p.id,'hash',SHA2(CAST(JSON_OBJECT('role',p.role_id,'permission',p.permission_id,'tenant',p.tenant_id,'condition',c.condition_document,'revision',c.revision,'source',a.authorization_sha256,'receipt',a.receipt_id) AS CHAR),256)) FROM role_permission p JOIN role r ON r.id=p.role_id LEFT JOIN pbac_grant_condition c ON c.role_permission_id=p.id LEFT JOIN pbac_source_authorization a ON a.role_permission_id=p.id WHERE "+exclude+" ORDER BY p.id",
          "SELECT JSON_OBJECT('kind','assignment','id',a.id,'hash',SHA2(CAST(JSON_OBJECT('role',a.role_id,'principal',a.principal_id,'kind',a.principal_type,'tenant',a.tenant_id,'scope',a.scope_type,'scopeId',a.scope_id,'status',a.status,'start',a.start_time,'end',a.end_time) AS CHAR),256)) FROM role_assignment a JOIN role r ON r.id=a.role_id WHERE "+exclude+" ORDER BY a.id",
          "SELECT JSON_OBJECT('kind','navigation','role',g.role_id,'type',g.carrier_type,'id',g.carrier_id) FROM role_navigation_grant g JOIN role r ON r.id=g.role_id WHERE "+exclude+" ORDER BY g.role_id,g.carrier_type,g.carrier_id",
          "SELECT JSON_OBJECT('kind','account','id',id,'hash',SHA2(CAST(JSON_OBJECT('username',username,'code',user_code,'enabled',enabled,'unexpired',account_non_expired,'unlocked',account_non_locked,'credentialsUnexpired',credentials_non_expired) AS CHAR),256)) FROM user ORDER BY id",
          "SELECT JSON_OBJECT('kind','credential','id',id,'hash',SHA2(authentication_configuration,256),'generation',credential_generation) FROM user_auth_credential ORDER BY id"]
        return [row for query in queries for row in db(query)]
    def reviewed(self, session, path, body):
        status, response = self.call(session, path, body)
        if status == 409 and isinstance(response,dict) and response.get('roleAssignmentReview'):
            report = response['roleAssignmentReview']
            require(report.get('canConfirm') is True and str(report.get('targetUserId')) == '1481'
                    and list(map(str, report.get('roleIds',[]))) == [str(self.role)], 'Unexpected activation report target')
            require(report.get('entries') and all(e.get('action') == ACTION and e.get('status') in ('AVAILABLE','CONDITIONAL')
                    and str(e.get('targetUserId'))=='1481' and str(e.get('roleId'))==str(self.role)
                    for e in report['entries']), 'Unexpected activation report action/scope')
            if body.get('actionType') == 'GRANT' or '/approve' in path:
                require(report.get('requestedEndTime') == self.end, 'Activation report lost or changed the fixed expiry')
            self.event('activation-report-confirmed', digest=report['digest'], requestedEndTime=report.get('requestedEndTime'))
            status, response = self.call(session, path, dict(body, activationReviewDigest=report['digest']))
        require(status == 200, 'Formal proposal/review rejected: ' + str(status))
        return response
    def assignment(self, action):
        body = {'targetUserId':1481, 'roleIds':[self.role], 'actionType':action,
                'reason':'已批准的916/920第1次epoch1有限结果处置；完成即撤销'}
        if action == 'GRANT':
            window_open(self.end)
            body['requestedEndTime'] = self.end
        rows = self.reviewed(self.admin, '/platform/role-assignment-requests', body)
        require(isinstance(rows,list) and len(rows)==1, 'Expected one independent request')
        request = rows[0]; request_id = int(request['id'])
        require(str(request.get('targetUserId'))=='1481' and str(request.get('roleId'))==str(self.role)
                and request.get('actionType')==action, 'Unexpected persisted request identity')
        self.pending.append(request_id); self.approval_actions[request_id]=action; self.persist()
        if action == 'GRANT': require(request.get('requestedEndTime')==self.end, 'Persisted expiry mismatch')
        result = self.reviewed(self.reviewer, f'/platform/role-assignment-requests/{request_id}/approve',
                               {'comment':'独立审核：仅两实例固定代次；原期限不变，结果和占用保留'})
        require(result.get('status')=='APPLIED', 'Independent approval not applied')
        require(str(result.get('targetUserId'))=='1481' and str(result.get('roleId'))==str(self.role)
                and result.get('actionType')==action and str(result.get('reviewedBy'))=='3289', 'Unexpected applied approval identity')
        self.pending.remove(request_id); self.assigned = action=='GRANT'
        self.event('assignment', action=action, requestId=request_id, requestedEndTime=result.get('requestedEndTime'))
    def request(self, instance):
        if self.resume and instance==916:
            return copy.deepcopy(self.resume['replayRequest'])
        state = self.check(self.admin, f'/scheduling/execution-log/{instance}/control')
        pending = state['pendingResult']
        require(pending['resultDigest']==TARGETS[instance] and state['attemptNo']==1 and state['executionEpoch']=='1'
                and pending['requiredAction']==ACTION, 'Unapproved result/attempt/action drift')
        return {'commandId':cid(),'action':'DISCARD_RESULT','resultDisposition':'DISCARD_AND_ISOLATE',
           'expectedVersion':state['version'],'reason':'经独立审批的有限处置：不接受原结果，不确认物理退出，不释放占用',
           'expectedAttempt':'1','expectedExecutionEpoch':'1','expectedReconcileRevision':pending['reconcileRevision'],
           'expectedResultDigest':pending['resultDigest']}
    def run_all(self):
        reject_retired_execution()
        failure = None
        try:
            db_target()
            if self.resume:
                require(load_resume(self.resume['journal'],self.end,self.resume['sha256'])==self.resume,
                        'Resume journal changed since preparation')
                self.verify_original_cleanup()
                self.original_receipt_before = self.original_receipt()
                self.event('original-916-receipt', **self.original_receipt_before)
            require(json.loads((HERE / 'scheduling-disposition-scoped-proposal.json').read_text())['condition']==CONDITION,
                    'Draft condition differs from independently fixed approved scope')
            self.admin = helper.Session('platform_admin', os.environ['ACCEPTANCE_PASSWORD'])
            self.reviewer = helper.Session('platform_governance_reviewer', os.environ['REVIEWER_PASSWORD'])
            require(actor(self.admin)==1481 and actor(self.reviewer)==3289, 'Exact independent actors required')
            require(all(s.actor.get('activeScopeType')=='PLATFORM' and s.actor.get('activeScopeId') is None
                        for s in (self.admin,self.reviewer)), 'Exact independent PLATFORM sessions required')
            require(self.reconcile() is None, 'The new run role must not already exist')
            self.protected_before = self.protected_snapshot(); self.persist()
            self.before = execution_snapshot(); self.event('execution-baseline', rows=self.before)
            self.validate_baseline(self.before)
            opts = self.check(self.admin, '/sys/permissions/options?'+urlencode({'keyword':ACTION,'limit':50}))
            exact = [r for r in opts if r.get('permissionCode')==ACTION]
            require(len(exact)==1, 'Exactly one platform action required'); self.permission = int(exact[0]['id'])
            for instance in TARGETS:
                self.check(self.admin, f'/scheduling/execution-log/{instance}/control', self.request(instance), expected=403)
            self.role = int(self.check(self.admin, '/sys/roles', self.definition(), expected=201)['id']); self.persist()
            self.reconcile()
            nav = self.check(self.admin, f'/sys/roles/{self.role}/navigation-grants')
            require(not nav['selectedKeys'] and not nav['businessPermissionIds'], 'New role must be empty')
            source = f'/sys/roles/{self.role}/permission-grants/{self.permission}'
            old = self.check(self.admin, source); require(old['revision']=='ABSENT','No previous source allowed')
            if self.resume:
                window_open(self.end)
                self.event('finite-window-resumed', requestedEndTime=self.end,
                           originalJournal=self.resume['journal'],originalJournalSha256=self.resume['sha256'],renewed=False)
            else:
                self.end = (dt.datetime.now(dt.timezone.utc)+dt.timedelta(minutes=30)).replace(microsecond=0).isoformat().replace('+00:00','Z')
                self.event('finite-window-start', requestedEndTime=self.end, maximumMinutes=30)
            self.check(self.admin, source, {'commandId':cid(),'expectedRevision':'ABSENT','conditionDocument':json.dumps(CONDITION,separators=(',',':'))}, 'PUT')
            saved = self.check(self.admin, source)
            require(json.loads(saved['conditionDocument'])==CONDITION, 'Exact approved condition changed')
            self.assignment('GRANT')
            self.reconcile()
            proof = db("SELECT JSON_OBJECT('id',id,'roleId',role_id,'userId',principal_id,'principalType',principal_type,'startTime',start_time,'endTime',end_time,'status',status) FROM role_assignment WHERE role_id="+str(self.role))
            self.event('server-assignment-readback', rows=proof)
            require(len(proof)==1 and str(proof[0]['userId'])=='1481' and proof[0]['principalType']=='USER' and proof[0]['status']=='ACTIVE' and proof[0]['endTime'], 'Server expiry missing')
            actual = dt.datetime.fromisoformat(proof[0]['endTime']).replace(tzinfo=dt.timezone(dt.timedelta(hours=8)))
            require(actual.astimezone(dt.timezone.utc)==dt.datetime.fromisoformat(self.end.replace('Z','+00:00')), 'Server stored deadline differs')
            for instance in TARGETS:
                window_open(self.end)
                request = self.request(instance); self.requests[instance] = request
                result = self.check(self.admin, f'/scheduling/execution-log/{instance}/control', request)
                require(result['pendingResult']['eligible'] is False and result['pendingResult']['occupancyRetained'] is True
                        and result['reconciliation']['state']=='BLOCKED', 'Disposition readback mismatch')
                if self.resume and instance==916:
                    require(result['pendingResult']['receiptId']=='3', '916 replay returned a new receipt')
                self.check(self.admin, f'/scheduling/execution-log/{instance}/control', request)
                if self.resume and instance==916:
                    require(self.original_receipt()==self.original_receipt_before, '916 replay changed its original persisted receipt')
                    self.event('original-916-idempotent-replay-proved',commandId=ORIGINAL_COMMAND,receiptId=3,new916Command=False)
            after = execution_snapshot(); self.event('execution-after', rows=after)
            require([r['id'] for r in after]==[916,920], 'Both original execution rows required for readback')
            for before, current in zip(self.before,after):
                require(all(before[k]==current[k] for k in STABLE_EXECUTION), 'Original execution or occupancy changed')
                require(current['receiptCount']==current['controlCount']==current['logCount']==1
                        and current['reconcileState']=='BLOCKED' and current['nextRetry'] is None, 'Nonunique/incomplete disposition')
            self.event('two-dispositions-passed', originalResultsPreserved=True, occupancyRetained=True, idempotentReplay=True)
        except Exception as error:
            failure = str(error); self.event('failure', message=failure)
        finally:
            cleaned = self.cleanup() if self.role or self.mutation_attempted else True
            if self.admin and self.requests and cleaned:
                try:
                    self.revocation_proof = True
                    self.check(self.admin,'/sys/users/current')
                    for instance,request in self.requests.items(): self.check(self.admin,f'/scheduling/execution-log/{instance}/control',request,expected=403)
                    self.event('same-session-revocation-proved', authenticatedStatus=200, dispositionStatus=403)
                except Exception as error: self.errors.append({'step':'revocation-proof','error':str(error)}); self.persist()
                finally: self.revocation_proof = False
        self.event('complete', passed=failure is None, cleanupComplete=not self.errors)
        print(json.dumps({'journal':str(self.journal),'passed':failure is None,'cleanupComplete':not self.errors,'failure':failure},ensure_ascii=False))
        return int(failure is not None or bool(self.errors))
    def cancel_pending(self):
        if self.reconcile() is None: return
        for request in list(self.pending):
            record = self.check(self.admin,f'/platform/role-assignment-requests/{request}')
            require(str(record.get('targetUserId'))=='1481' and str(record.get('roleId'))==str(self.role)
                    and str(record.get('requestedBy'))=='1481', 'Pending request identity changed')
            if record.get('status')=='PENDING': self.check(self.admin,f'/platform/role-assignment-requests/{request}/cancel',{},expected=204)
        self.reconcile()
    def revoke(self):
        state = self.reconcile()
        if state is None: return
        active = [r for r in state['assignments'] if r['status']=='ACTIVE']
        if not active: return
        require(all(r['current'] for r in active), 'Expired/future ACTIVE assignment needs explicit source-specific follow-up; do not renew it')
        self.assignment('REVOKE')
        state = self.reconcile()
        require(not any(r['status']=='ACTIVE' for r in state['assignments']), 'Persisted active assignment remains after revoke')
    def retire(self):
        state = self.reconcile()
        if state is None: return
        role = self.check(self.admin,f'/sys/roles/{self.role}')
        require(role['code']==self.role_code and role['name']==self.role_name and not role['builtin'],'Dedicated role identity mismatch')
        nav = self.check(self.admin,f'/sys/roles/{self.role}/navigation-grants')
        require(not nav['selectedKeys'] and set(map(int,nav['businessPermissionIds'])) <= {self.permission},'Unexpected role grants')
        if state['grants']:
            body={'commandId':cid(),'additions':[],'removePermissionIds':[str(self.permission)]}
            self.check(self.admin,f'/sys/roles/{self.role}/permission-grants',body,'PUT')
        if role['enabled']: self.check(self.admin,f'/sys/roles/{self.role}',self.definition(False),'PUT',expected=204)
        final = self.check(self.admin,f'/sys/roles/{self.role}/navigation-grants')
        require(not final['selectedKeys'] and not final['businessPermissionIds'],'Source cleanup incomplete')
        self.event('new-source-cleared-and-role-retired',roleId=self.role)

    def verify_cleanup(self):
        state = self.reconcile()
        if state is not None:
            require(not state['role']['enabled'] and not any(a['status']=='ACTIVE' for a in state['assignments'])
                    and not self.pending and not state['grants'] and not state['sources']
                    and not state['navigation'] and not state['hierarchy'], 'Persisted cleanup is incomplete')
            role = self.check(self.admin,f'/sys/roles/{self.role}')
            require(role['code']==self.role_code and role['enabled'] is False and not role['builtin'], 'Retirement HTTP readback differs')
            nav = self.check(self.admin,f'/sys/roles/{self.role}/navigation-grants')
            require(not nav['selectedKeys'] and not nav['businessPermissionIds'], 'Final grant HTTP readback differs')
        if self.protected_before is not None:
            require(self.protected_snapshot()==self.protected_before, 'Preexisting roles, sources, assignments or account security fields changed')
        if self.resume: self.verify_original_cleanup()
        self.event('cleanup-verified-from-server',roleId=self.role, activeAssignments=0,pendingRequests=0,
                   permissionBindings=0,sources=0,navigation=0,roleEnabled=False,preexistingProtectedRowsUnchanged=True)

    def cleanup(self):
        # Read after every uncertain response. Two bounded passes can recover a committed cancel/revoke/retire.
        last = None
        for attempt in (1,2):
            for name, work in [('reconcile',self.reconcile),('cancel-pending',self.cancel_pending),('revoke',self.revoke),('clear-and-retire',self.retire)]:
                try: work()
                except Exception as error: self.event('cleanup-step-unconfirmed',attempt=attempt,step=name,error=str(error))
            try:
                self.verify_cleanup(); return True
            except Exception as error:
                last = str(error); self.event('cleanup-verification-failed',attempt=attempt,error=last)
        self.errors.append({'step':'server-cleanup-verification','error':last}); self.persist(); return False

def main(argv=None):
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--execute',action='store_true')
    p.add_argument('--resume-journal',type=Path);p.add_argument('--original-deadline');p.add_argument('--original-journal-sha256')
    args=p.parse_args(argv)
    if args.execute: reject_retired_execution()
    completion=completed_review()
    supplied=(args.resume_journal is not None,args.original_deadline is not None,args.original_journal_sha256 is not None)
    require(all(supplied) or not any(supplied), 'Resume requires the original journal, explicit original deadline and SHA-256 together')
    resume=load_resume(args.resume_journal,args.original_deadline,args.original_journal_sha256,require_open_window=False) if all(supplied) else None
    print(json.dumps({'mode':'prepare-only','networkCalls':0,'targets':list(TARGETS),'action':ACTION,'maxMinutes':30,
                      'linkedOriginalJournal':resume,'newAuthorizationWindow':False,'completion':completion,
                      'executionRetired':True},ensure_ascii=False))
    return 0

if __name__=='__main__': raise SystemExit(main())
