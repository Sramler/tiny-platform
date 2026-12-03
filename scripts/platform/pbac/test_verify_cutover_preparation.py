import base64
import hashlib
import json
import os
from pathlib import Path
import tempfile
import unittest

from verify_cutover_preparation import PRINCIPALS, check_credentials, input_blockers


class CutoverPreparationSecurityTest(unittest.TestCase):
    def fixture(self, directory):
        rows = []
        for name in sorted(PRINCIPALS):
            value = os.urandom(64)
            row = {'principal': name, 'credentialDigest': hashlib.sha256(value).hexdigest()}
            rows.append(row)
            path = directory / (name + '-secret.json')
            path.write_text(json.dumps({'kind': 'Secret', 'type': 'Opaque',
                                        'metadata': {'name': 'pbac-' + name, 'namespace': 'tiny-platform'},
                                        'data': {'credential': base64.b64encode(value).decode()}}))
            path.chmod(0o600)
        return {'workloads': rows}

    def test_exact_credentials_match_native_digests(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp).resolve()
            check_credentials(self.fixture(directory), directory)

    def test_replaced_credential_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp).resolve()
            registration = self.fixture(directory)
            registration['workloads'][0]['credentialDigest'] = '0' * 64
            with self.assertRaises(ValueError):
                check_credentials(registration, directory)

    def test_world_readable_secret_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp).resolve()
            registration = self.fixture(directory)
            next(directory.glob('*')).chmod(0o644)
            with self.assertRaises(ValueError):
                check_credentials(registration, directory)

    def test_symlink_secret_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp).resolve()
            registration = self.fixture(directory)
            path = next(directory.glob('*'))
            target = directory / 'other'
            path.rename(target)
            path.symlink_to(target)
            with self.assertRaises(ValueError):
                check_credentials(registration, directory)

    def test_general_continue_is_not_input_or_approval(self):
        self.assertEqual(len(input_blockers({'continue': True})), 3)

    def test_same_governance_actor_rejected(self):
        with self.assertRaises(ValueError):
            input_blockers({'governance': {'proposerUsername': 'one', 'reviewerUsername': 'one'}})

    def test_unbounded_upload_destination_rejected(self):
        with self.assertRaises(ValueError):
            input_blockers({'anonymousAcceptanceUpload': {'approved': True,
                            'fixtureSha256': 'a' * 64, 'payloadSha256': 'b' * 64,
                            'destination': 'arbitrary'}})


if __name__ == '__main__':
    unittest.main()
