import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import run_forward_ddl_maintenance as entry

class ForwardDdlIntegrityTest(unittest.TestCase):
    def fixture(self,base):
        def write(name,raw):
            p=base/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(raw);p.chmod(0o600);return p
        digest=lambda raw:hashlib.sha256(raw).hexdigest()
        runtime=base/'runtime';runtime.mkdir()
        resource=write('runtime/resources/db/changelog/db.changelog-master.yaml',b'owned reviewed master')
        cp=str(runtime/'resources')
        manifest=write('runtime/dependency-manifest.json',json.dumps({'totalBytes':resource.stat().st_size,'files':[{'relativePath':str(resource.relative_to(runtime)),'sha256':digest(resource.read_bytes())}],'classpathContentSha256':digest(cp.encode())}).encode())
        freeze=write('freeze',b'{}');transport=write('transport',b'{}');bridge=write('bridge',b'owned bridge');implementation=write('implementation',b'{}');classpath=write('cp',cp.encode())
        intent=write('intent',json.dumps({'kind':'PBAC_FORWARD_DDL_CHANGE_TICKET','approved':True,'writerFreezeSha256':digest(freeze.read_bytes()),'transportSha256':digest(transport.read_bytes()),'bridgeSha256':digest(bridge.read_bytes()),'runtimeDependencyManifestSha256':digest(manifest.read_bytes()),'implementationManifestSha256':digest(implementation.read_bytes()),'maintenanceClasspathSha256':digest(cp.encode())}).encode())
        values={'java':base/'java','python':base/'python','bridge':bridge,'intent':intent,'freeze':freeze,'transport':transport,'runtime-manifest':manifest,'classpath-file':classpath,'implementation-manifest':implementation,'classes':base/'classes','backup':base/'backup','backup-review':base/'backup-review','output':base/'output'}
        args=['owned-entry']
        for name,value in values.items():args.extend(['--'+name,str(value)])
        return args,resource,runtime

    def test_reviewed_resource_mutation_rejected_before_maintenance(self):
        with tempfile.TemporaryDirectory()as directory:
            args,resource,runtime=self.fixture(Path(directory));resource.write_bytes(b'mutated SQL source')
            with patch.object(sys,'argv',args),patch.object(entry.subprocess,'run')as process:
                with self.assertRaisesRegex(ValueError,'dependency content changed'):entry.main()
                process.assert_not_called()

    def test_untracked_sql_in_frozen_runtime_rejected(self):
        with tempfile.TemporaryDirectory()as directory:
            args,resource,runtime=self.fixture(Path(directory));(runtime/'unreviewed.sql').write_text('owned drift')
            with patch.object(sys,'argv',args),patch.object(entry.subprocess,'run')as process:
                with self.assertRaisesRegex(ValueError,'Exact bounded frozen runtime'):entry.main()
                process.assert_not_called()

    def test_resource_symlink_escape_rejected(self):
        with tempfile.TemporaryDirectory()as directory:
            args,resource,runtime=self.fixture(Path(directory));resource.unlink();resource.symlink_to(Path(directory)/'outside.sql')
            with patch.object(sys,'argv',args),patch.object(entry.subprocess,'run')as process:
                with self.assertRaisesRegex(ValueError,'Symlink frozen runtime'):entry.main()
                process.assert_not_called()

if __name__=='__main__':unittest.main()
