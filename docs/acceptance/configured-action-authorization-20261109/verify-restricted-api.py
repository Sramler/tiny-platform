#!/usr/bin/env python3
"""Explicitly approved API 11 title-only acceptance; API 13 is a rejection control.

No network by default. --execute uses the normal lifecycle from the completed UI
acceptance; credentials stay in environment/process memory. --pause-ui keeps
the same tester Cookie and requires TEST_PASSWORD for the separate real browser.
No API is created/deleted and no binding, permission, route or method is changed.
"""
import argparse
import importlib.util
import json
import os
from pathlib import Path
from urllib.parse import urlencode

HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('restricted_api_lifecycle', HERE / 'verify-restricted-carrier.py')
shared = importlib.util.module_from_spec(spec)
spec.loader.exec_module(shared)
shared.EDIT, shared.VIEW = 'access:api-endpoint:edit', 'access:api-endpoint:view'
require, identifier, Session = shared.require, shared.identifier, shared.Session
FIELDS = ('name', 'title', 'uri', 'method', 'enabled')
EXPECTED = {shared.EDIT: '20733', shared.VIEW: '20721',
            'access:api-endpoint:list': '20715', 'access:ui-action:list': '20673'}
CONFIG = {'parentMenuId': 9422, 'pagePath': '/system/resource/api-endpoints',
          'editEntryKey': 'UI_ACTION:9659', 'supportGrants': [
              {'action': 'access:api-endpoint:list', 'resourceIds': ['11', '13']},
              {'action': 'access:ui-action:list', 'resourceIds': ['9659']}]}


def definition(row):
    result = {key: row[key] for key in FIELDS}
    require(isinstance(result['enabled'], bool), 'Explicit boolean API enabled required')
    return result


