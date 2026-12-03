"""Offline harness validation only; never connects to MySQL or claims actual locks."""
import importlib.util
import json
from pathlib import Path
import unittest
from unittest.mock import MagicMock, Mock, patch

SPEC = importlib.util.spec_from_file_location('readonly_result_lock', Path(__file__).with_name('result_mysql_readonly_lock.py'))
m = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(m)


class ResultLockHarnessTest(unittest.TestCase):
    def test_select_guard_allows_real_store_predicates_but_no_mutations(self):
        m.validate_select("SELECT id FROM native_demo_usage_prepared_command WHERE id='00000000-0000-4000-8000-000000000001' FOR UPDATE NOWAIT")
        m.validate_select("SELECT CASE verb WHEN 'update' THEN JSON_EXTRACT(input_document,'$.id') END FROM native_demo_usage_prepared_command")
        for sql in ['UPDATE t SET v=1', 'SELECT 1; DELETE FROM t', 'SELECT * INTO OUTFILE \'x\' FROM t',
                    "SELECT LOAD_FILE('/secret')", 'SELECT SLEEP(1)', 'SELECT 1 FOR UPDATE; COMMIT', 'CALL proc()', 'WITH x AS (SELECT 1) SELECT * FROM x']:
            with self.assertRaises(ValueError):
                m.validate_select(sql)

    def test_only_exact_closed_run_commands_and_canonical_preview_ids(self):
        for command in m.COMMANDS:
            self.assertIn(command['commandId'], m.target_key(command))
        with self.assertRaises(ValueError):
            m.target_key(dict(m.COMMANDS[0], actorId='1482'))
        with self.assertRaises(ValueError):
            m.uuid_value("anything' OR 1=1")
        self.assertEqual(len(m.verify_journal()), 64)  # Reads the explicit existing evidence files only.

    def test_transport_accepts_only_exact_expected_error_code_without_rows(self):
        connection = object.__new__(m.MysqlSelectConnection)
        connection._exchange = Mock(return_value=([], [3572]))
        self.assertEqual(connection.select('SELECT 1 FOR UPDATE NOWAIT', expected_error=3572), {'mysqlErrorCode': 3572})
        for answer in [([], []), ([], [1205]), (['1'], [3572]), ([], [3572, 1064])]:
            connection._exchange.return_value = answer
            with self.assertRaises(ValueError):
                connection.select('SELECT 1 FOR UPDATE NOWAIT', expected_error=3572)
        with self.assertRaises(ValueError):
            connection.control('COMMIT')

    def test_metadata_never_returns_business_definition_and_checks_d12(self):
        command = m.COMMANDS[0]
        record = {'id': '00000000-0000-4000-8000-000000000001', 'actorId': command['actorId'], 'scopeType': 'PLATFORM',
                  'scopeId': None, 'scopeKey': 'PLATFORM', 'commandId': command['commandId'], 'verb': command['verb'],
                  'status': 'READY', 'revision': '1', 'target': '12', 'fingerprint': 'a' * 64}
        connection = Mock()
        connection.select.return_value = [json.dumps(record)]
        self.assertEqual(m.prepared_metadata(connection, command), record)
        m.validate_select(connection.select.call_args.args[0])
        self.assertNotIn("'definition'", connection.select.call_args.args[0])
        connection.select.return_value = [json.dumps(dict(record, target='13'))]
        with self.assertRaises(ValueError):
            m.prepared_metadata(connection, command)

    def test_every_generated_select_for_all_fixed_commands_passes_guard_offline(self):
        statements = []
        class Reader:
            def select(inner, sql, expected_error=None):
                m.validate_select(sql)
                statements.append(sql)
                if 'COUNT(*) FROM demo_export_usage' in sql:
                    return ['0']
                index = next(i for i, command in enumerate(m.COMMANDS) if command['commandId'] in sql)
                command = m.COMMANDS[index]
                if 'FROM native_demo_usage_command_receipt' in sql:
                    return [json.dumps({'commandId': command['commandId'], 'verb': command['verb'],
                                        'actorId': command['actorId'], 'ids': ['12'], 'fingerprint': 'a' * 64})] if command['receipt'] else []
                return [json.dumps({'id': '00000000-0000-4000-8000-00000000000' + str(index + 1), 'actorId': command['actorId'],
                    'scopeType': 'PLATFORM', 'scopeId': None, 'scopeKey': 'PLATFORM', 'commandId': command['commandId'],
                    'verb': command['verb'], 'status': command['status'], 'revision': '1', 'target': '12', 'fingerprint': 'a' * 64})]
        baseline = m.snapshot(Reader())
        self.assertEqual(len(statements), 7)
        for command, row in zip(m.COMMANDS, baseline):
            for primary in (True, False):
                for nowait in (True, False):
                    m.validate_select(m.prepared_lock(command, row['prepared'], primary, nowait))
        m.validate_select("SELECT JSON_OBJECT('database',DATABASE(),'serverUuid',@@server_uuid,'connectionId',CONNECTION_ID())")

    def test_close_releases_all_pipes_even_if_stdin_is_already_broken(self):
        connection = object.__new__(m.MysqlSelectConnection)
        connection.closed = False
        connection.process = Mock()
        connection.process.poll.return_value = None
        connection.process.stdin.close.side_effect = BrokenPipeError()
        connection.control = Mock(side_effect=RuntimeError('transport ended'))
        connection.close()
        self.assertTrue(connection.closed)
        connection.process.wait.assert_called_once_with(timeout=2)
        connection.process.stdout.close.assert_called_once()
        connection.process.stderr.close.assert_called_once()
        connection.control.assert_called_once_with('ROLLBACK')

    def test_pair_rolls_back_both_on_failed_conflict(self):
        holder, contender = Mock(), Mock()
        contender.select.side_effect = ValueError('not a lock conflict')
        with self.assertRaises(ValueError):
            m.prove_pair(holder, contender, m.COMMANDS[0], {'id': '00000000-0000-4000-8000-000000000001'},
                         m.COMMANDS[1], {'id': '00000000-0000-4000-8000-000000000002'}, True)
        holder.control.assert_called_with('ROLLBACK')
        contender.control.assert_called_with('ROLLBACK')

    def test_complete_harness_checks_both_lookup_directions_and_fresh_snapshot(self):
        ids = ['00000000-0000-4000-8000-00000000000' + str(i) for i in range(1, 4)]
        snapshot = [{'prepared': {'id': value}, 'receipt': None} for value in ids]
        connections = []
        for index in range(3):
            connection = MagicMock(connection_id=index + 1)
            connection.__enter__.return_value = connection
            def select(sql, expected_error=None):
                m.validate_select(sql)
                if expected_error is not None:
                    return {'mysqlErrorCode': expected_error}
                for i, command in enumerate(m.COMMANDS):
                    if command['commandId'] in sql or ids[i] in sql:
                        return [ids[i]]
                self.fail('Unexpected offline statement')
            connection.select.side_effect = select
            connections.append(connection)
        with patch.object(m, 'verify_journal', return_value='e' * 64), patch.object(m, 'snapshot', side_effect=[snapshot, snapshot]) as snapshots:
            result = m.run_proof(Mock(side_effect=connections))
        self.assertTrue(result['passed'])
        self.assertEqual(len(result['lockProofs']), 6)
        self.assertEqual({p['holderLookup'] for p in result['lockProofs']}, {'primary-id', 'owner-command-unique-key'})
        self.assertIn('does not prove', result['boundary'])
        self.assertIs(snapshots.call_args_list[-1].args[0], connections[2])
        for connection in connections:
            connection.__exit__.assert_called_once()
            for control in connection.control.call_args_list:
                self.assertIn(control.args[0], m.CONTROLS)
                self.assertNotEqual(control.args[0], 'COMMIT')

    def test_changed_persisted_state_does_not_get_success_receipt(self):
        connections = [MagicMock(connection_id=i + 1) for i in range(3)]
        for connection in connections:
            connection.__enter__.return_value = connection
        baseline = [{'prepared': {'id': '00000000-0000-4000-8000-000000000001'}, 'receipt': None}] * 3
        with patch.object(m, 'verify_journal', return_value='e' * 64), patch.object(m, 'snapshot', side_effect=[baseline, []]), patch.object(m, 'prove_pair', return_value={}):
            with self.assertRaisesRegex(ValueError, 'changed'):
                m.run_proof(Mock(side_effect=connections))
        for connection in connections:
            connection.__exit__.assert_called_once()


if __name__ == '__main__':
    unittest.main()
