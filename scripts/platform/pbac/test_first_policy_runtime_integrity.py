import unittest,tempfile,json,hashlib,os
from pathlib import Path
from first_policy_runtime_integrity import verify_runtime,sha
class RuntimeTests(unittest.TestCase):
 def setUp(self):
  self.temp=tempfile.TemporaryDirectory();self.root=Path(self.temp.name);self.classes=self.root/'classes';self.classes.mkdir();self.codec=self.classes/'ValidateFirstPolicyDocument.class';self.codec.write_bytes(b'owned-unit-class-placeholder');self.cp=self.root/'classpath';self.cp.write_text(str(self.classes));self.cp.chmod(0o600);self.manifest=self.root/'dependency-manifest.json';self.jdk=self.root.parent/('owned-jdk-'+self.root.name);self.jdk.write_bytes(b'#!/bin/sh\nexit 0\n');self.jdk.chmod(0o700)
  self.doc=dict(files=[dict(relativePath='classes/ValidateFirstPolicyDocument.class',sha256=sha(self.codec),sizeBytes=self.codec.stat().st_size)],totalBytes=self.codec.stat().st_size,classpathContentSha256=sha(self.cp));self.save();self.validation=dict(runtimeManifestSha256=sha(self.manifest),classpathContentSha256=sha(self.cp),javaExecutablePath=str(self.jdk.resolve()),javaExecutableSha256=sha(self.jdk))
 def save(self):self.manifest.write_text(json.dumps(self.doc));self.manifest.chmod(0o600)
 def tearDown(self):self.jdk.unlink();self.temp.cleanup()
 def call(self):return verify_runtime(self.manifest,self.cp,self.validation,self.jdk)
 def test_exact_frozen_files(self):self.assertEqual(self.call()[0],str(self.classes))
 def test_class_modified(self):self.codec.write_bytes(b'other');self.assertRaises(ValueError,self.call)
 def test_manifest_modified(self):self.doc['totalBytes']=0;self.save();self.assertRaises(ValueError,self.call)
 def test_cp_replaced(self):self.cp.write_text('/tmp');self.assertRaises(ValueError,self.call)
 def test_extra_class(self):(self.classes/'Unexpected.class').write_bytes(b'extra');self.assertRaises(ValueError,self.call)
 def test_symlink(self):(self.classes/'bad').symlink_to(self.jdk);self.assertRaises(ValueError,self.call)
 def test_jdk_modified(self):self.jdk.write_bytes(b'other');self.assertRaises(ValueError,self.call)
 def test_missing_validator(self):self.codec.unlink();self.assertRaises(ValueError,self.call)
if __name__=='__main__':unittest.main()
