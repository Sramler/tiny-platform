#!/usr/bin/env python3
"""One-run Session/CSRF console for the explicitly approved T/R/R2 acceptance.

Nothing happens on import. Credentials and cookies stay in this process. The
line protocol is used by the operator, never by the application. Before `start`,
only normal authentication and read-only requests are available. No SQL writes,
old-source activation, account reset, workload changes or shared-role writes.
"""
import datetime as dt
import importlib.util
import json
from pathlib import Path
import re
import secrets
import subprocess
import sys
import uuid
from copy import deepcopy
from zoneinfo import ZoneInfo

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('normal_session', HERE.parent / 'authorization-product-review-20261105/http_session.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
CODE = 'RV20261031DEMOAUTH'
ACTIONS = frozenset('platform:demo:usage:' + x for x in ('create', 'read', 'update', 'list'))
MANDATORY = ['usageDate', 'productCode', 'productName', 'planTier', 'unit', 'usageQty', 'unitPrice', 'amount', 'currency', 'billable', 'status']
VISIBLE = ['productCode', 'productName', 'description']


def require(ok, message):
    if not ok:
        raise ValueError(message)


class Console:
    def __init__(self, directory=HERE, clock=None, session_factory=None):
        self.directory = Path(directory)
        self.now = clock or (lambda: dt.datetime.now(dt.timezone.utc))
        self.session_factory = session_factory or module.Session
        self.sessions = {}
        self.password = secrets.token_urlsafe(30)
        self.state = {'approval': 'call_d0332b909762433797271985e1ba38cd',
                      'approved': True, 'started': False, 'roles': {}, 'userId': None,
                      'dataId': None, 'requests': [], 'permissionIds': {}, 'events': [],
                      'evidenceBoundary': 'FORMAL_HTTP; browser interactions recorded separately',
                      'mayAddGovernanceNavigation': False, 'mayRestoreWorkload': False,
                      'cleanupOnly': False, 'assignments': {}, 'assignmentDrafts': {}, 'requestRecords': {}}
        self.inflight = None
        self.navigation = {}
        self.prepared = {}
        self.drafts = {}
        self.self_review_probe = False
        self.field_probe_command = None

    def persist(self):
        if self.state['started']:
            path = self.directory / 'restricted-lifecycle-journal.json'
            temp = path.with_suffix('.tmp')
            temp.write_text(json.dumps(self.state, ensure_ascii=False, indent=2) + '\n')
            temp.replace(path)

    def event(self, name, **safe):
        self.state['events'].append({'at': self.now().isoformat(), 'event': name, **safe})
        self.persist()

    def authenticate(self, key, username, password):
        require(key in ('admin', 'reviewer', 'tester'), 'Unknown actor')
        if key == 'tester':
            require(self.state['userId'] is not None and username == self.state['username'], 'Exact new tester required')
            password = self.password
        require(key != 'tester' or (self.password and not self.state['cleanupOnly']), 'Recovery cannot authenticate or resume tester work')
        session = self.session_factory(username, password)
        actor = str(session.actor.get('userId', session.actor.get('id')))
        expected = {'admin': '1481', 'reviewer': '3289', 'tester': str(self.state['userId'])}[key]
        require(actor == expected, 'Wrong actual authenticated actor')
        require(session.actor.get('activeScopeType') == 'PLATFORM' and session.actor.get('activeScopeId') is None, 'Actual PLATFORM session required')
        self.sessions[key] = session
        return {'actorId': actor, 'actor': key, 'authenticated': True}

    def start(self):
        require(not self.state['started'] and {'admin', 'reviewer'} <= self.sessions.keys(), 'Fresh independent sessions required')
        require(self.navigation, 'Current preflight required before starting')
        require(not (self.directory / 'restricted-lifecycle-journal.json').exists(), 'Do not overwrite another run')
        now = self.now().replace(microsecond=0)
        run = now.strftime('%Y%m%d%H%M%S') + '_' + secrets.token_hex(2)
        self.state.update(started=True, run=run, start=now.isoformat(),
                          firstEnd=(now + dt.timedelta(minutes=10)).isoformat(),
                          replacementEnd=(now + dt.timedelta(minutes=25)).isoformat(),
                          cleanupDeadline=(now + dt.timedelta(minutes=30)).isoformat(),
                          username='rbac3_enforce_user_' + run,
                          userCode='rbac3-six-' + run.replace('_', '-'),
                          roleCodes={'R': 'ROLE_SIX_' + run.upper(), 'R2': 'ROLE_SIX_AUX_' + run.upper()})
        self.persist()
        return {k: v for k, v in self.state.items() if k != 'events'}

    def guard_write(self, actor, path, body, method):
        require(self.state['started'], 'The fixed window has not started')
        user, data = self.state['userId'], self.state['dataId']
        roles = {str(v) for v in self.state['roles'].values()}
        active = self.now() < dt.datetime.fromisoformat(self.state['cleanupDeadline'])
        cleanup = False
        require(method in ('POST', 'PUT'), 'Only explicit POST/PUT mutations are allowed')
        if path == '/platform/user-provisions':
            require(actor == 'admin' and user is None and body['username'] == self.state['username']
                    and body['userCode'] == self.state['userCode'] and method == 'POST'
                    and body == self.provision_body(), 'Only the exact one-tester provision command')
        elif path == '/sys/roles':
            require(actor == 'admin' and body.get('code') in self.state['roleCodes'].values()
                    and body['code'] not in self.state.get('createdRoleCodes', [])
                    and method == 'POST' and any(body == self.role_definition(k) for k in ('R', 'R2')), 'Only two new ordinary roles')
        elif re.fullmatch(r'/sys/roles/\d+/(navigation-grants|permissions|permission-grants/\d+)', path):
            require(actor == 'admin' and path.split('/')[3] in roles, 'Only new test roles')
            require(path.endswith('/navigation-grants') and method == 'PUT', 'Only the reviewed atomic stage command is writable')
            require(any(staged['roleId'] == path.split('/')[3] and staged['command'] == body
                        for staged in self.drafts.values()), 'Payload must equal a prepared finite stage draft')
            cleanup = not body.get('addKeys') and not body.get('businessConditions') and not body.get('addPermissionIds') and 'conditionDocument' not in body
            for item in body.get('businessConditions', []) + ([body] if 'conditionDocument' in body else []):
                pid = str(item.get('permissionId', path.rsplit('/', 1)[-1]))
                require(pid in {str(x) for x in self.state['permissionIds'].values()}, 'Only approved demo actions')
                require('grantLimitsDocument' not in item, 'No grant authority')
                require(pid != self.state['permissionIds'].get('platform:demo:usage:create') or data is None, 'Do not restore create after the one row')
        elif re.fullmatch(r'/sys/roles/\d+', path):
            require(actor == 'admin' and path.split('/')[3] in roles and method == 'PUT' and body.get('enabled') is False, 'Only retire new roles')
            key = next(k for k, v in self.state['roles'].items() if v == path.split('/')[3])
            require(body == self.role_definition(key, False), 'Retirement must preserve the original role definition')
            cleanup = True
        elif path in ('/platform/role-assignment-requests', '/platform/role-assignment-requests/precheck'):
            require(actor == 'admin' and method == 'POST', 'Only the fixed applicant may submit')
            matches = [draft for draft in self.state['assignmentDrafts'].values()
                       if self.without_digest(draft['body']) == self.without_digest(body)]
            require(len(matches) == 1, 'Only an exact prepared assignment intent')
            draft = matches[0]
            if not path.endswith('/precheck'):
                require(not any(r['stage'] == draft['stage'] and r['body']['actionType'] == body['actionType']
                                for r in self.state['requestRecords'].values()), 'Recorded stage cannot be submitted again')
            cleanup = body['actionType'] == 'REVOKE'
            if not cleanup:
                require(self.now() < self.instant(body['requestedEndTime']), 'Original stage expired')
            if path.endswith('/precheck') is False and draft.get('report'):
                require(body.get('activationReviewDigest') is not None, 'Explicit confirmation required before submission')
            self.check_digest(body.get('activationReviewDigest'), draft.get('report'))
        elif re.fullmatch(r'/platform/role-assignment-requests/\d+/(approve|cancel|reject)', path):
            request = self.state['requestRecords'].get(path.split('/')[3])
            require(request is not None and method == 'POST', 'Only this run\'s verified request')
            operation = path.rsplit('/', 1)[-1]
            require(actor == ('admin' if operation == 'cancel' or self.self_review_probe else 'reviewer'),
                    'Independent reviewer 3289 required; applicant may only cancel or run the explicit denial probe')
            require(set(body) <= {'comment', 'activationReviewDigest'}, 'Review cannot change the original intent')
            cleanup = request['body']['actionType'] == 'REVOKE' or operation in ('cancel', 'reject')
            if not cleanup:
                require(self.now() < self.instant(request['body']['requestedEndTime']), 'Original approval deadline expired')
            if operation == 'approve':
                if request.get('report') and not self.self_review_probe:
                    require(body.get('activationReviewDigest') is not None, 'Explicit confirmation required before approval')
                self.check_digest(body.get('activationReviewDigest'), request.get('report'))
        elif re.fullmatch(r'/platform/identities/\d+/deletion', path):
            require(actor == 'admin' and path.split('/')[3] == str(user) and method == 'POST'
                    and set(body) == {'commandId', 'expectedRevision'}, 'Only soft-delete new tester')
            self.positive(body['expectedRevision'])
            cleanup = True
        elif re.fullmatch(r'/demo/export-usage/(prepare|commit)/(create|update|delete)', path):
            verb = path.rsplit('/', 1)[-1]
            require(actor in ('admin', 'tester'), 'Business test actor required')
            require(verb != 'delete' or actor == 'admin', 'Tester receives no delete right')
            if '/prepare/' in path:
                require(set(body) == {'commandId', 'input', 'expectedActorId', 'expectedScopeType', 'expectedScopeId'}
                        and body['expectedActorId'] == ('1481' if actor == 'admin' else user)
                        and body['expectedScopeType'] == 'PLATFORM' and body['expectedScopeId'] is None, 'Exact actor and PLATFORM envelope required')
                proposed = body.get('input', {})
                if verb == 'create':
                    definition = proposed.get('definition', {})
                    allowed = set(MANDATORY) | ({'description', 'apiKey', 'metadata'} if actor == 'admin' else set())
                    require(data is None and set(proposed) == {'definition'} and set(MANDATORY) <= set(definition) <= allowed
                            and definition.get('productCode') == CODE and self.state['run'] in definition.get('productName', '')
                            and definition.get('billable') is True, 'One dedicated product row with approved fields only')
                    require('apiKey' not in definition or definition['apiKey'] == 'fixture-marker-not-a-credential', 'Only the inert fixture marker')
                elif verb == 'delete':
                    targets = proposed.get('targets', [])
                    require(len(targets) == 1 and set(targets[0]) == {'id', 'revision'}
                            and targets[0]['id'] == str(data) and re.fullmatch(r'[1-9][0-9]*', targets[0]['revision']), 'One exact deletion target and revision required')
                else:
                    definition = proposed.get('definition', {})
                    marker = actor == 'admin' and definition == {'apiKey': 'fixture-marker-not-a-credential'}
                    negative = actor == 'tester' and self.field_probe_command is not None and body.get('commandId') == self.field_probe_command \
                        and definition == {'apiKey': 'forbidden-field-probe'}
                    require(proposed.get('id') == data and set(proposed) == {'id', 'expectedRevision', 'definition'}
                            and (set(definition) == {'description'} or marker or negative),
                            'Only exact row description, fixed administrator marker, or dedicated denial probe')
                    self.positive(proposed['expectedRevision'])
            else:
                require(set(body) == {'commandId', 'previewId'}, 'Exact prepared commit envelope')
                require(body.get('commandId') not in self.state.get('forbiddenFieldProbeCommands', []),
                        'A negative field probe can never be committed')
                prepared = self.prepared.get(body.get('commandId'))
                require(verb != 'create' or data is None, 'The one row already exists; no second create commit')
                require(prepared and prepared['actor'] == actor and prepared['verb'] == verb
                        and prepared['previewId'] == body.get('previewId'), 'Only this run\'s original prepared command')
            cleanup = verb == 'delete'
        else:
            raise ValueError('Write endpoint is outside the approved run')
        require((active and not self.state['cleanupOnly']) or cleanup, 'Fixed window ended or recovery active; cleanup only')

    def call(self, actor, path, body=None, method=None):
        require(actor in self.sessions and path.startswith('/') and not path.startswith('//'), 'Normal local session required')
        verb = method or ('POST' if body is not None else 'GET')
        if verb != 'GET':
            require(not self.state.get('unresolvedWrite'), 'An earlier write is unresolved; read and reconcile it before any further write')
            self.guard_write(actor, path, body or {}, verb)
        self.inflight = {'actor': actor, 'method': verb, 'path': path, 'commandId': (body or {}).get('commandId')}
        if verb != 'GET':
            self.state['unresolvedWrite'] = {**self.inflight, 'input': {k: v for k, v in (body or {}).items() if k != 'initialPassword'}}
        self.event('before-request', **self.inflight)
        status, result = self.sessions[actor].call(path, body, method)
        if path == '/platform/user-provisions' and status == 201:
            self.state['userId'] = str(result['userId'])
        if path == '/sys/roles' and status == 201:
            key = next(k for k, v in self.state['roleCodes'].items() if v == body['code'])
            self.state['roles'][key] = str(result['id'])
            self.state.setdefault('createdRoleCodes', []).append(body['code'])
        if re.fullmatch(r'/sys/roles/\d+/navigation-grants', path) and status == 200 and verb == 'PUT':
            stage = next(k for k, d in self.drafts.items() if d['roleId'] == path.split('/')[3] and d['command'] == body)
            self.state.setdefault('currentRoleStages', {})['R2' if stage.startswith('aux') else 'R'] = stage
        if path == '/platform/role-assignment-requests' and status == 200:
            self.record_request(body, result)
        field_probe = (body or {}).get('commandId') in self.state.get('forbiddenFieldProbeCommands', [])
        if '/demo/export-usage/prepare/' in path and status == 200 and not field_probe:
            self.prepared[body['commandId']] = {'actor': actor, 'verb': path.rsplit('/', 1)[-1],
                                              'previewId': result['previewId'], 'input': body['input']}
            self.state['preparedCommands'] = deepcopy(self.prepared)
        if path == '/demo/export-usage/commit/create' and status == 200:
            mutation = result['mutation']
            require(len(mutation['affectedIds']) == 1, 'Single-row create receipt required')
            self.state['dataId'] = str(mutation['affectedIds'][0])
            self.state['createReceipt'] = mutation
            self.state['browserCreatePending'] = False
        if re.fullmatch(r'/platform/role-assignment-requests/\d+/approve', path) and status == 200:
            record = self.state['requestRecords'][path.split('/')[3]]
            if record['stage'] == 'A' and record['body']['actionType'] == 'GRANT' and self.state['dataId'] is None:
                self.state['browserCreatePending'] = True
        if self.self_review_probe and status not in (400, 403):
            raise ValueError('Self-review unexpectedly did not deny; stop and reconcile')
        if verb != 'GET' and (status in (200, 201, 204) or 400 <= status < 500):
            self.state.pop('unresolvedWrite', None)
        if field_probe and status == 200:
            self.state['cleanupOnly'] = True
            self.state['safetyFailure'] = {'kind': 'FORBIDDEN_FIELD_PREPARATION_ACCEPTED', 'commandId': body['commandId']}
        self.event('response', **self.inflight, status=status)
        self.inflight = None
        return {'status': status, 'body': result}

    def checked(self, actor, path, body=None, method=None, expected=200):
        result = self.call(actor, path, body, method)
        require(result['status'] == expected, f"Unexpected {result['status']} for {path}; do not retry a write blindly")
        return result['body']

    def preflight(self):
        require(not self.state['started'], 'Preflight before the fixed window only')
        for action in sorted(ACTIONS):
            options = self.checked('admin', '/sys/permissions/options?keyword=' + action + '&limit=10')
            matches = [p for p in options if p['permissionCode'] == action]
            require(len(matches) == 1, 'Current unique permission required')
            self.state['permissionIds'][action] = str(matches[0]['id'])
        nav = self.checked('admin', '/sys/roles/1040/navigation-grants')
        nodes = {node['key']: node for node in nav['nodes']}
        selected = {}
        for action in ('demo-usage-create', 'demo-usage-view', 'demo-usage-update'):
            matches = [n for n in nodes.values() if n.get('actionKey') == action and n.get('path') == '/export/testData']
            require(len(matches) == 1, 'Exactly one current PLATFORM demo entry required: ' + action)
            node = matches[0]
            keys = []
            while node:
                require(node['enabled'] and not node.get('businessIssue') and node['key'] not in keys, 'Invalid display closure')
                keys.append(node['key'])
                parent = node.get('parentKey')
                require(parent is None or parent in nodes, 'Missing parent')
                node = nodes.get(parent)
            selected[action] = keys
        self.navigation = {'entries': selected, 'nodes': {k: nodes[k] for keys in selected.values() for k in keys}}
        sample = self.checked('admin', '/demo/export-usage?purpose=view&page=0&size=1&productCode=' + CODE)
        require(int(sample['total']) == 0, 'Dedicated code must have zero rows before this one-row run')
        result = {'permissionIds': self.state['permissionIds'], 'navigation': self.navigation,
                  'codeRows': sample['total'], 'timerStarted': False}
        (self.directory / 'restricted-preflight.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
        return result

    def role_definition(self, key, enabled=True):
        return {'name': '六项受限验收 ' + key + ' ' + self.state['run'],
                'code': self.state['roleCodes'][key], 'description': 'Dedicated bounded acceptance; audit retained',
                'builtin': False, 'enabled': enabled, 'riskLevel': 'LOW', 'approvalMode': 'ONE_STEP'}

    def setup(self):
        require(self.navigation and not self.state['started'], 'Reviewed current preflight required')
        self.start()
        self.state['provisionCommandId'] = str(uuid.uuid4())
        self.checked('admin', '/platform/user-provisions', self.provision_body(), expected=201)
        for key in ('R', 'R2'):
            self.checked('admin', '/sys/roles', self.role_definition(key), expected=201)
            snap = self.checked('admin', f"/sys/roles/{self.state['roles'][key]}/navigation-grants")
            require(not snap['selectedKeys'] and not snap['businessPermissionIds'], 'Fresh role must be empty')
        return {k: v for k, v in self.state.items() if k != 'events'}

    def condition(self, action, billable=None):
        def eq(namespace, key, value):
            return {'kind': 'equal', 'attribute': {'namespace': namespace, 'name': key},
                    'expected': {'kind': 'flag' if isinstance(value, bool) else 'text', 'value': value}}
        conditions = [eq('SUBJECT', 'id', self.state['userId']), eq('RESOURCE', 'tenantId', 'PLATFORM')]
        if action.endswith(':list'):
            conditions.append(eq('RESOURCE', 'id', 'dataset'))
        else:
            conditions.append(eq('RESOURCE', 'productCode', CODE))
            if self.state['dataId'] is not None:
                conditions.append(eq('RESOURCE', 'id', self.state['dataId']))
            if billable is not None:
                conditions.append(eq('RESOURCE', 'billable', billable))
        return {'kind': 'all', 'conditions': conditions}

    def draft(self, stage):
        require(self.state['started'], 'The run has not started')
        require(stage in ('initial', 'row', 'aux-false', 'aux-true', 'read-only', 'aux-clear', 'main-clear'), 'Finite stage required')
        key = 'R2' if stage.startswith('aux') else 'R'
        role = self.state['roles'][key]
        snap = self.checked('admin', f'/sys/roles/{role}/navigation-grants')
        require(set(map(str, snap['businessPermissionIds'])) <= set(self.state['permissionIds'].values()), 'Unexpected role permission drift; do not erase it')
        require(set(snap['selectedKeys']) <= set(self.navigation.get('nodes', {})), 'Unexpected navigation drift; do not erase it')
        require(stage != 'initial' or self.state['dataId'] is None, 'Create stage cannot be restored after the one row')
        verbs = {'initial': ['list', 'read', 'create'], 'row': ['list', 'read', 'update'],
                 'aux-false': ['read'], 'aux-true': ['read'], 'read-only': ['list', 'read'],
                 'aux-clear': [], 'main-clear': []}[stage]
        if stage not in ('initial', 'aux-clear', 'main-clear'):
            require(self.state['dataId'] is not None, 'Exact created row required')
        keys = set()
        if key == 'R':
            for verb in verbs:
                entry = {'create': 'demo-usage-create', 'read': 'demo-usage-view', 'update': 'demo-usage-update'}.get(verb)
                if entry:
                    keys.update(self.navigation['entries'][entry])
        additions = []
        for verb in verbs:
            action = 'platform:demo:usage:' + verb
            pid = self.state['permissionIds'][action]
            source = self.checked('admin', f'/sys/roles/{role}/permission-grants/{pid}')
            item = {'permissionId': pid, 'expectedRevision': source['revision'],
                    'conditionDocument': json.dumps(self.condition(action, stage == 'aux-true' if key == 'R2' else None), separators=(',', ':'))}
            if verb != 'list':
                readable = ['apiKey'] if key == 'R2' else [] if verb == 'create' else VISIBLE
                writable = MANDATORY if verb == 'create' else ['description'] if verb == 'update' else []
                item['fieldRulesDocument'] = json.dumps({'readable': readable, 'writable': writable}, separators=(',', ':'))
            additions.append(item)
        wanted = {self.state['permissionIds']['platform:demo:usage:' + v] for v in verbs}
        command = {'commandId': str(uuid.uuid4()), 'expectedRevision': snap['revision'], 'catalogRevision': snap['catalogRevision'],
                   'expectedBusinessRevision': snap['businessRevision'], 'addKeys': sorted(keys - set(snap['selectedKeys'])),
                   'removeKeys': sorted(set(snap['selectedKeys']) - keys), 'businessConditions': additions,
                   'removeBusinessPermissionIds': sorted(set(map(str, snap['businessPermissionIds'])) - wanted),
                   'explicitBusinessPermissionIds': sorted(wanted), 'sharedScopes': []}
        self.drafts[stage] = {'roleId': role, 'command': command}
        self.event('draft-prepared', stage=stage, roleId=role, permissionIds=sorted(wanted), navigationKeys=sorted(keys))
        return self.drafts[stage]

    @staticmethod
    def instant(value):
        parsed = dt.datetime.fromisoformat(value.replace('Z', '+00:00'))
        require(parsed.tzinfo is not None, 'Absolute offset deadline required')
        return parsed

    @staticmethod
    def positive(value):
        require(isinstance(value, str) and re.fullmatch(r'[1-9][0-9]{0,18}', value)
                and int(value) <= 9223372036854775807, 'Canonical signed-64 string required')
        return value

    @staticmethod
    def without_digest(body):
        return {k: v for k, v in body.items() if k != 'activationReviewDigest'}

    @staticmethod
    def check_digest(digest, report):
        if digest is not None:
            require(report and report.get('canConfirm') is True and digest == report.get('digest'),
                    'Only an explicitly confirmed current report digest')

    def provision_body(self):
        return {'commandId': self.state['provisionCommandId'], 'username': self.state['username'],
                'userCode': self.state['userCode'], 'profile': {'displayName': '六项受限验收 ' + self.state['run'],
                'email': None, 'phone': None}, 'initialPassword': self.password}

    def capture_report(self, result, record):
        report = (result.get('body') or {}).get('roleAssignmentReview') if result['status'] == 409 else None
        if report:
            require(re.fullmatch('[0-9a-f]{64}', report.get('digest', ''))
                    and str(report['targetUserId']) == self.state['userId']
                    and set(map(str, report['roleIds'])) == set(map(str, record['body']['roleIds'])),
                    'Report does not describe this exact intent')
            if record['body']['actionType'] == 'GRANT':
                require(self.instant(report['requestedEndTime']) == self.instant(record['body']['requestedEndTime']),
                        'Report deadline drift')
            record['report'] = report
            self.persist()
            return {'status': 409, 'needsExplicitConfirmation': True, 'report': report}
        return result

    def assignment_options(self):
        return self.checked('admin', '/platform/roles/options?targetUserId=' + self.state['userId']
                            + '&actionType=REVOKE&limit=500')

    def bind_assignment(self, stage):
        require(stage in ('A', 'A2', 'B'), 'Unknown finite assignment stage')
        grants = [r for r in self.state['requestRecords'].values()
                  if r['stage'] == stage and r['body']['actionType'] == 'GRANT' and r.get('status') == 'APPLIED']
        require(len(grants) == 1, 'An applied independent grant must precede source binding')
        role = self.state['roles']['R2' if stage == 'A2' else 'R']
        matches = [x for x in self.assignment_options() if str(x['roleId']) == role and x.get('assignmentId')]
        require(len(matches) == 1, 'Exactly one current assignment for this dedicated role required')
        item = matches[0]
        source = {'roleId': role, 'assignmentId': self.positive(item['assignmentId']),
                  'expectedRevision': self.positive(item['assignmentRevision'])}
        end = dt.datetime.fromisoformat(item['assignmentEndTime'])
        if end.tzinfo is None:
            end = end.replace(tzinfo=ZoneInfo('Asia/Shanghai'))
        require(end == self.instant(grants[0]['body']['requestedEndTime']), 'Persisted assignment deadline drift')
        prior = self.state['assignments'].get(stage)
        require(prior is None or prior == source, 'Never retarget an old source to a replacement')
        if stage == 'B':
            require(source['assignmentId'] != self.state['assignments']['A']['assignmentId'], 'Replacement must have a new source ID')
        self.state['assignments'][stage] = source
        self.event('source-bound', stage=stage, **source)
        return source

    def prepare_assignment(self, stage, action):
        require(stage in ('A', 'A2', 'B') and action in ('GRANT', 'REVOKE'), 'Finite assignment intent required')
        key = stage + ':' + action
        if key not in self.state['assignmentDrafts']:
            role = self.state['roles']['R2' if stage == 'A2' else 'R']
            body = {'targetUserId': self.state['userId'], 'roleIds': [role], 'actionType': action,
                    'reason': self.state['run'] + ':' + key}
            if action == 'GRANT':
                require(not self.state['cleanupOnly'], 'Recovery cannot make new grants')
                require(not any(r['stage'] == stage and r['body']['actionType'] == action
                                for r in self.state['requestRecords'].values()), 'Stage was already submitted; never renew it')
                if stage == 'B':
                    require(self.state['dataId'] and self.state.get('revoked', {}).get('A')
                            and any(r['stage'] == 'A' and r['body']['actionType'] == 'REVOKE' and r['status'] == 'APPLIED'
                                    and r['body']['assignmentTargets'] == [self.state['assignments'].get('A')]
                                    for r in self.state['requestRecords'].values()), 'Revoke exact A before replacement B')
                    require(all(x.get('assignmentId') != self.state['assignments']['A']['assignmentId']
                                for x in self.assignment_options()), 'Original A still exists')
                body['requestedEndTime'] = self.state['replacementEnd' if stage == 'B' else 'firstEnd']
            else:
                require(stage in self.state['assignments'], 'Bind the actual original assignment before revoking')
                body['assignmentTargets'] = [deepcopy(self.state['assignments'][stage])]
            self.state['assignmentDrafts'][key] = {'stage': stage, 'body': body}
            self.persist()
        draft = self.state['assignmentDrafts'][key]
        result = self.call('admin', '/platform/role-assignment-requests/precheck', draft['body'])
        return self.capture_report(result, draft)

    def submit_assignment(self, stage, action, digest=None):
        key = stage + ':' + action
        require(key in self.state['assignmentDrafts'], 'Prepare the exact intent first')
        draft = self.state['assignmentDrafts'][key]
        require(not any(r['stage'] == stage and r['body']['actionType'] == action for r in self.state['requestRecords'].values()),
                'Request already recorded; inspect its exact ID instead of submitting again')
        body = deepcopy(draft['body'])
        if digest is not None:
            self.check_digest(digest, draft.get('report'))
            body['activationReviewDigest'] = digest
        elif draft.get('report'):
            return {'status': 409, 'needsExplicitConfirmation': True, 'report': draft['report']}
        check = self.capture_report(self.call('admin', '/platform/role-assignment-requests/precheck', body), draft)
        if check['status'] != 204:
            return check
        return self.capture_report(self.call('admin', '/platform/role-assignment-requests', body), draft)

    def record_request(self, body, result):
        require(isinstance(result, list) and len(result) == 1, 'Exactly one request response required')
        item = result[0]
        draft = next(d for d in self.state['assignmentDrafts'].values()
                     if self.without_digest(d['body']) == self.without_digest(body))
        self.validate_request(item, body)
        request_id = self.positive(str(item['id']))
        require(request_id not in self.state['requestRecords'], 'Unexpected duplicate request result')
        self.state['requests'].append(int(request_id))
        self.state['requestRecords'][request_id] = {'stage': draft['stage'], 'body': self.without_digest(body), 'status': item['status']}

    def validate_request(self, item, body):
        if item.get('status') == 'APPLIED':
            require(str(item.get('reviewedBy')) == '3289', 'Only the independently approved request may be treated as applied')
        require(str(item['targetUserId']) == self.state['userId'] and str(item['roleId']) == str(body['roleIds'][0])
                and item['actionType'] == body['actionType'] and str(item['requestedBy']) == '1481'
                and item['reason'] == body['reason'], 'Returned request differs from exact intent')
        if body['actionType'] == 'GRANT':
            require(self.instant(item['requestedEndTime']) == self.instant(body['requestedEndTime']), 'Returned deadline differs')
        else:
            target = body['assignmentTargets'][0]
            require(item['targetAssignmentId'] == target['assignmentId']
                    and item['targetAssignmentRevision'] == target['expectedRevision']
                    and item.get('requestedEndTime') is None, 'Returned revocation source differs')

    def approve(self, request_id, digest=None, probe=False):
        request_id = self.positive(str(request_id))
        record = self.state['requestRecords'][request_id]
        body = {'comment': self.state['run'] + ':independent-review'}
        if digest is not None:
            self.check_digest(digest, record.get('report'))
            body['activationReviewDigest'] = digest
        elif record.get('report') and not probe:
            return {'status': 409, 'needsExplicitConfirmation': True, 'report': record['report']}
        require(not probe or record['status'] == 'PENDING', 'Self-review denial probe requires a pending request')
        self.self_review_probe = probe
        try:
            result = self.call('admin' if probe else 'reviewer', '/platform/role-assignment-requests/' + request_id + '/approve', body)
        finally:
            self.self_review_probe = False
        if probe:
            return result
        if result['status'] == 200:
            item = result['body']
            self.validate_request(item, record['body'])
            require(str(item['id']) == request_id and str(item['reviewedBy']) == '3289'
                    and item['status'] == 'APPLIED', 'Independent approval did not apply the exact request')
            record['status'] = 'APPLIED'
            if record['body']['actionType'] == 'GRANT':
                self.bind_assignment(record['stage'])
            else:
                original = record['body']['assignmentTargets'][0]
                require(all(x.get('assignmentId') != original['assignmentId'] for x in self.assignment_options()), 'Exact source remains after revoke')
                self.state.setdefault('revoked', {})[record['stage']] = True
            self.persist()
        return self.capture_report(result, record)

    def restore(self):
        require(not self.state['started'], 'Cannot restore over a running console')
        path = self.directory / 'restricted-lifecycle-journal.json'
        require(path.is_file() and not path.is_symlink(), 'Exact local journal required')
        saved = json.loads(path.read_text())
        require(saved['approval'] == self.state['approval'] and saved['started'] and saved['approved']
                and not saved['mayAddGovernanceNavigation'] and not saved['mayRestoreWorkload'], 'Journal approval mismatch')
        start = self.instant(saved['start'])
        require(re.fullmatch(r'[0-9]{14}_[0-9a-f]{4}', saved['run'])
                and saved['run'].startswith(start.astimezone(dt.timezone.utc).strftime('%Y%m%d%H%M%S')), 'Run identity and original start mismatch')
        require(saved['username'] == 'rbac3_enforce_user_' + saved['run']
                and saved['userCode'] == 'rbac3-six-' + saved['run'].replace('_', '-')
                and saved['roleCodes'] == {'R': 'ROLE_SIX_' + saved['run'].upper(), 'R2': 'ROLE_SIX_AUX_' + saved['run'].upper()},
                'Journal names cannot retarget existing identities or roles')
        for value in [saved.get('userId'), saved.get('dataId'), *saved['roles'].values()]:
            if value is not None:
                self.positive(value)
        for key, minutes in [('firstEnd', 10), ('replacementEnd', 25), ('cleanupDeadline', 30)]:
            require(self.instant(saved[key]) == start + dt.timedelta(minutes=minutes), 'Original deadline must not be reset')
        require(set(saved['roles']) <= {'R', 'R2'} and set(saved['assignments']) <= {'A', 'A2', 'B'}, 'Unexpected fixture scope')
        self.state, self.password = saved, None
        self.prepared = deepcopy(saved.get('preparedCommands', {}))
        self.state['cleanupOnly'] = True
        preflight = json.loads((self.directory / 'restricted-preflight.json').read_text())
        self.navigation = preflight['navigation']
        self.event('restored-cleanup-only')
        return self.public_state()

    def public_state(self):
        return {k: v for k, v in self.state.items() if k != 'events'}

    def reconcile(self, candidate_id=None):
        """Read only. Absence/403/UNKNOWN never proves a lost write did not commit."""
        pending = self.state.get('unresolvedWrite')
        if not pending:
            return {'resolved': True, 'pending': None}
        path, body, actor = pending['path'], pending['input'], pending['actor']
        applied = False
        if path in ('/platform/user-provisions', '/sys/roles') and candidate_id is not None:
            candidate_id = self.positive(candidate_id)
            row = self.checked('admin', ('/platform/identities/' if path == '/platform/user-provisions' else '/sys/roles/') + candidate_id)
            if path == '/platform/user-provisions':
                require(row['definition']['username'] == self.state['username'] and row['definition']['userCode'] == self.state['userCode']
                        and row.get('builtin') is False, 'Candidate identity is not this exact provision')
                self.state['userId'] = candidate_id
            else:
                require(all(row.get(k) == v for k, v in body.items()), 'Candidate role differs from this exact creation')
                key = next(k for k, code in self.state['roleCodes'].items() if code == body['code'])
                self.state['roles'][key] = candidate_id
                self.state.setdefault('createdRoleCodes', []).append(body['code'])
            applied = True
        elif path == '/platform/role-assignment-requests' and candidate_id is not None:
            item = self.checked('admin', '/platform/role-assignment-requests/' + self.positive(candidate_id))
            self.record_request(body, [item])
            applied = True
        elif re.fullmatch(r'/platform/role-assignment-requests/\d+/(approve|cancel|reject)', path):
            request_id = path.split('/')[3]
            item = self.checked('admin', '/platform/role-assignment-requests/' + request_id)
            self.validate_request(item, self.state['requestRecords'][request_id]['body'])
            if item['status'] in ('APPLIED', 'CANCELED', 'REJECTED'):
                record = self.state['requestRecords'][request_id]
                record['status'] = item['status']
                if item['status'] == 'APPLIED' and record['stage'] == 'A' and record['body']['actionType'] == 'GRANT' and self.state['dataId'] is None:
                    self.state['browserCreatePending'] = True
                applied = True
        elif re.fullmatch(r'/demo/export-usage/commit/(create|update)', path):
            verb = path.rsplit('/', 1)[-1]
            result = self.call(actor, '/demo/export-usage/commands/' + verb + '/' + body['commandId'] + '/result')
            if result['status'] == 200 and result['body']['status'] in ('APPLIED', 'NOT_APPLIED_FINAL'):
                answer = result['body']
                require(answer['commandId'] == body['commandId'] and answer['verb'] == verb, 'Result command or verb mismatch')
                if answer['status'] == 'APPLIED':
                    receipt = answer['mutation']
                    require(receipt['commandId'] == body['commandId'] and len(receipt['affectedIds']) == 1, 'Exact mutation receipt required')
                    self.positive(receipt['affectedIds'][0])
                    if verb == 'create':
                        require(receipt['resultRevision'] == '1' and self.state['dataId'] in (None, receipt['affectedIds'][0]), 'Create receipt identity or revision mismatch')
                        self.state['dataId'], self.state['createReceipt'] = receipt['affectedIds'][0], receipt
                        self.state['browserCreatePending'] = False
                    else:
                        original = self.prepared.get(body['commandId'])
                        require(original and receipt['affectedIds'] == [original['input']['id']]
                                and receipt['resultRevision'] == str(int(original['input']['expectedRevision']) + 1), 'Original update receipt mismatch')
                else:
                    require(answer.get('mutation') is None, 'Final not-applied result cannot include a mutation')
                applied = True
        elif '/demo/export-usage/prepare/' in path:
            # This console never sends commit until a successful preparation has been recorded.
            # An unacknowledged preparation cannot mutate the business row and is never reused.
            self.state.setdefault('abandonedPreparations', []).append(body['commandId'])
            applied = True
        if applied:
            self.state.pop('unresolvedWrite', None)
            self.event('write-reconciled', path=path, commandId=pending.get('commandId'))
        return {'resolved': applied, 'pending': self.state.get('unresolvedWrite'),
                'boundary': 'Unknown stays blocked; no absent-receipt or HTTP-error inference'}

    def verify_owned_fixtures(self):
        # A restored local ID is not ownership proof. Match immutable run names against current formal reads.
        for action, pid in self.state['permissionIds'].items():
            require(action in ACTIONS, 'Unexpected journal permission action')
            options = self.checked('admin', '/sys/permissions/options?keyword=' + action + '&limit=10')
            matches = [x for x in options if x['permissionCode'] == action]
            require(len(matches) == 1 and str(matches[0]['id']) == pid, 'Journal permission identity drift')
        if self.state['userId']:
            row = self.checked('admin', '/platform/identities/' + self.state['userId'])
            require(str(row['userId']) == self.state['userId'] and row['builtin'] is False
                    and row['definition']['username'] == self.state['username']
                    and row['definition']['userCode'] == self.state['userCode'], 'Current identity is not this run\'s new tester')
        for key, role in self.state['roles'].items():
            row = self.checked('admin', '/sys/roles/' + role)
            expected = self.role_definition(key)
            require(str(row['id']) == role and row.get('recordTenantId') is None
                    and all(row.get(k) == v for k, v in expected.items() if k != 'enabled'),
                    'Current role differs from the new PLATFORM acceptance role')

    def cleanup(self):
        if self.state.get('httpCleanupComplete'):
            return {'httpCleanupComplete': True, 'awaitingIndependentDbReceipt': True}
        if not self.state['started']:
            return {'cleanupRequired': False}
        self.state['cleanupOnly'] = True
        self.persist()
        require(not self.state.get('unresolvedWrite'), 'Cleanup blocked by unresolved write; reconcile first')
        require({'admin', 'reviewer'} <= self.sessions.keys(), 'Cleanup needs the original two independently authenticated actors')
        self.verify_owned_fixtures()
        # Cancel unapproved grants first. Applied grants are bound to their immutable source below.
        for request_id, record in list(self.state['requestRecords'].items()):
            item = self.checked('admin', '/platform/role-assignment-requests/' + request_id)
            self.validate_request(item, record['body'])
            record['status'] = item['status']
            if item['status'] == 'APPLIED' and record['stage'] == 'A' and record['body']['actionType'] == 'GRANT' and self.state['dataId'] is None:
                self.state['browserCreatePending'] = True
            if item['status'] == 'PENDING' and record['body']['actionType'] == 'GRANT':
                self.checked('admin', '/platform/role-assignment-requests/' + request_id + '/cancel', {}, expected=204)
                record['status'] = 'CANCELED'
            elif item['status'] == 'APPLIED' and record['body']['actionType'] == 'GRANT' and record['stage'] not in self.state['assignments']:
                self.bind_assignment(record['stage'])
        for stage, source in list(self.state['assignments'].items()):
            options = self.assignment_options()
            present = [x for x in options if x.get('assignmentId') == source['assignmentId']]
            if not present:
                proved = any(r['stage'] == stage and r['body']['actionType'] == 'REVOKE' and r['status'] == 'APPLIED'
                             and r['body']['assignmentTargets'] == [source] for r in self.state['requestRecords'].values())
                require(proved, 'Source invisible without exact applied revoke receipt; independent reconciliation required')
                self.state.setdefault('revoked', {})[stage] = True
                continue
            require(present[0]['assignmentRevision'] == source['expectedRevision'], 'Source generation drift; never delete replacement')
            requests = [(i, r) for i, r in self.state['requestRecords'].items() if r['stage'] == stage and r['body']['actionType'] == 'REVOKE']
            if not requests:
                check = self.prepare_assignment(stage, 'REVOKE')
                require(check['status'] == 204, 'Cleanup revocation needs explicit review; inspect the saved report')
                result = self.submit_assignment(stage, 'REVOKE')
                require(result['status'] == 200, 'Cleanup revocation submission incomplete')
                requests = [(i, r) for i, r in self.state['requestRecords'].items() if r['stage'] == stage and r['body']['actionType'] == 'REVOKE']
            request_id, record = requests[0]
            require(record['status'] in ('PENDING', 'APPLIED'), 'Existing revoked request cannot be silently replaced')
            if record['status'] == 'PENDING':
                result = self.approve(request_id)
                require(result['status'] == 200, 'Cleanup approval needs explicit review; inspect saved report')
        # Atomically clear only known approved source/navigation sets, then retire ordinary roles.
        for key in ('R2', 'R'):
            if key not in self.state['roles']:
                continue
            stage = 'aux-clear' if key == 'R2' else 'main-clear'
            draft = self.draft(stage)
            self.checked('admin', '/sys/roles/' + draft['roleId'] + '/navigation-grants', draft['command'], 'PUT')
            self.checked('admin', '/sys/roles/' + draft['roleId'], self.role_definition(key, False), 'PUT', expected=204)
            snap = self.checked('admin', '/sys/roles/' + draft['roleId'] + '/navigation-grants')
            require(not snap['selectedKeys'] and not snap['businessPermissionIds'], 'Role cleanup remains incomplete')
        if self.state.get('browserCreatePending'):
            # All known exact sources were revoked, then both roles' business sources cleared and roles disabled.
            # These successful guarded writes serialize against T's commits; the closed actor cannot submit another create.
            # This proves residual ownership/absence only, never that a lost historical command was NOT_APPLIED_FINAL.
            page = self.checked('admin', '/demo/export-usage?purpose=view&page=0&size=100&productCode=' + CODE)
            require(int(page['total']) in (0, 1), 'Unexpected same-code rows after source closure; independent reconciliation required')
            if int(page['total']) == 1:
                require(len(page['rows']) == 1, 'Exact current residual row required')
                row = page['rows'][0]
                require(row['definition']['productCode'] == CODE and self.state['run'] in row['definition']['productName'], 'Residual row ownership differs')
                self.state['dataId'] = self.positive(row['id'])
            self.state['browserCreatePending'] = False
            self.event('browser-residual-reconciled-after-source-closure', dataId=self.state['dataId'],
                       historicalOutcome='UNKNOWN unless separately proved by command receipt')
        if self.state['dataId'] and not self.state.get('dataDeleted'):

            row = self.checked('admin', '/demo/export-usage/' + self.state['dataId'])
            require(row['definition']['productCode'] == CODE and self.state['run'] in row['definition']['productName'], 'Data ownership drift')
            command = str(uuid.uuid4())
            prepared = self.checked('admin', '/demo/export-usage/prepare/delete', {'commandId': command,
                'input': {'targets': [{'id': self.state['dataId'], 'revision': row['revision']}]},
                'expectedActorId': '1481', 'expectedScopeType': 'PLATFORM', 'expectedScopeId': None})
            receipt = self.checked('admin', '/demo/export-usage/commit/delete', {'commandId': command, 'previewId': prepared['previewId']})
            require(receipt['mutation']['affectedIds'] == [self.state['dataId']], 'Exact delete receipt required')
            self.state['deleteReceipt'], self.state['dataDeleted'] = receipt['mutation'], True
            self.persist()
        if self.state['userId'] and not self.state.get('userDeleted'):
            require(not any(str(x['roleId']) in self.state['roles'].values() for x in self.assignment_options()), 'Test assignment remains')
            row = self.checked('admin', '/platform/identities/' + self.state['userId'])
            if not row['deleted']:
                row = self.checked('admin', '/platform/identities/' + self.state['userId'] + '/deletion',
                                   {'commandId': str(uuid.uuid4()), 'expectedRevision': row['revision']})
            require(row['deleted'] is True, 'New identity was not soft deleted')
            self.state['userDeleted'] = True
        self.state['httpCleanupComplete'] = True
        self.state['awaitingIndependentDbReceipt'] = True
        self.event('http-cleanup-complete', boundary='Formal HTTP receipts; root still performs independent SQL baseline reconciliation')
        return {'httpCleanupComplete': True, 'awaitingIndependentDbReceipt': True, 'userId': self.state['userId'], 'dataId': self.state['dataId'], 'roles': self.state['roles']}

    def fixed_field_operation(self, negative=False):
        require(self.state['dataId'] and not self.state['cleanupOnly']
                and self.now() < self.instant(self.state['cleanupDeadline']), 'Live exact-row stage required')
        if negative:
            require(self.state.get('currentRoleStages', {}).get('R') == 'row' and 'A' in self.state['assignments']
                    and not self.state.get('revoked', {}).get('A') and self.now() < self.instant(self.state['firstEnd']),
                    'Field rejection probe requires the active first assignment and its row update stage')
        if not negative and self.state.get('fixtureMarkerReceipt'):
            return {'alreadyApplied': True, 'mutation': self.state['fixtureMarkerReceipt']}
        row = self.checked('admin', '/demo/export-usage/' + self.state['dataId'])
        require(row['definition']['productCode'] == CODE and self.state['run'] in row['definition']['productName'], 'Exact fixture row ownership required')
        if not negative:
            require(row['definition'].get('apiKey') in (None, 'fixture-marker-not-a-credential'), 'Unexpected existing marker; do not overwrite')
        actor = 'tester' if negative else 'admin'
        command = str(uuid.uuid4())
        body = {'commandId': command, 'input': {'id': self.state['dataId'], 'expectedRevision': row['revision'],
                'definition': {'apiKey': 'forbidden-field-probe' if negative else 'fixture-marker-not-a-credential'}},
                'expectedActorId': self.state['userId'] if negative else '1481', 'expectedScopeType': 'PLATFORM', 'expectedScopeId': None}
        if negative:
            # Persist before dispatch: even a lost preparation response must never become a committable command.
            self.state.setdefault('forbiddenFieldProbeCommands', []).append(command)
            self.field_probe_command = command
            self.persist()
        try:
            prepared = self.call(actor, '/demo/export-usage/prepare/update', body)
        finally:
            self.field_probe_command = None
        if negative:
            require(prepared['status'] != 200, 'SECURITY FAILURE: forbidden field preparation accepted; commit prohibited, cleanup only')
            require(prepared['status'] == 403, 'Field denial probe did not return the expected 403')
            self.event('forbidden-field-denied', commandId=command, dataId=self.state['dataId'], status=403)
            return {'status': 403, 'commandId': command, 'commitProhibited': True}
        require(prepared['status'] == 200, 'Administrator marker preparation failed; do not retry blindly')
        result = self.checked('admin', '/demo/export-usage/commit/update', {'commandId': command, 'previewId': prepared['body']['previewId']})
        receipt = result['mutation']
        require(receipt['commandId'] == command and receipt['affectedIds'] == [self.state['dataId']]
                and receipt['resultRevision'] == str(int(row['revision']) + 1), 'Exact administrator marker receipt required')
        self.state['fixtureMarkerReceipt'] = receipt
        self.event('fixture-marker-applied', commandId=command, dataId=self.state['dataId'], revision=receipt['resultRevision'])
        return result

    def browser_fill(self, field, ref):
        require(field in ('username', 'password') and isinstance(ref, str) and re.fullmatch(r'(?:f[0-9]+)?e[1-9][0-9]*', ref), 'Observed textbox ref and credential field required')
        require(self.state['userId'] and self.password and not self.state['cleanupOnly']
                and self.now() < self.instant(self.state['cleanupDeadline']), 'Live approved tester window required')
        value = self.state['username'] if field == 'username' else self.password
        result = subprocess.run(['/Users/bliu/.nvm/versions/node/v24.14.0/bin/node',
            '/Users/bliu/.npm/_npx/31e32ef8478fbf80/node_modules/@playwright/cli/playwright-cli.js',
            '-s=six-items-restricted', 'fill', ref, value], capture_output=True, text=True, timeout=30)
        require(result.returncode == 0, 'Credential fill failed; CLI output withheld')
        return {'filled': field, 'ref': ref, 'session': 'six-items-restricted'}

    def dispatch(self, packet):
        op = packet['op']
        if op == 'seed-api-key-marker':
            return self.fixed_field_operation()
        if op == 'forbidden-field-probe':
            return self.fixed_field_operation(negative=True)
        if op == 'restore':
            return self.restore()
        if op == 'cleanup':
            return self.cleanup()
        if op == 'reconcile':
            return self.reconcile(packet.get('candidateId'))
        if op == 'prepare-assignment':
            return self.prepare_assignment(packet['stage'], packet['action'])
        if op == 'submit-assignment':
            return self.submit_assignment(packet['stage'], packet['action'], packet.get('confirmDigest'))
        if op in ('approve', 'self-review-denial'):
            return self.approve(packet['requestId'], packet.get('confirmDigest'), op == 'self-review-denial')
        if op == 'bind-assignment':
            return self.bind_assignment(packet['stage'])
        if op == 'browser-fill':
            return self.browser_fill(packet['field'], packet['ref'])
        if op == 'login':
            return self.authenticate(packet['actor'], packet['username'], packet.get('password'))
        if op == 'start':
            return self.start()
        if op == 'state':
            return {k: v for k, v in self.state.items() if k != 'events'}
        if op == 'preflight':
            return self.preflight()
        if op == 'setup':
            return self.setup()
        if op == 'draft':
            return self.draft(packet['stage'])
        if op == 'save-draft':
            staged = self.drafts[packet['stage']]
            return self.call('admin', f"/sys/roles/{staged['roleId']}/navigation-grants", staged['command'], 'PUT')
        if op == 'bind-data':
            require(self.state['dataId'] is None and re.fullmatch(r'[1-9][0-9]*', packet['id']), 'Bind only the newly created row')
            receipt = packet['receipt']
            require(receipt['affectedIds'] == [packet['id']] and receipt['resultRevision'] == '1', 'Original single-row create receipt required')
            require(not self.state['cleanupOnly'] and self.now() < self.instant(self.state['cleanupDeadline']), 'Only live run may bind browser data')
            observed = self.checked('tester', '/demo/export-usage/commands/create/' + receipt['commandId'] + '/result')
            require(observed['commandId'] == receipt['commandId'] and observed['verb'] == 'create'
                    and observed['status'] == 'APPLIED' and observed['mutation'] == receipt, 'Current owned server result must confirm browser receipt')
            row = self.checked('admin', '/demo/export-usage/' + packet['id'])
            require(row['definition']['productCode'] == CODE and self.state['run'] in row['definition']['productName'], 'Row does not belong to this exact run')
            self.state['dataId'], self.state['createReceipt'] = packet['id'], receipt
            self.state['browserCreatePending'] = False
            self.event('browser-create-reconciled', dataId=packet['id'], commandId=receipt['commandId'])
            return {'dataId': self.state['dataId']}
        if op == 'call':
            body = packet.get('body')
            if packet['path'] == '/platform/user-provisions':
                body = dict(body, initialPassword=self.password)
            return self.call(packet['actor'], packet['path'], body, packet.get('method'))
        raise ValueError('Unsupported console operation')


def main():
    console = Console()
    print(json.dumps({'ready': True, 'writesEnabled': False}), flush=True)
    try:
        for line in sys.stdin:
            try:
                packet = json.loads(line)
                answer = console.dispatch(packet)
                print(json.dumps(answer, ensure_ascii=False), flush=True)
            except Exception as error:
                # Never print transport exception text, CLI stdout, credentials or cookies.
                print(json.dumps({'errorType': type(error).__name__, 'message': str(error) if isinstance(error, ValueError)
                                  else 'Request failed; reconcile exact command before retry'}), flush=True)
    finally:
        if console.state['started'] and not console.state.get('httpCleanupComplete'):
            try:
                print(json.dumps(console.cleanup(), ensure_ascii=False), flush=True)
            except Exception:
                console.event('cleanup-incomplete', unresolved=bool(console.state.get('unresolvedWrite')))
                print(json.dumps({'httpCleanupComplete': False, 'awaitingIndependentDbReceipt': True, 'recovery': 'Restore this exact journal in cleanup-only mode; inspect unresolved write before proceeding'}), flush=True)


if __name__ == '__main__':
    main()
