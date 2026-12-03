import json
import contextlib
import importlib.util
import io
import os
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch

from restricted_evidence import write_evidence


class RestrictedEvidenceTest(unittest.TestCase):
    def snapshot_cli(self):
        root = Path(__file__).resolve().parents[3]
        spec = importlib.util.spec_from_file_location('snapshot_cli_test', root / 'deploy/standard_cluster/snapshot-pbac-authority.py')
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module

    def test_dangling_output_link_rejected_before_cluster_access(self):
        module = self.snapshot_cli()
        with tempfile.TemporaryDirectory() as root:
            link = Path(root) / 'snapshot.json'
            link.symlink_to(Path(root) / 'absent')
            with patch('sys.argv', ['snapshot', '--output', str(link)]), \
                 patch.object(module.importlib.util, 'spec_from_file_location', side_effect=AssertionError('Cluster must not be loaded')), \
                 contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                module.main()
            self.assertEqual(2, error.exception.code)

    def test_unsafe_destination_rejected_before_cluster_access(self):
        module = self.snapshot_cli()
        with tempfile.TemporaryDirectory() as root:
            os.chmod(root, 0o755)
            with patch('sys.argv', ['snapshot', '--output', str(Path(root) / 'snapshot.json')]), \
                 patch.object(module.importlib.util, 'spec_from_file_location', side_effect=AssertionError('Cluster must not be loaded')), \
                 self.assertRaises(ValueError):
                module.main()

    def test_private_directory_and_file_with_complete_json(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / 'private' / 'snapshot.json'
            write_evidence(path, {'id': '9223372036854775806', 'label': '证据'})
            self.assertEqual(0o700, stat.S_IMODE(path.parent.stat().st_mode))
            self.assertEqual(0o600, stat.S_IMODE(path.stat().st_mode))
            self.assertEqual('证据', json.loads(path.read_text())['label'])

    def test_existing_file_is_not_overwritten(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / 'snapshot.json'
            write_evidence(path, {'first': True})
            with self.assertRaises(FileExistsError):
                write_evidence(path, {'first': False})
            self.assertEqual({'first': True}, json.loads(path.read_text()))

    def test_world_readable_directory_is_rejected_without_chmod(self):
        with tempfile.TemporaryDirectory() as root:
            os.chmod(root, 0o755)
            with self.assertRaises(ValueError):
                write_evidence(Path(root) / 'snapshot.json', {'sensitive': True})
            self.assertFalse((Path(root) / 'snapshot.json').exists())
            self.assertEqual(0o755, stat.S_IMODE(Path(root).stat().st_mode))

    def test_directory_symlink_is_rejected(self):
        with tempfile.TemporaryDirectory() as root:
            alias = Path(root) / 'alias'
            alias.symlink_to(root, target_is_directory=True)
            with self.assertRaises(OSError):
                write_evidence(alias / 'snapshot.json', {'sensitive': True})
            self.assertFalse((Path(root) / 'snapshot.json').exists())

    def test_file_symlink_target_is_not_changed(self):
        with tempfile.TemporaryDirectory() as root:
            original = Path(root) / 'original'
            original.write_text('keep')
            link = Path(root) / 'snapshot.json'
            link.symlink_to(original)
            with self.assertRaises(FileExistsError):
                write_evidence(link, {'sensitive': True})
            self.assertEqual('keep', original.read_text())

    def test_invalid_document_creates_no_evidence_file(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / 'snapshot.json'
            with self.assertRaises(TypeError):
                write_evidence(path, {'unsupported': object()})
            self.assertFalse(path.exists())
