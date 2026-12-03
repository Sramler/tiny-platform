"""Safety boundary for the isolated PBAC probe's privileged trigger provisioning."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import Mock, patch

spec = importlib.util.spec_from_file_location('business_probe', Path(__file__).with_name('verify-pbac-business.py'))
probe = importlib.util.module_from_spec(spec)
spec.loader.exec_module(probe)


class ImmutableTriggerProvisionerTest(unittest.TestCase):
    def run_once(self, sql):
        worker = probe.ImmutableTriggerProvisioner()
        worker.stop = Mock()
        worker.stop.wait.side_effect = [False, True]
        with patch.object(probe.cluster, 'sql', side_effect=sql) as calls:
            worker.run()
        return worker, calls

    def test_foreign_and_malformed_schema_names_never_receive_admin_ddl(self):
        worker, calls = self.run_once([b'production\ntp_pbac_other_1234\n' + (probe.PREFIX + 'a' * 32 + '`;DROP DATABASE x;').encode()])
        self.assertIsNone(worker.failure)
        self.assertEqual(1, calls.call_count)

    def test_only_fixed_update_and_delete_triggers_are_provisioned(self):
        schema = probe.PREFIX + 'a' * 32
        worker, calls = self.run_once([schema.encode(), b'UPDATE\nDELETE\n', b'', b''])
        self.assertIsNone(worker.failure)
        for event, call in zip(('UPDATE', 'DELETE'), calls.call_args_list[2:]):
            self.assertEqual(
                'USE `' + schema + '`; CREATE TRIGGER `trg_numbering_regulatory_audit_no_' + event.lower() +
                '` BEFORE ' + event + " ON numbering_regulatory_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='regulatory audit is immutable';" +
                "UPDATE pbac_probe_trigger_request SET status='READY' WHERE event_name='" + event + "';", call.args[0])
        self.assertEqual(4, calls.call_count)

    def test_unrecognized_event_fails_without_executing_ddl(self):
        worker, calls = self.run_once([(probe.PREFIX + 'b' * 32).encode(), b"UPDATE';DROP USER x;\n"])
        self.assertIsInstance(worker.failure, ValueError)
        self.assertEqual(2, calls.call_count)

    def test_concurrent_fixture_cleanup_is_tolerated_but_other_errors_fail(self):
        for message in ('ERROR 1146 missing table', 'ERROR 1049 missing database', 'ERROR 1045 permission denied'):
            worker, calls = self.run_once([(probe.PREFIX + 'c' * 32).encode(), RuntimeError(message)])
            self.assertEqual(message.startswith('ERROR 1045'), worker.failure is not None)
            self.assertEqual(2, calls.call_count)


if __name__ == '__main__':
    unittest.main()