class ApiAcceptance(shared.Acceptance):
    def __init__(self, pause_ui):
        super().__init__(CONFIG, pause_ui)
        # Use a separate journal namespace; do not overwrite completed UI evidence.
        empty_journal = self.journal
        self.journal = HERE / ('restricted-api-' + self.run + '-journal.json')
        self.targets, self.baselines = {'A': 11, 'B': 13}, {}
        self.persist()
        empty_journal.unlink()

    def preflight(self):
        for action, expected in EXPECTED.items():
            rows = self.check(self.admin, '/sys/permissions/options?' + urlencode({'keyword': action, 'limit': 50}))
            exact = [r for r in rows if r.get('permissionCode') == action]
            require(len(exact) == 1 and str(exact[0]['id']) == expected, 'Approved permission mapping changed')
            self.permission_ids[action] = expected
        users = self.rows(self.check(self.admin, '/platform/users?' + urlencode({'keyword': self.username, 'size': 100})))
        require(not any(r.get('username') == self.username for r in users), 'Dedicated username already exists')
        roles = self.rows(self.check(self.admin, '/sys/roles?' + urlencode({'code': self.role_code, 'size': 100})))
        require(not any(r.get('code') == self.role_code for r in roles), 'Dedicated role already exists')
        for tag, target in self.targets.items():
            self.baselines[tag] = definition(self.check(self.admin, f'/sys/api-endpoints/{target}'))
        # Full safe definitions are durable before the first write (including role creation).
        self.event('api-baseline-before-any-write', targetIds=dict(self.targets), definitions=self.baselines)

    def setup(self):
        require(set(self.baselines) == {'A', 'B'}, 'Complete persisted API baselines required')
        self.mutations_started = True
        self.persist()
        self.role = identifier(self.check(self.admin, '/sys/roles', self.role_definition(), expected=201)['id'])
        self.persist()
        snap = self.nav()
        require(not snap['selectedKeys'] and not snap['businessPermissionIds'], 'New role is not empty')
        nodes = {n['key']: n for n in snap['nodes']}
        self.navigation_keys = ['MENU:312', 'MENU:318', 'MENU:9422', 'UI_ACTION:9659']
        prior = None
        for key in self.navigation_keys:
            n = nodes.get(key)
            require(n and n.get('parentKey') == prior and n['enabled'] and not n['businessIssue'], 'Approved navigation chain changed')
            prior = key
        require(nodes['UI_ACTION:9659']['actionKey'] == 'api-endpoint-edit', 'Approved edit entry changed')
        additions = [self.grant_addition(shared.EDIT, [11]),
                     self.grant_addition('access:api-endpoint:list', [11, 13]),
                     self.grant_addition('access:ui-action:list', [9659])]
        self.event('baseline-prepared', roleId=self.role, targetIds=dict(self.targets),
                   permissionIds=dict(self.permission_ids), navigationKeys=self.navigation_keys,
                   sourceConditions=[{'permissionId': a['permissionId'], 'condition': json.loads(a['conditionDocument'])} for a in additions])
        self.navchange(additions, add_keys=self.navigation_keys)
        snap = self.nav()
        require(set(map(str, snap['businessPermissionIds'])) == {'20733', '20715', '20673'}, 'Unexpected test source')
        require(set(snap['selectedKeys']) == set(self.navigation_keys), 'Unexpected test navigation')
        source = self.check(self.admin, f'/sys/roles/{self.role}/permission-grants/20721')
        require(source['revision'] == 'ABSENT', 'Independent view must be absent in phase one')
        password = os.environ.get('TEST_PASSWORD') or shared.secrets.token_urlsafe(32)
        created = self.check(self.admin, '/platform/user-provisions', {
            'commandId': shared.command_id(), 'username': self.username, 'userCode': self.user_code,
            'profile': {'displayName': '专用接口授权验收', 'email': None, 'phone': None},
            'initialPassword': password}, expected=201)
        self.user = identifier(created['userId'])
        self.persist()
        self.assignment('GRANT')
        self.tester = Session(self.username, password)
        password = None
        require(shared.actor_id(self.tester) == self.user, 'Unexpected tester identity')
        roles = self.rows(self.check(self.admin, f'/platform/users/{self.user}/roles'))
        require({str(r.get('roleId', r.get('id'))) for r in roles} == {str(self.role)}, 'Unexpected test roles')

    def verify(self):
        root = '/sys/api-endpoints/'
        self.check(self.tester, root + '11', expected=403)
        self.check(self.tester, root + '11/edit')
        self.check(self.tester, root + '13/edit', expected=403)
        self.event('api-edit-only-boundary', independentView=403, inRangeEditRead=200, outOfRangeEditRead=403)
        self.pause('api-edit-only-before-title-save')
        before = definition(self.check(self.tester, root + '11/edit'))
        require({k: before[k] for k in FIELDS if k != 'title'} == {k: self.baselines['A'][k] for k in FIELDS if k != 'title'}, 'API11 non-title definition drifted')
        changed = dict(before, title='专用接口授权验收 ' + self.run)
        self.check(self.tester, root + '11', changed, 'PUT', expected=204)
        require(definition(self.check(self.tester, root + '11/edit')) == changed, 'API11 save readback mismatch')
        self.check(self.tester, root + '13', dict(self.baselines['B'], title='越界请求不得保存'), 'PUT', expected=403)
        require(definition(self.check(self.admin, root + '13')) == self.baselines['B'], 'API13 changed after rejection')
        self.check(self.tester, root + '11', expected=403)
        self.event('api-title-save-and-rejection', inRangeSave=204, outOfRangeSave=403, independentViewStill=403)
        self.navchange([self.grant_addition(shared.VIEW, [11])])
        require(definition(self.check(self.tester, root + '11')) == changed, 'Independent view failed')
        self.check(self.tester, root + '13', expected=403)
        session = self.tester
        self.navchange(remove=['20733'], remove_keys=['UI_ACTION:9659'])
        require(session is self.tester, 'Old tester Cookie was replaced')
        self.check(self.tester, '/sys/users/current')
        self.check(self.tester, root + '11/edit', expected=403)
        self.check(self.tester, root + '11', dict(changed, title='撤权后不得保存'), 'PUT', expected=403)
        require(definition(self.check(self.tester, root + '11')) == changed, 'Revoked save changed API11')
        self.check(self.tester, root + '13', expected=403)
        self.event('api-old-session-revocation', authenticatedCurrent=200, editRead=403, editSave=403, independentView=200, outOfRangeView=403)
        self.pause('api-after-revocation-independent-view-preserved')

    def reconcile(self):
        # Existing APIs are never discovered by name, adopted, or deleted.
        for kind, path, query, key, value in (
                ('role', '/sys/roles', 'code', 'code', self.role_code),
                ('user', '/platform/users', 'keyword', 'username', self.username)):
            if getattr(self, kind):
                continue
            rows = self.rows(self.check(self.admin, path + '?' + urlencode({query: value, 'size': 100})))
            exact = [r for r in rows if r.get(key) == value]
            require(len(exact) <= 1, 'Ambiguous dedicated asset reconciliation')
            if exact:
                setattr(self, kind, identifier(exact[0].get('userId', exact[0].get('id'))))
        self.persist()

    def delete_target(self, tag, target):
        require((tag, target) in (('A', 11), ('B', 13)), 'Unexpected existing API target')
        baseline = self.baselines[tag]
        current = definition(self.check(self.admin, f'/sys/api-endpoints/{target}'))
        if tag == 'B':
            require(current == baseline, 'API13 changed; no restoration is authorized for this control')
        elif current != baseline:
            require({k: current[k] for k in FIELDS if k != 'title'} == {k: baseline[k] for k in FIELDS if k != 'title'}, 'API11 non-title drift: refuse to overwrite unrelated changes')
            self.check(self.admin, '/sys/api-endpoints/11', dict(current, title=baseline['title']), 'PUT', expected=204)
        require(definition(self.check(self.admin, f'/sys/api-endpoints/{target}')) == baseline, 'API full-definition restoration check failed')
        self.event('existing-api-restored' if tag == 'A' else 'control-api-unchanged', targetId=target, allDefinitionFieldsMatch=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--execute', action='store_true')
    parser.add_argument('--pause-ui', action='store_true')
    args = parser.parse_args()
    if not args.execute:
        print(json.dumps({'mode': 'prepare-only', 'networkCalls': 0, 'businessWrites': 0,
                          'targets': {'titleOnly': 11, 'rejectOnly': 13}, 'config': CONFIG}, indent=2))
        return 0
    return ApiAcceptance(args.pause_ui).run_acceptance()


if __name__ == '__main__':
    raise SystemExit(main())
