#!/usr/bin/env python3
import importlib.util,json,tempfile,pathlib,shutil,unittest
spec=importlib.util.spec_from_file_location('classification',pathlib.Path(__file__).with_name('build-api-dependency-classification-506.py'));module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
class ClassificationTest(unittest.TestCase):
 def test_fixed_scope_drift_is_rejected(self):
  original=module.C
  with tempfile.TemporaryDirectory() as directory:
   target=pathlib.Path(directory)
   for name in ['dependency-live-baseline.json','page-classification.json','ui-action-classification.json']:shutil.copy(original/name,target/name)
   capture=json.loads((target/'dependency-live-baseline.json').read_text());row=next(r for r in capture['requirements'] if r['kind']=='MENU' and r['owner']==5);row['fixed']={'kind':'constant','value':False};(target/'dependency-live-baseline.json').write_text(json.dumps(capture));module.C=target
   try:
    with self.assertRaisesRegex(ValueError,'requirements drift'):module.build()
   finally:module.C=original
 def test_equivalent_json_fixed_conditions_are_canonical(self):
  self.assertEqual(module.canonical_fixed('{"value":true,"kind":"constant"}'),module.canonical_fixed({'kind':'constant','value':True}))
if __name__=='__main__':unittest.main()
