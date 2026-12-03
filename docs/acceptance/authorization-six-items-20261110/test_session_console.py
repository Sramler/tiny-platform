"""Offline orchestration tests. No real Session, browser, database or network is used."""
import datetime as dt
import importlib.util
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

SPEC = importlib.util.spec_from_file_location('finite_console', Path(__file__).with_name('session_console.py'))
m = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(m)
NOW = dt.datetime(2026, 11, 10, 12, 0, tzinfo=dt.timezone.utc)


class ConsoleTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.clock = NOW
        self.c = m.Console(self.directory.name, lambda: self.clock, Mock())
        self.c.sessions = {key: Mock() for key in ('admin', 'reviewer', 'tester')}
        self.c.navigation = {'entries': {'demo-usage-create': ['menu:1', 'ui_action:2'],
                                        'demo-usage-view': ['menu:1', 'ui_action:3'],
                                        'demo-usage-update': ['menu:1', 'ui_action:4']},
                             'nodes': {k: {} for k in ('menu:1', 'ui_action:2', 'ui_action:3', 'ui_action:4')}}
        self.c.start()
        self.c.state.update(userId='700', roles={'R': '800', 'R2': '801'}, dataId='900',
                            permissionIds={f'platform:demo:usage:{v}': str(i) for i, v in enumerate(('create', 'read', 'update', 'list'), 50)})
        self.c.persist()
        Path(self.directory.name, 'restricted-preflight.json').write_text(json.dumps({'navigation': self.c.navigation}))

    def draft(self, stage='A', action='GRANT'):
        self.c.sessions['admin'].call.return_value = (204, None)
        self.c.prepare_assignment(stage, action)
        return self.c.state['assignmentDrafts'][stage + ':' + action]

    def record(self, stage='A', action='GRANT', request_id='101', status='PENDING'):
        draft = self.draft(stage, action)
        body = draft['body']
        item = {'id': request_id, 'targetUserId': '700', 'roleId': body['roleIds'][0], 'actionType': action,
                'requestedBy': '1481', 'reviewedBy': '3289' if status == 'APPLIED' else None, 'reason': body['reason'], 'status': status,
                'requestedEndTime': body.get('requestedEndTime')}
        if action == 'REVOKE':
            item.update(targetAssignmentId=body['assignmentTargets'][0]['assignmentId'],
                        targetAssignmentRevision=body['assignmentTargets'][0]['expectedRevision'])
        self.c.record_request(body, [item])
        return self.c.state['requestRecords'][request_id]

    def source(self, stage='A', identity='9007199254740993', generation='9007199254740995'):
        source = {'roleId': '801' if stage == 'A2' else '800', 'assignmentId': identity, 'expectedRevision': generation}
        self.c.state['assignments'][stage] = source
        return source

    def report(self, draft, digest='a' * 64, confirm=True):
        return {'digest': digest, 'targetUserId': '700', 'roleIds': draft['body']['roleIds'],
                'requestedEndTime': draft['body'].get('requestedEndTime'), 'canConfirm': confirm, 'entries': []}

    def test_deadlines_are_absolute_and_never_reset(self):
        self.assertEqual(self.c.instant(self.c.state['firstEnd']), NOW + dt.timedelta(minutes=10))
        self.assertEqual(self.c.instant(self.c.state['replacementEnd']), NOW + dt.timedelta(minutes=25))
        self.assertEqual(self.c.instant(self.c.state['cleanupDeadline']), NOW + dt.timedelta(minutes=30))
        with self.assertRaises(ValueError):
            self.c.start()
        with self.assertRaises(ValueError):
            self.c.instant('2026-11-10T20:00:00')

    def test_grant_is_bound_to_stage_role_and_deadline(self):
        body = self.draft()['body']
        for changed in ({**body, 'requestedEndTime': self.c.state['replacementEnd']}, {**body, 'roleIds': ['801']},
                        {**body, 'targetUserId': '1481'}, {**body, 'requestedEndTime': None}):
            with self.assertRaises(ValueError):
                self.c.guard_write('admin', '/platform/role-assignment-requests', changed, 'POST')

    def test_expired_grant_and_approval_reject_but_exact_revoke_survives(self):
        self.record()
        self.clock = NOW + dt.timedelta(minutes=31)
        with self.assertRaises(ValueError):
            self.c.approve('101')
        self.source()
        self.assertEqual(self.c.prepare_assignment('A', 'REVOKE')['status'], 204)
        self.assertNotIn('requestedEndTime', self.c.state['assignmentDrafts']['A:REVOKE']['body'])

    def test_revoke_cannot_retarget_same_role_replacement(self):
        self.source()
        body = self.draft('A', 'REVOKE')['body']
        bad = json.loads(json.dumps(body))
        bad['assignmentTargets'][0]['assignmentId'] = '9007199254740994'
        with self.assertRaises(ValueError):
            self.c.guard_write('admin', '/platform/role-assignment-requests', bad, 'POST')
        self.c.guard_write('admin', '/platform/role-assignment-requests', body, 'POST')

    def test_report_needs_explicit_confirmation_and_drift_stops_submission(self):
        draft = self.draft()
        first = self.report(draft)
        draft['report'] = first
        self.c.sessions['admin'].call.reset_mock()
        result = self.c.submit_assignment('A', 'GRANT')
        self.assertTrue(result['needsExplicitConfirmation'])
        self.c.sessions['admin'].call.assert_not_called()
        changed = self.report(draft, 'b' * 64)
        self.c.sessions['admin'].call.return_value = (409, {'roleAssignmentReview': changed})
        result = self.c.submit_assignment('A', 'GRANT', 'a' * 64)
        self.assertEqual(result['report']['digest'], 'b' * 64)
        self.assertEqual(self.c.sessions['admin'].call.call_count, 1)
        self.assertTrue(self.c.sessions['admin'].call.call_args.args[0].endswith('/precheck'))

    def test_unconfirmable_report_and_foreign_digest_cannot_submit(self):
        draft = self.draft()
        draft['report'] = self.report(draft, confirm=False)
        with self.assertRaises(ValueError):
            self.c.submit_assignment('A', 'GRANT', 'a' * 64)
        with self.assertRaises(ValueError):
            self.c.submit_assignment('A', 'GRANT', 'b' * 64)

    def test_only_independent_reviewer_can_approve(self):
        self.record()
        with self.assertRaises(ValueError):
            self.c.call('admin', '/platform/role-assignment-requests/101/approve', {})
        self.c.sessions['admin'].call.return_value = (403, {})
        self.assertEqual(self.c.approve('101', probe=True)['status'], 403)
        self.assertFalse(self.c.self_review_probe)
        self.c.sessions['reviewer'].call.assert_not_called()

    def test_probe_unexpected_success_stays_unresolved(self):
        self.record()
        self.c.sessions['admin'].call.return_value = (200, {'status': 'APPLIED'})
        with self.assertRaises(ValueError):
            self.c.approve('101', probe=True)
        self.assertIn('unresolvedWrite', self.c.state)

    def test_assignment_binding_preserves_large_string_generation_and_timezone(self):
        self.record(status='APPLIED')
        option = {'roleId': '800', 'assignmentId': '9007199254740993', 'assignmentRevision': '9007199254740995',
                  'assignmentEndTime': '2026-11-10T20:10:00'}
        self.c.sessions['admin'].call.return_value = (200, [option])
        self.assertEqual(self.c.bind_assignment('A')['expectedRevision'], '9007199254740995')
        self.c.sessions['admin'].call.return_value = (200, [{**option, 'assignmentId': '9007199254740994'}])
        with self.assertRaises(ValueError):
            self.c.bind_assignment('A')

    def test_replacement_requires_applied_exact_revocation(self):
        self.source()
        self.c.sessions['admin'].call.return_value = (200, [])
        with self.assertRaises(ValueError):
            self.c.prepare_assignment('B', 'GRANT')
        self.record('A', 'REVOKE', status='APPLIED')
        self.c.state['revoked'] = {'A': True}
        self.c.sessions['admin'].call.side_effect = [(200, []), (204, None)]
        self.c.prepare_assignment('B', 'GRANT')
        self.assertEqual(self.c.state['assignmentDrafts']['B:GRANT']['body']['requestedEndTime'], self.c.state['replacementEnd'])

    def test_restore_preserves_deadlines_and_only_permits_cleanup(self):
        before = self.c.state['cleanupDeadline']
        restored = m.Console(self.directory.name, lambda: NOW + dt.timedelta(minutes=40), Mock())
        restored.restore()
        self.assertTrue(restored.state['cleanupOnly'])
        self.assertIsNone(restored.password)
        self.assertEqual(restored.state['cleanupDeadline'], before)
        with self.assertRaises(ValueError):
            restored.prepare_assignment('A', 'GRANT')
        with self.assertRaises(ValueError):
            restored.authenticate('tester', restored.state['username'], None)

    def test_modified_journal_deadline_cannot_restore(self):
        self.c.state['cleanupDeadline'] = (NOW + dt.timedelta(minutes=31)).isoformat()
        self.c.persist()
        with self.assertRaises(ValueError):
            m.Console(self.directory.name, lambda: NOW, Mock()).restore()

    def test_transport_failure_blocks_following_write_and_cleanup(self):
        body = self.draft()['body']
        self.c.sessions['admin'].call.side_effect = TimeoutError('secret transport text')
        with self.assertRaises(TimeoutError):
            self.c.call('admin', '/platform/role-assignment-requests', body)
        self.c.sessions['admin'].call.reset_mock()
        with self.assertRaises(ValueError):
            self.c.call('admin', '/platform/role-assignment-requests', body)
        with self.assertRaises(ValueError):
            self.c.cleanup()
        self.c.sessions['admin'].call.assert_not_called()
        self.assertTrue(self.c.state['cleanupOnly'])

    def test_result_unknown_or_403_cannot_clear_unresolved_commit(self):
        self.c.state['unresolvedWrite'] = {'actor': 'tester', 'path': '/demo/export-usage/commit/create',
                                         'input': {'commandId': 'command'}, 'commandId': 'command'}
        for response in [(403, {}), (200, {'status': 'UNKNOWN'})]:
            self.c.sessions['tester'].call.return_value = response
            self.assertFalse(self.c.reconcile()['resolved'])
        self.c.sessions['tester'].call.return_value = (200, {'commandId': 'command', 'verb': 'create', 'status': 'NOT_APPLIED_FINAL', 'mutation': None})
        self.assertTrue(self.c.reconcile()['resolved'])
        self.assertNotIn('unresolvedWrite', self.c.state)

    def test_wrong_result_identity_or_historical_revision_stays_unresolved(self):
        self.c.state['unresolvedWrite'] = {'actor': 'tester', 'path': '/demo/export-usage/commit/update',
                                         'input': {'commandId': 'command'}, 'commandId': 'command'}
        self.c.prepared['command'] = {'input': {'id': '900', 'expectedRevision': '4'}}
        for answer in [
            {'commandId': 'another', 'verb': 'update', 'status': 'NOT_APPLIED_FINAL', 'mutation': None},
            {'commandId': 'command', 'verb': 'create', 'status': 'NOT_APPLIED_FINAL', 'mutation': None},
            {'commandId': 'command', 'verb': 'update', 'status': 'APPLIED', 'mutation': {'commandId': 'command', 'affectedIds': ['900'], 'resultRevision': '6'}}]:
            self.c.sessions['tester'].call.return_value = (200, answer)
            with self.assertRaises(ValueError):
                self.c.reconcile()
            self.assertIn('unresolvedWrite', self.c.state)
        self.c.sessions['tester'].call.return_value = (200, {'commandId': 'command', 'verb': 'update', 'status': 'APPLIED',
            'mutation': {'commandId': 'command', 'affectedIds': ['900'], 'resultRevision': '5'}})
        self.assertTrue(self.c.reconcile()['resolved'])

    def test_lost_preparation_is_abandoned_never_committed(self):
        self.c.state['unresolvedWrite'] = {'actor': 'tester', 'path': '/demo/export-usage/prepare/create',
                                         'input': {'commandId': 'command'}, 'commandId': 'command'}
        self.assertTrue(self.c.reconcile()['resolved'])
        self.assertEqual(self.c.state['abandonedPreparations'], ['command'])
        self.c.sessions['tester'].call.assert_not_called()

    def test_actual_canceled_state_resolves_lost_cancel(self):
        record = self.record()
        self.c.state['unresolvedWrite'] = {'actor': 'admin', 'path': '/platform/role-assignment-requests/101/cancel', 'input': {}}
        self.c.sessions['admin'].call.return_value = (200, {'id': '101', 'targetUserId': '700', 'roleId': '800', 'requestedBy': '1481',
            'actionType': 'GRANT', 'reason': record['body']['reason'], 'requestedEndTime': self.c.state['firstEnd'], 'status': 'CANCELED'})
        self.assertTrue(self.c.reconcile()['resolved'])
        self.assertEqual(self.c.state['requestRecords']['101']['status'], 'CANCELED')

    def test_invisible_source_is_not_proof_of_cleanup(self):
        self.source()
        self.c.sessions['admin'].call.side_effect = self.clean_reads
        with self.assertRaisesRegex(ValueError, 'without exact applied revoke'):
            self.c.cleanup()
        self.assertFalse(self.c.state.get('cleanupComplete', False))

    def clean_reads(self, path, body=None, method=None):
        if path.startswith('/sys/permissions/options?'):
            action = path.split('keyword=')[1].split('&')[0]
            return 200, [{'permissionCode': action, 'id': self.c.state['permissionIds'][action]}]
        if path == '/platform/identities/700':
            return 200, {'userId': '700', 'revision': '1', 'builtin': False, 'deleted': False,
                         'definition': {'username': self.c.state['username'], 'userCode': self.c.state['userCode']}}
        if path.startswith('/sys/roles/') and not path.endswith('/navigation-grants'):
            key = 'R2' if path.endswith('801') else 'R'
            if method == 'PUT':
                self.assertEqual(body, self.c.role_definition(key, False))
                return 204, None
            return 200, dict(self.c.role_definition(key), id=self.c.state['roles'][key], recordTenantId=None)
        if path.endswith('/navigation-grants'):
            return 200, {'selectedKeys': [], 'businessPermissionIds': [], 'revision': '1', 'catalogRevision': '1', 'businessRevision': '1'}
        if path.startswith('/platform/roles/options?'):
            return 200, []
        if path == '/platform/identities/700/deletion':
            return 200, {'deleted': True}
        self.fail('Unexpected offline request: ' + path)

    def test_cleanup_uses_real_204_retirement_contract_and_finishes(self):
        self.c.state['dataId'] = None
        self.c.sessions['admin'].call.side_effect = self.clean_reads
        result = self.c.cleanup()
        self.assertTrue(result['httpCleanupComplete'])
        self.assertTrue(self.c.state['userDeleted'])
        puts = [c for c in self.c.sessions['admin'].call.call_args_list if c.args[2] == 'PUT']
        self.assertEqual(len(puts), 4)

    def test_cleanup_refuses_current_identity_or_role_drift_before_mutation(self):
        original = self.clean_reads
        def changed(path, body=None, method=None):
            status, row = original(path, body, method)
            if path == '/platform/identities/700':
                row['definition']['username'] = 'some-existing-user'
            return status, row
        self.c.sessions['admin'].call.side_effect = changed
        with self.assertRaisesRegex(ValueError, 'not this run'):
            self.c.cleanup()
        self.assertTrue(all(call.args[1] is None for call in self.c.sessions['admin'].call.call_args_list))

    def test_restore_rejects_renamed_journal_ownership(self):
        self.c.state['roleCodes']['R'] = 'ROLE_SUPER_ADMIN'
        self.c.persist()
        with self.assertRaisesRegex(ValueError, 'cannot retarget'):
            m.Console(self.directory.name, lambda: NOW, Mock()).restore()

    def test_browser_lost_bind_checks_residual_only_after_exact_revoke_and_source_closure(self):
        self.record('A', 'GRANT', '101', 'APPLIED')
        source = self.source()
        self.record('A', 'REVOKE', '102', 'APPLIED')
        self.c.state.update(dataId=None, browserCreatePending=True)
        def handler(path, body=None, method=None):
            if path.startswith('/platform/role-assignment-requests/'):
                rid = path.rsplit('/', 1)[-1]
                record = self.c.state['requestRecords'][rid]
                intent = record['body']
                return 200, {'id': rid, 'status': 'APPLIED', 'targetUserId': '700', 'roleId': '800',
                             'requestedBy': '1481', 'reviewedBy': '3289', 'reason': intent['reason'],
                             'actionType': intent['actionType'], 'requestedEndTime': intent.get('requestedEndTime'),
                             'targetAssignmentId': source['assignmentId'] if rid == '102' else None,
                             'targetAssignmentRevision': source['expectedRevision'] if rid == '102' else None}
            if path.startswith('/demo/export-usage?'):
                return 200, {'total': 0, 'rows': []}
            return self.clean_reads(path, body, method)
        self.c.sessions['admin'].call.side_effect = handler
        self.assertTrue(self.c.cleanup()['httpCleanupComplete'])
        calls = self.c.sessions['admin'].call.call_args_list
        residual_index = next(i for i, call in enumerate(calls) if call.args[0].startswith('/demo/export-usage?'))
        close_indexes = [i for i, call in enumerate(calls) if call.args[0] in ('/sys/roles/800', '/sys/roles/801') and call.args[2] == 'PUT']
        self.assertTrue(all(index < residual_index for index in close_indexes))
        self.assertFalse(self.c.state['browserCreatePending'])
        self.assertTrue(self.c.state['awaitingIndependentDbReceipt'])

    def test_browser_residual_rows_dto_binds_exact_row_and_deletes_it(self):
        self.c.state.update(dataId=None, browserCreatePending=True)
        row = {'id': '900', 'revision': '1', 'definition': {'productCode': m.CODE, 'productName': 'E2E_' + self.c.state['run']}}
        def handler(path, body=None, method=None):
            if path.startswith('/demo/export-usage?'):
                return 200, {'total': 1, 'rows': [row]}
            if path == '/demo/export-usage/900':
                return 200, row
            if path == '/demo/export-usage/prepare/delete':
                self.assertEqual(body['input']['targets'], [{'id': '900', 'revision': '1'}])
                return 200, {'previewId': 'preview'}
            if path == '/demo/export-usage/commit/delete':
                return 200, {'mutation': {'commandId': body['commandId'], 'affectedIds': ['900'], 'resultRevision': '2'}}
            return self.clean_reads(path, body, method)
        self.c.sessions['admin'].call.side_effect = handler
        self.assertTrue(self.c.cleanup()['httpCleanupComplete'])
        self.assertEqual(self.c.state['dataId'], '900')
        self.assertTrue(self.c.state['dataDeleted'])
        self.assertNotIn('createReceipt', self.c.state)  # No fabricated historical outcome.

    def test_lost_approval_reconcile_preserves_browser_creation_uncertainty(self):
        record = self.record()
        self.c.state['dataId'] = None
        self.c.state['unresolvedWrite'] = {'actor': 'reviewer', 'path': '/platform/role-assignment-requests/101/approve', 'input': {}}
        self.c.sessions['admin'].call.return_value = (200, {'id': '101', 'status': 'APPLIED', 'targetUserId': '700',
            'roleId': '800', 'requestedBy': '1481', 'reviewedBy': '3289', 'reason': record['body']['reason'],
            'actionType': 'GRANT', 'requestedEndTime': self.c.state['firstEnd']})
        self.assertTrue(self.c.reconcile()['resolved'])
        self.assertTrue(self.c.state['browserCreatePending'])

    def test_browser_bridge_is_fixed_and_never_returns_credentials(self):
        with patch.object(m.subprocess, 'run', return_value=Mock(returncode=0, stdout='password:' + self.c.password)) as run:
            result = self.c.browser_fill('password', 'e22')
        self.assertNotIn(self.c.password, json.dumps(result))
        self.assertEqual(run.call_args.args[0][-4:], ['-s=six-items-restricted', 'fill', 'e22', self.c.password])
        self.assertTrue(run.call_args.kwargs['capture_output'])
        with self.assertRaises(ValueError):
            self.c.browser_fill('password', 'e22; echo secret')
        with self.assertRaises(ValueError):
            self.c.browser_fill('script', 'e22')

    def test_browser_bridge_accepts_observed_frame_epoch_ref_only(self):
        with patch.object(m.subprocess, 'run', return_value=Mock(returncode=0)) as run:
            self.assertEqual(self.c.browser_fill('username', 'f1e16')['ref'], 'f1e16')
            self.assertEqual(run.call_args.args[0][-3:], ['fill', 'f1e16', self.c.state['username']])
        for invalid in ('f1e0', 'f1e16;echo', 'f1e16/../../secret', 'https://example.invalid'):
            with self.assertRaises(ValueError):
                self.c.browser_fill('username', invalid)

    def test_authentication_requires_actual_fixed_actor_and_platform(self):
        self.c.session_factory.return_value = Mock(actor={'id': '1481', 'activeScopeType': 'TENANT', 'activeScopeId': '1'})
        with self.assertRaises(ValueError):
            self.c.authenticate('admin', 'ignored', 'ignored')
        self.c.session_factory.return_value = Mock(actor={'id': '3289', 'activeScopeType': 'PLATFORM'})
        with self.assertRaises(ValueError):
            self.c.authenticate('admin', 'ignored', 'ignored')
        self.assertTrue(self.c.authenticate('reviewer', 'ignored', 'ignored')['authenticated'])

    def test_no_recreate_stage_or_new_row_after_receipt(self):
        with self.assertRaises(ValueError):
            self.c.guard_write('tester', '/demo/export-usage/prepare/create',
                               {'commandId': 'c', 'input': {'definition': {}}, 'expectedActorId': '700',
                                'expectedScopeType': 'PLATFORM', 'expectedScopeId': None}, 'POST')
        self.c.sessions['admin'].call.return_value = (200, {'businessPermissionIds': [], 'selectedKeys': []})
        with self.assertRaisesRegex(ValueError, 'cannot be restored'):
            self.c.draft('initial')

    def test_second_prepared_create_cannot_commit_another_row(self):
        self.c.prepared['old'] = {'actor': 'tester', 'verb': 'create', 'previewId': 'p', 'input': {}}
        with self.assertRaisesRegex(ValueError, 'no second create'):
            self.c.guard_write('tester', '/demo/export-usage/commit/create', {'commandId': 'old', 'previewId': 'p'}, 'POST')

    def test_old_applied_revoke_replay_does_not_retarget_new_assignment(self):
        original = self.source()
        record = self.record('A', 'REVOKE', status='APPLIED')
        self.c.sessions['reviewer'].call.return_value = (200, {
            'id': '101', 'targetUserId': '700', 'roleId': '800', 'actionType': 'REVOKE', 'requestedBy': '1481',
            'reason': record['body']['reason'], 'status': 'APPLIED', 'reviewedBy': '3289', 'requestedEndTime': None,
            'targetAssignmentId': original['assignmentId'], 'targetAssignmentRevision': original['expectedRevision']})
        replacement = {'roleId': '800', 'assignmentId': '9007199254740994', 'assignmentRevision': '9007199254740996'}
        self.c.sessions['admin'].call.return_value = (200, [replacement])
        self.assertEqual(self.c.approve('101')['status'], 200)
        self.assertEqual(self.c.state['assignments']['A'], original)
        self.assertEqual(self.c.sessions['reviewer'].call.call_count, 1)
        self.assertTrue(self.c.sessions['reviewer'].call.call_args.args[0].endswith('/101/approve'))

    def field_row(self):
        return {'id': '900', 'revision': '3', 'definition': {'productCode': m.CODE,
                'productName': 'E2E_' + self.c.state['run'], 'apiKey': None}}

    def test_admin_fixed_marker_updates_only_exact_api_key_and_records_receipt(self):
        def request(path, body=None, method=None):
            if path == '/demo/export-usage/900':
                return 200, self.field_row()
            if path.endswith('/prepare/update'):
                self.assertEqual(body['input'], {'id': '900', 'expectedRevision': '3', 'definition': {'apiKey': 'fixture-marker-not-a-credential'}})
                self.assertEqual(body['expectedActorId'], '1481')
                return 200, {'previewId': 'p'}
            self.assertEqual(path, '/demo/export-usage/commit/update')
            return 200, {'mutation': {'commandId': body['commandId'], 'affectedIds': ['900'], 'resultRevision': '4'}}
        self.c.sessions['admin'].call.side_effect = request
        result = self.c.dispatch({'op': 'seed-api-key-marker'})
        self.assertEqual(result['mutation'], self.c.state['fixtureMarkerReceipt'])
        self.assertEqual(self.c.sessions['admin'].call.call_count, 3)
        self.assertTrue(self.c.dispatch({'op': 'seed-api-key-marker'})['alreadyApplied'])
        self.assertEqual(self.c.sessions['admin'].call.call_count, 3)

    def test_marker_cannot_be_changed_or_added_to_other_fields_or_subject(self):
        base = {'commandId': 'command', 'input': {'id': '900', 'expectedRevision': '3', 'definition': {}},
                'expectedActorId': '1481', 'expectedScopeType': 'PLATFORM', 'expectedScopeId': None}
        for actor, definition in [('admin', {'apiKey': 'arbitrary'}), ('admin', {'apiKey': 'fixture-marker-not-a-credential', 'description': 'x'}),
                                  ('tester', {'apiKey': 'fixture-marker-not-a-credential'}), ('tester', {'apiKey': 'forbidden-field-probe'})]:
            body = json.loads(json.dumps(base))
            body['input']['definition'] = definition
            body['expectedActorId'] = '700' if actor == 'tester' else '1481'
            with self.assertRaises(ValueError):
                self.c.guard_write(actor, '/demo/export-usage/prepare/update', body, 'POST')

    def enable_field_probe(self):
        self.source()
        self.c.state['currentRoleStages'] = {'R': 'row'}
        self.c.sessions['admin'].call.return_value = (200, self.field_row())

    def test_forbidden_field_probe_requires_403_and_never_commits(self):
        self.enable_field_probe()
        self.c.sessions['tester'].call.return_value = (403, {})
        result = self.c.dispatch({'op': 'forbidden-field-probe'})
        self.assertTrue(result['commitProhibited'])
        call = self.c.sessions['tester'].call.call_args
        self.assertEqual(call.args[0], '/demo/export-usage/prepare/update')
        self.assertEqual(call.args[1]['input']['definition'], {'apiKey': 'forbidden-field-probe'})
        self.assertEqual(self.c.sessions['tester'].call.call_count, 1)
        with self.assertRaisesRegex(ValueError, 'can never be committed'):
            self.c.guard_write('tester', '/demo/export-usage/commit/update', {'commandId': result['commandId'], 'previewId': 'anything'}, 'POST')

    def test_unexpected_success_of_field_probe_aborts_and_cannot_commit_after_restore(self):
        self.enable_field_probe()
        self.c.sessions['tester'].call.return_value = (200, {'previewId': 'accepted'})
        with self.assertRaisesRegex(ValueError, 'SECURITY FAILURE'):
            self.c.dispatch({'op': 'forbidden-field-probe'})
        self.assertTrue(self.c.state['cleanupOnly'])
        command = self.c.state['forbiddenFieldProbeCommands'][0]
        self.assertEqual(self.c.state['safetyFailure']['commandId'], command)
        self.assertNotIn(command, self.c.prepared)
        self.assertIsNone(self.c.field_probe_command)
        restored = m.Console(self.directory.name, lambda: NOW, Mock())
        restored.restore()
        with self.assertRaisesRegex(ValueError, 'can never be committed'):
            restored.guard_write('tester', '/demo/export-usage/commit/update', {'commandId': command, 'previewId': 'accepted'}, 'POST')
        self.assertEqual(self.c.sessions['tester'].call.call_count, 1)

    def test_tester_create_still_rejects_optional_description_in_normal_guard(self):
        self.c.state['dataId'] = None
        definition = {key: 'fixture' for key in m.MANDATORY}
        definition.update(productCode=m.CODE, productName='E2E_' + self.c.state['run'], billable=True, description='not granted')
        body = {'commandId': 'c', 'input': {'definition': definition}, 'expectedActorId': '700',
                'expectedScopeType': 'PLATFORM', 'expectedScopeId': None}
        with self.assertRaisesRegex(ValueError, 'approved fields only'):
            self.c.guard_write('tester', '/demo/export-usage/prepare/create', body, 'POST')
        del definition['description']
        self.c.guard_write('tester', '/demo/export-usage/prepare/create', body, 'POST')

    def test_field_probe_refuses_inactive_stage_or_expired_assignment(self):
        with self.assertRaises(ValueError):
            self.c.fixed_field_operation(negative=True)
        self.enable_field_probe()
        self.clock = NOW + dt.timedelta(minutes=10)
        with self.assertRaises(ValueError):
            self.c.fixed_field_operation(negative=True)
        self.c.sessions['tester'].call.assert_not_called()

    def test_old_initial_draft_cannot_restore_create_after_bound_row(self):
        command = {'businessConditions': [{'permissionId': '50'}], 'addKeys': []}
        self.c.drafts['initial'] = {'roleId': '800', 'command': command}
        with self.assertRaisesRegex(ValueError, 'Do not restore create'):
            self.c.guard_write('admin', '/sys/roles/800/navigation-grants', command, 'PUT')

    def test_raw_call_cannot_regrant_an_already_recorded_stage(self):
        record = self.record(status='APPLIED')
        with self.assertRaisesRegex(ValueError, 'cannot be submitted again'):
            self.c.call('admin', '/platform/role-assignment-requests', record['body'])

    def test_raw_submit_cannot_skip_seen_409_confirmation(self):
        draft = self.draft()
        draft['report'] = self.report(draft)
        with self.assertRaisesRegex(ValueError, 'Explicit confirmation'):
            self.c.call('admin', '/platform/role-assignment-requests', draft['body'])

    def test_shared_role_or_raw_source_edit_is_never_allowed(self):
        for path in ('/sys/roles/1040/navigation-grants', '/sys/roles/800/permissions', '/sys/roles/800/permission-grants/50'):
            with self.assertRaises(ValueError):
                self.c.guard_write('admin', path, {}, 'PUT')

    def test_finally_attempts_cleanup_and_does_not_claim_success_on_failure(self):
        with (patch.object(m, 'Console', return_value=self.c), patch.object(m.sys, 'stdin', io.StringIO('')),
             patch.object(m.sys, 'stdout', new_callable=io.StringIO) as output, patch.object(self.c, 'cleanup', side_effect=ValueError('blocked')) as cleanup):
            m.main()
            cleanup.assert_called_once()
            self.assertIn('"httpCleanupComplete": false', output.getvalue())


if __name__ == '__main__':
    unittest.main()
