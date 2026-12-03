#!/usr/bin/env python3
"""Opt-in, normal-HTTP carrier edit/read/revocation acceptance; never run on import.

Default invocation validates the finite configuration without network or writes.
Execution requires --execute after the operator's explicit scope confirmation.
Credentials are read from environment and never written to evidence. Optional
TEST_PASSWORD lets the operator use the same dedicated subject in the real UI;
otherwise a password is generated only in memory and HTTP-only mode is required.

Required environment: ACCEPTANCE_USERNAME, ACCEPTANCE_PASSWORD,
REVIEWER_USERNAME, REVIEWER_PASSWORD. TEST_USERNAME is optional and must use the
rbac3_enforce_user_ prefix. --pause-ui keeps this process and its original tester
Cookie alive; type CONTINUE at each pause or ABORT to enter formal cleanup.
"""
import argparse
import copy
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import sys
import uuid
from urllib.parse import urlencode

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / 'authorization-product-review-20261105'))
from http_session import Session

EDIT = 'access:ui-action:edit'
VIEW = 'access:ui-action:view'
SUPPORT = {'access:ui-action:list', 'access:menu:read', 'access:api-endpoint:list'}
TOKENS = {'$A_ID', '$B_ID', '$PARENT_MENU_ID'}
FIELDS = ('name', 'title', 'actionKey', 'pagePath', 'presentationKind',
          'parentMenuId', 'parentUiActionId', 'sort', 'enabled')


def require(value, message):
    if not value:
        raise RuntimeError(message)


def identifier(value):
    require(str(value).isdigit() and int(value) > 0, 'Positive identifier required')
    return int(value)


def actor_id(session):
    return identifier(session.actor.get('userId', session.actor.get('id')))


def command_id():
    return str(uuid.uuid4())


def config_from(path):
    raw = json.loads(Path(path).read_text())
    require(set(raw) == {'parentMenuId', 'pagePath', 'editEntryKey', 'supportGrants'},
            'Config requires exactly parentMenuId, pagePath, editEntryKey, supportGrants')
    raw['parentMenuId'] = identifier(raw['parentMenuId'])
    require(raw['pagePath'].startswith('/') and '?' not in raw['pagePath'], 'Exact owner page path required')
    require(re.fullmatch(r'UI_ACTION:[1-9][0-9]*', raw['editEntryKey']) is not None, 'Edit entry namespace required')
    grants = raw['supportGrants']
    require(isinstance(grants, list) and 1 <= len(grants) <= len(SUPPORT), 'Finite explicit support grants required')
    require(len({g.get('action') for g in grants}) == len(grants), 'Duplicate support action')
    for grant in grants:
        require(set(grant) == {'action', 'resourceIds'} and grant['action'] in SUPPORT,
                'Only verified read-only prerequisite actions may be configured')
        ids = grant['resourceIds']
        require(isinstance(ids, list) and 1 <= len(ids) <= 20 and len(set(ids)) == len(ids),
                'Distinct bounded support object IDs required; unrestricted grants are not supported')
        require(all(isinstance(v, str) and (v in TOKENS or re.fullmatch(r'[1-9][0-9]*', v)) for v in ids),
                'Support ranges accept explicit IDs or documented target tokens only')
    ui_list = next((g for g in grants if g['action'] == 'access:ui-action:list'), None)
    require(ui_list is not None and {'$A_ID', '$B_ID'} <= set(ui_list['resourceIds']),
            'The inventory range must include both dedicated objects for visible object-boundary testing')
    return raw


def definition(row):
    result = {field: row.get(field) for field in FIELDS}
    result['parentMenuId'] = identifier(result['parentMenuId'])
    if result['parentUiActionId'] is not None:
        result['parentUiActionId'] = identifier(result['parentUiActionId'])
    result['sort'] = int(result['sort'])
    require(isinstance(result['enabled'], bool), 'Carrier enabled flag must be a boolean')
    return result


