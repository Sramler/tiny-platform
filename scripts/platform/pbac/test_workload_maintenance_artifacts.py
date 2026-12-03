import hashlib
import importlib.util
import tempfile
import unittest
from pathlib import Path


class WorkloadArtifactTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name).resolve()
        self.modules = []
        spec = importlib.util.spec_from_file_location('forward_maintenance', Path(__file__).parent / 'run_forward_ddl_maintenance.py')
        forward = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(forward)
        self.modules.append(forward)
        for name in ('register_workloads_maintenance', 'govern_workloads_maintenance'):
            path = Path(__file__).parent / 'workloads' / (name + '.py')
            spec = importlib.util.spec_from_file_location(name, path)
            module = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(module)
            self.modules.append(module)
        self.java = self.root / 'java'
        self.java.write_bytes(b'owned executable fixture, never invoked')
        self.java.chmod(0o700)
        self.intent = {'javaExecutablePath': str(self.java),
                       'javaExecutableSha256': hashlib.sha256(self.java.read_bytes()).hexdigest()}

    def tearDown(self):
        self.temp.cleanup()

    def test_exact_reviewed_executable(self):
        for module in self.modules:
            module.verify_java(self.java, self.intent)

    def test_executable_replacement_rejected(self):
        self.java.write_bytes(b'replaced')
        for module in self.modules:
            with self.assertRaises(ValueError):
                module.verify_java(self.java, self.intent)

    def test_unreviewed_executable_rejected(self):
        for module in self.modules:
            with self.assertRaises(ValueError):
                module.verify_java(self.java, {})

    def test_symlink_executable_rejected(self):
        link = self.root / 'java-link'
        link.symlink_to(self.java)
        for module in self.modules:
            with self.assertRaises(ValueError):
                module.verify_java(link, self.intent)

    def test_owned_artifact_and_alias_parent(self):
        for module in self.modules:
            self.assertEqual(module.contained(self.root, 'java'), self.java)

    def test_absolute_and_parent_escape_rejected(self):
        for module in self.modules:
            for value in (str(self.java), '../java'):
                with self.assertRaises(ValueError):
                    module.contained(self.root, value)

    def test_symlink_artifact_parent_rejected(self):
        (self.root / 'alias').symlink_to(self.root, target_is_directory=True)
        for module in self.modules:
            with self.assertRaises(ValueError):
                module.contained(self.root, 'alias/java')


if __name__ == '__main__':
    unittest.main()