def predicate(ids):
    conditions = [{'kind': 'equal', 'attribute': {'namespace': 'RESOURCE', 'name': 'id'},
                   'expected': {'kind': 'text', 'value': str(identifier(value))}} for value in ids]
    return conditions[0] if len(conditions) == 1 else {'kind': 'any', 'conditions': conditions}


class Acceptance:
    def __init__(self, config, pause_ui):
        self.config, self.pause_ui = config, pause_ui
        self.run = dt.datetime.now(dt.timezone.utc).strftime('%Y%m%d%H%M%S') + '_' + secrets.token_hex(3)
        self.role_code = 'ROLE_RBAC3_CARRIER_' + self.run.upper()
        self.role_name = 'RBAC3 carrier ' + self.run
        self.username = os.environ.get('TEST_USERNAME', 'rbac3_enforce_user_' + self.run)
        require(re.fullmatch(r'rbac3_enforce_user_[a-zA-Z0-9_]{6,40}', self.username) is not None,
                'Only a fresh dedicated test username is accepted')
        self.user_code = 'rbac3-carrier-' + self.run.lower().replace('_', '-')
        self.names = {tag: 'rbac3-carrier-' + self.run.lower().replace('_', '-') + '-' + tag.lower()
                      for tag in ('A', 'B')}
        self.role = self.user = None
        self.targets, self.target_definitions, self.pending = {}, {}, []
        self.events, self.cleanup_errors, self.unknown = [], [], []
        self.inflight = None
        self.mutations_started = False
        self.admin = self.reviewer = self.tester = None
        self.permission_ids, self.navigation_keys = {}, []
        self.journal = HERE / ('restricted-carrier-' + self.run + '-journal.json')
        self.persist()

    def persist(self):
        # Allowlist only. Never serialize request/response objects, Session state,
        # cookie headers, passwords, or exception messages.
        record = {'run': self.run, 'mutationsStarted': self.mutations_started,
                  'roleId': self.role, 'roleCode': self.role_code,
                  'userId': self.user, 'username': self.username, 'targetIds': self.targets,
                  'targetNames': self.names, 'pendingRequests': self.pending,
                  'inflight': self.inflight, 'unknownOutcomes': self.unknown,
                  'cleanupErrors': self.cleanup_errors, 'events': self.events}
        temporary = self.journal.with_suffix('.tmp')
        temporary.write_text(json.dumps(record, ensure_ascii=False, indent=2) + '\n')
        temporary.replace(self.journal)

    def event(self, name, **safe):
        self.events.append({'event': name, **safe})
        self.persist()

    def call(self, session, path, body=None, method=None):
        verb = method or ('POST' if body is not None else 'GET')
        meta = {'path': path, 'method': verb,
                'commandId': body.get('commandId') if isinstance(body, dict) else None}
        self.inflight = meta
        self.persist()
        try:
            status, result = session.call(path, body, method)
        except Exception:
            if verb != 'GET':
                self.unknown.append(meta)
            self.inflight = None
            self.persist()
            raise
        self.inflight = None
        self.event('http', **meta, status=status,
                   reason=result.get('reason') if isinstance(result, dict) else None)
        return status, result

    def check(self, session, path, body=None, method=None, expected=200):
        status, result = self.call(session, path, body, method)
        require(status == expected, 'Unexpected HTTP status for ' + path + ': ' + str(status))
        return result

    def rows(self, result):
        if isinstance(result, list):
            return result
        require(isinstance(result, dict) and isinstance(result.get('content'), list), 'Bounded list response required')
        rows = result['content']
        require(int(result.get('totalElements', len(rows))) <= len(rows), 'Reconciliation result exceeded one page')
        return rows

    def authenticate(self):
        keys = ('ACCEPTANCE_USERNAME', 'ACCEPTANCE_PASSWORD', 'REVIEWER_USERNAME', 'REVIEWER_PASSWORD')
        require(all(os.environ.get(key) for key in keys), 'Admin/reviewer credentials must be injected in environment')
        require(not self.pause_ui or os.environ.get('TEST_PASSWORD'),
                '--pause-ui requires TEST_PASSWORD from environment; the script will never disclose a generated password')
        self.admin = Session(os.environ[keys[0]], os.environ[keys[1]])
        self.reviewer = Session(os.environ[keys[2]], os.environ[keys[3]])
        require(actor_id(self.admin) == 1481 and actor_id(self.reviewer) == 3289, 'Exact independent governance actors required')

    def preflight(self):
        # Obtain only exact permission definitions. No source activation is inferred.
        for action in [EDIT, VIEW] + [g['action'] for g in self.config['supportGrants']]:
            options = self.check(self.admin, '/sys/permissions/options?' + urlencode({'keyword': action, 'limit': 50}))
            matches = [p for p in options if p.get('permissionCode') == action]
            require(len(matches) == 1, 'Exactly one current permission definition is required: ' + action)
            self.permission_ids[action] = str(identifier(matches[0]['id']))
        # Confirm a new username instead of ever reusing an existing account.
        users = self.rows(self.check(self.admin, '/platform/users?' + urlencode({'keyword': self.username, 'size': 100})))
        require(not any(row.get('username') == self.username for row in users), 'Dedicated username already exists')
        roles = self.rows(self.check(self.admin, '/sys/roles?' + urlencode({'code': self.role_code, 'size': 100})))
        require(not any(row.get('code') == self.role_code for row in roles), 'Dedicated role code already exists')
        for name in self.names.values():
            require(not self.check(self.admin, '/sys/ui-actions?' + urlencode({'name': name, 'limit': 10})),
                    'Dedicated target name already exists')

    def role_definition(self, enabled=True):
        return {'name': self.role_name, 'code': self.role_code,
                'description': 'Dedicated carrier acceptance' if enabled else 'Acceptance complete; grants cleared; audit history retained',
                'builtin': False, 'enabled': enabled, 'riskLevel': 'LOW', 'approvalMode': 'ONE_STEP'}

    def nav(self):
        return self.check(self.admin, f'/sys/roles/{self.role}/navigation-grants')

    def grant_addition(self, action, ids):
        permission = self.permission_ids[action]
        source = self.check(self.admin, f'/sys/roles/{self.role}/permission-grants/{permission}')
        return {'permissionId': permission, 'expectedRevision': source['revision'],
                'conditionDocument': json.dumps(predicate(ids), separators=(',', ':'))}

    def navchange(self, additions=(), remove=(), add_keys=(), remove_keys=()):
        snap = self.nav()
        payload = {'commandId': command_id(), 'expectedRevision': snap['revision'],
                   'catalogRevision': snap['catalogRevision'], 'expectedBusinessRevision': snap['businessRevision'],
                   'addKeys': list(add_keys), 'removeKeys': list(remove_keys),
                   'businessConditions': list(additions), 'removeBusinessPermissionIds': list(remove),
                   'explicitBusinessPermissionIds': [a['permissionId'] for a in additions], 'sharedScopes': []}
        return self.check(self.admin, f'/sys/roles/{self.role}/navigation-grants', payload, 'PUT')

    def reviewed(self, session, path, body):
        status, result = self.call(session, path, body)
        if status == 409 and isinstance(result, dict) and isinstance(result.get('roleAssignmentReview'), dict):
            report = result['roleAssignmentReview']
            require(report.get('canConfirm') is True and str(report.get('targetUserId')) == str(self.user)
                    and {str(v) for v in report.get('roleIds', [])} == {str(self.role)}, 'Review target/scope mismatch')
            allowed = set(self.permission_ids)
            require(report.get('entries') and all(
                item.get('status') in ('AVAILABLE', 'CONDITIONAL') and str(item.get('targetUserId')) == str(self.user)
                and str(item.get('roleId')) == str(self.role) and item.get('action') in allowed
                for item in report['entries']), 'Activation report includes unavailable or unexpected actions')
            self.event('finite-activation-review-checked', targetUserId=self.user, roleId=self.role,
                       actions=sorted({item['action'] for item in report['entries']}))
            status, result = self.call(session, path, dict(body, activationReviewDigest=report['digest']))
        require(status == 200, 'Formal assignment operation did not succeed: ' + str(status))
        return result

    def assignment(self, action):
        requests = self.reviewed(self.admin, '/platform/role-assignment-requests', {
            'targetUserId': self.user, 'roleIds': [self.role], 'actionType': action,
            'reason': 'Dedicated carrier edit acceptance; clean up exact test subject and role'})
        require(isinstance(requests, list) and len(requests) == 1, 'One formal assignment request required')
        request = identifier(requests[0]['id'])
        self.pending.append(request)
        self.persist()
        result = self.reviewed(self.reviewer, f'/platform/role-assignment-requests/{request}/approve',
                               {'comment': 'Dedicated carrier acceptance only; independent approval'})
        require(result.get('status') == 'APPLIED', 'Approval was not applied')
        self.pending.remove(request)
        self.event('assignment', action=action, requestId=request, status='APPLIED')

    def pause(self, stage):
        if not self.pause_ui:
            return
        self.event('ui-pause', stage=stage)
        print(json.dumps({'stage': stage, 'username': self.username, 'userId': self.user,
                          'roleId': self.role, 'targetIds': self.targets,
                          'pagePath': self.config['pagePath'], 'journal': str(self.journal)}), flush=True)
        require(input('Complete the authorized UI checks; type CONTINUE, or ABORT for cleanup: ').strip() == 'CONTINUE',
                'UI stage aborted; entering cleanup')
        self.event('ui-continued', stage=stage)

    def setup(self):
        self.mutations_started = True
        self.persist()
        self.role = identifier(self.check(self.admin, '/sys/roles', self.role_definition(), expected=201)['id'])
        self.persist()
        snap = self.nav()
        require(not snap['selectedKeys'] and not snap['businessPermissionIds'], 'New role is not empty')
        nodes = {node['key']: node for node in snap['nodes']}
        node = nodes.get(self.config['editEntryKey'])
        require(node is not None and node['actionKey'] == 'ui-action-edit', 'Current editor entry mismatch')
        seen = set()
        while node:
            require(node['key'] not in seen and node['enabled'] and not node['businessIssue'], 'Invalid navigation parent chain')
            seen.add(node['key'])
            parent = node.get('parentKey')
            require(parent is None or parent in nodes, 'Missing navigation parent')
            node = nodes.get(parent)
        self.navigation_keys = sorted(seen)
        supported = {self.permission_ids[EDIT]} | {self.permission_ids[g['action']] for g in self.config['supportGrants']}
        for key in self.navigation_keys:
            node = nodes[key]
            if node['kind'] == 'DIRECTORY' or node.get('accountBaseline'):
                continue
            groups = {}
            for requirement in node['requirements']:
                groups.setdefault(requirement['group'], []).append(requirement)
            require(any(all(not r['negated'] and str(r['permissionId']) in supported for r in group)
                        for group in groups.values()), 'Finite configured prerequisites do not complete ' + key)
        for tag in ('A', 'B'):
            body = {'name': self.names[tag], 'title': '专用编辑验收 ' + tag,
                    'actionKey': self.names[tag], 'pagePath': self.config['pagePath'], 'presentationKind': 'UI_ACTION',
                    'parentMenuId': self.config['parentMenuId'], 'parentUiActionId': None, 'sort': 9999, 'enabled': True}
            self.targets[tag] = identifier(self.check(self.admin, '/sys/ui-actions', body)['id'])
            self.target_definitions[tag] = body
            self.persist()
        replacements = {'$A_ID': str(self.targets['A']), '$B_ID': str(self.targets['B']),
                        '$PARENT_MENU_ID': str(self.config['parentMenuId'])}
        additions = [self.grant_addition(EDIT, [self.targets['A']])]
        for grant in self.config['supportGrants']:
            additions.append(self.grant_addition(grant['action'], [replacements.get(v, v) for v in grant['resourceIds']]))
        self.event('baseline-prepared', roleId=self.role, targetIds=dict(self.targets),
                   permissionIds=dict(self.permission_ids), navigationKeys=self.navigation_keys,
                   sourceConditions=[{'permissionId': item['permissionId'],
                                      'condition': json.loads(item['conditionDocument'])} for item in additions])
        print(json.dumps({'stage': 'baseline-prepared', 'roleId': self.role,
                          'targetIds': self.targets, 'navigationKeys': self.navigation_keys,
                          'journal': str(self.journal)}), flush=True)
        self.navchange(additions, add_keys=self.navigation_keys)
        current = self.nav()
        require(set(map(str, current['businessPermissionIds'])) == supported, 'Unexpected source added to dedicated role')
        require(set(current['selectedKeys']) == set(self.navigation_keys), 'Unexpected navigation added to dedicated role')
        require(self.permission_ids[VIEW] not in set(map(str, current['businessPermissionIds'])), 'Phase one must not contain independent view')
        view_source = self.check(self.admin, f'/sys/roles/{self.role}/permission-grants/{self.permission_ids[VIEW]}')
        require(view_source['revision'] == 'ABSENT', 'Independent view already has a source')
        password = os.environ.get('TEST_PASSWORD') or secrets.token_urlsafe(32)
        result = self.check(self.admin, '/platform/user-provisions', {
            'commandId': command_id(), 'username': self.username, 'userCode': self.user_code,
            'profile': {'displayName': '专用载体授权验收', 'email': None, 'phone': None},
            'initialPassword': password}, expected=201)
        self.user = identifier(result['userId'])
        self.persist()
        self.assignment('GRANT')
        self.tester = Session(self.username, password)
        password = None
        require(actor_id(self.tester) == self.user, 'Wrong dedicated test actor')
        assigned = self.rows(self.check(self.admin, f'/platform/users/{self.user}/roles'))
        require({str(row.get('roleId', row.get('id'))) for row in assigned} == {str(self.role)},
                'Dedicated user has unexpected role assignments')

    def verify(self):
        a, b = self.targets['A'], self.targets['B']
        self.check(self.tester, f'/sys/ui-actions/{a}', expected=403)
        self.check(self.tester, f'/sys/ui-actions/{a}/edit')
        self.check(self.tester, f'/sys/ui-actions/{b}/edit', expected=403)
        self.event('edit-only-boundary', independentView=403, inRangeEditRead=200, outOfRangeEditRead=403)
        self.pause('edit-only-before-save')
        before = self.check(self.tester, f'/sys/ui-actions/{a}/edit')
        changed = dict(definition(before), title='专用编辑验收已保存 A')
        self.check(self.tester, f'/sys/ui-actions/{a}', changed, 'PUT', expected=204)
        require(definition(self.check(self.tester, f'/sys/ui-actions/{a}/edit')) == changed,
                'In-range edit saved definition did not read back')
        before_b = self.check(self.admin, f'/sys/ui-actions/{b}')
        self.check(self.tester, f'/sys/ui-actions/{b}', dict(definition(before_b), title='禁止保存 B'), 'PUT', expected=403)
        require(definition(self.check(self.admin, f'/sys/ui-actions/{b}')) == definition(before_b),
                'Rejected out-of-range mutation changed B')
        self.check(self.tester, f'/sys/ui-actions/{a}', expected=403)
        self.event('in-range-save-and-out-of-range-rollback', inRangeSave=204, outOfRangeSave=403)
        # Add independent viewing only after the edit-only proof has completed.
        self.navchange([self.grant_addition(VIEW, [a])])
        self.check(self.tester, f'/sys/ui-actions/{a}')
        self.check(self.tester, f'/sys/ui-actions/{b}', expected=403)
        held = dict(changed, title='撤权后禁止保存 A')
        old_session = self.tester
        self.navchange(remove=[self.permission_ids[EDIT]], remove_keys=[self.config['editEntryKey']])
        require(old_session is self.tester, 'Tester session was replaced during revocation proof')
        self.check(self.tester, '/sys/users/current')
        self.check(self.tester, f'/sys/ui-actions/{a}/edit', expected=403)
        self.check(self.tester, f'/sys/ui-actions/{a}', held, 'PUT', expected=403)
        current = self.check(self.tester, f'/sys/ui-actions/{a}')
        require(definition(current) == changed, 'Rejected old-session save changed A')
        self.check(self.tester, f'/sys/ui-actions/{b}', expected=403)
        self.event('old-session-revocation', authenticatedCurrent=200, editRead=403,
                   editSave=403, independentView=200, outOfRangeView=403)
        self.pause('after-edit-revocation-independent-view-preserved')

    def cleanup_step(self, name, action):
        try:
            action()
        except Exception as error:
            self.cleanup_errors.append({'step': name, 'errorType': type(error).__name__})
            self.persist()

    def reconcile(self):
        # Lost create responses must not silently orphan test data. Resolve only
        # exact unique names created by this run and verify before adopting IDs.
        if not self.role:
            rows = self.rows(self.check(self.admin, '/sys/roles?' + urlencode({'code': self.role_code, 'size': 100})))
            exact = [r for r in rows if r.get('code') == self.role_code]
            require(len(exact) <= 1, 'Ambiguous dedicated role reconciliation')
            if exact:
                self.role = identifier(exact[0]['id'])
        if not self.user:
            rows = self.rows(self.check(self.admin, '/platform/users?' + urlencode({'keyword': self.username, 'size': 100})))
            exact = [r for r in rows if r.get('username') == self.username]
            require(len(exact) <= 1, 'Ambiguous dedicated user reconciliation')
            if exact:
                self.user = identifier(exact[0].get('userId', exact[0].get('id')))
        for tag, name in self.names.items():
            if tag not in self.targets:
                rows = self.check(self.admin, '/sys/ui-actions?' + urlencode({'name': name, 'limit': 10}))
                exact = [r for r in rows if r.get('name') == name]
                require(len(exact) <= 1, 'Ambiguous dedicated target reconciliation')
                if exact:
                    self.targets[tag] = identifier(exact[0]['id'])
        self.persist()

    def cancel_pending(self):
        if not self.role or not self.user:
            return
        requests = self.rows(self.check(self.admin, f'/platform/role-assignment-requests?targetUserId={self.user}&size=100'))
        for request in requests:
            if str(request.get('roleId')) == str(self.role) and request.get('status') == 'PENDING':
                self.check(self.admin, f"/platform/role-assignment-requests/{identifier(request['id'])}/cancel", {}, expected=204)
        self.pending = []
        self.persist()

    def revoke_assignment(self):
        if not self.user or not self.role:
            return
        rows = self.rows(self.check(self.admin, f'/platform/users/{self.user}/roles'))
        if any(str(r.get('roleId', r.get('id'))) == str(self.role) for r in rows):
            self.assignment('REVOKE')
        rows = self.rows(self.check(self.admin, f'/platform/users/{self.user}/roles'))
        require(not any(str(r.get('roleId', r.get('id'))) == str(self.role) for r in rows), 'Assignment cleanup incomplete')

    def retire_role(self):
        if not self.role:
            return
        role = self.check(self.admin, f'/sys/roles/{self.role}')
        require(role.get('code') == self.role_code and not role.get('builtin'), 'Refusing to change a non-test role')
        snap = self.nav()
        if snap['businessPermissionIds'] or snap['selectedKeys']:
            self.navchange(remove=snap['businessPermissionIds'], remove_keys=snap['selectedKeys'])
        snap = self.nav()
        require(not snap['businessPermissionIds'] and not snap['selectedKeys'], 'Role authorization cleanup incomplete')
        # Formal assignments/approvals retain immutable references: retire, do
        # not force-delete or rewrite history in order to claim zero table rows.
        self.check(self.admin, f'/sys/roles/{self.role}', self.role_definition(False), 'PUT', expected=204)
        require(self.check(self.admin, f'/sys/roles/{self.role}')['enabled'] is False, 'Test role did not retire')
        self.event('role-retired', roleId=self.role, authorizationCleared=True, historyRetained=True)

    def delete_user(self):
        if not self.user:
            return
        identity = self.check(self.admin, f'/platform/identities/{self.user}')
        require(identity['definition']['username'] == self.username and not identity['builtin'], 'Refusing to delete a non-test identity')
        if not identity['deleted']:
            result = self.check(self.admin, f'/platform/identities/{self.user}/deletion',
                                {'commandId': command_id(), 'expectedRevision': identity['revision']})
            require(result['deleted'] is True, 'Test identity was not soft-deleted')
        if self.tester:
            self.check(self.tester, '/sys/users/current', expected=401)
        self.event('test-identity-soft-deleted', userId=self.user)

    def delete_target(self, tag, target):
        current = self.check(self.admin, f'/sys/ui-actions/{target}')
        require(current['name'] == self.names[tag] and identifier(current['parentMenuId']) == self.config['parentMenuId'],
                'Refusing to delete a non-test carrier')
        self.check(self.admin, f'/sys/ui-actions/{target}', method='DELETE', expected=204)
        require(not self.check(self.admin, '/sys/ui-actions?' + urlencode({'name': self.names[tag], 'limit': 10})),
                'Test carrier remains after deletion')
        self.event('test-carrier-deleted', tag=tag, targetId=target)

    def cleanup(self):
        if not self.admin or not self.mutations_started:
            return
        self.cleanup_step('reconcile-known-unique-test-assets', self.reconcile)
        self.cleanup_step('cancel-pending', self.cancel_pending)
        self.cleanup_step('formal-independent-revoke', self.revoke_assignment)
        self.cleanup_step('clear-and-retire-test-role', self.retire_role)
        self.cleanup_step('soft-delete-test-user', self.delete_user)
        for tag, target in list(self.targets.items()):
            self.cleanup_step('delete-target-' + tag, lambda tag=tag, target=target: self.delete_target(tag, target))
        # Transport failures are never silently converted to success. This may
        # require an additional bounded read reconciliation by the operator.
        self.event('cleanup', status='needs-review' if self.cleanup_errors or self.unknown else 'complete',
                   auditAndApprovalHistoryRetained=True)

    def run_acceptance(self):
        failure = None
        try:
            self.authenticate()
            self.preflight()
            self.setup()
            self.verify()
            self.event('acceptance', status='passed')
        except (Exception, KeyboardInterrupt) as error:
            failure = type(error).__name__
            self.event('acceptance', status='failed', errorType=failure)
        finally:
            self.cleanup()
        print(json.dumps({'journal': str(self.journal), 'acceptancePassed': failure is None,
                          'cleanupComplete': not self.cleanup_errors and not self.unknown}), flush=True)
        return 1 if failure or self.cleanup_errors or self.unknown else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', required=True, help='Reviewed finite prerequisite JSON; no credentials')
    parser.add_argument('--execute', action='store_true', help='Perform explicitly authorized writes and finally compensate')
    parser.add_argument('--pause-ui', action='store_true', help='Pause via stdin with original tester session retained')
    args = parser.parse_args()
    config = config_from(args.config)
    if not args.execute:
        print(json.dumps({'mode': 'prepare-only', 'networkCalls': 0, 'businessWrites': 0,
                          'configSha256': hashlib.sha256(json.dumps(config, sort_keys=True).encode()).hexdigest(),
                          'supportActions': [g['action'] for g in config['supportGrants']]}, indent=2))
        return 0
    return Acceptance(config, args.pause_ui).run_acceptance()


if __name__ == '__main__':
    raise SystemExit(main())
