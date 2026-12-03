import tempfile
import unittest
import json
from pathlib import Path
from inventory import inventory, runtime_freeze, contract_references


class InventoryTest(unittest.TestCase):
    def test_contract_links_exact_actions_without_expanding_shorthand_or_claiming_acceptance(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            document = root / 'docs/TINY_PLATFORM_PBAC_TARGET_DESIGN.md'
            document.parent.mkdir()
            document.write_text('### 4.2 Consistency\nC-STRICT requires review.\n'
                                '### Specific\n`example:read` and `example:list/view`.\n')
            result = contract_references(root, {'example:read', 'example:list', 'example:view'})
            self.assertEqual(1, len(result['common']))
            self.assertEqual({'example:read'}, set(result['byAction']))
            self.assertEqual('TARGET_CONTRACT_NOT_IMPLEMENTATION_OR_ACCEPTANCE',
                             result['byAction']['example:read'][0]['status'])

    def fixture(self, root):
        runtime = root / 'runtime'
        runtime.mkdir()
        op = {'action': 'example:read', 'resource': 'example', 'executionPoints': ['example.read'],
              'attributes': [{'namespace': 'SUBJECT', 'name': 'id', 'type': 'TEXT'}]}
        for name, data in {'catalog': {'operations': [{'action': op['action'], 'resource': op['resource']}]},
                           'schemas': {'operations': [op]}, 'runtime': {'pid': 123}}.items():
            (runtime / (name + '.json')).write_text(json.dumps(data))
        return runtime, op

    def test_runtime_join_does_not_promote_literals_to_execution_or_budget_proof(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            runtime, _ = self.fixture(root)
            source = root / 'tiny-nested/module/src/main/java/Metadata.java'
            source.parent.mkdir(parents=True)
            source.write_text('String action="example:read"; String point="example.read";')
            result = runtime_freeze(root, runtime)
            op = result['operations'][0]
            self.assertEqual(1, result['counts']['executionPoints'])
            self.assertEqual('UNKNOWN', op['ownerStatus'])
            self.assertEqual('tiny-nested/module', op['sourceReferences']['actionLiteral'][0]['moduleDirectory'])
            self.assertEqual('NOT_REVIEWED', op['review']['authorizationLinearizationPoint']['status'])
            self.assertEqual('REVIEW_REQUIRED_NOT_PASS', result['status'])
            self.assertEqual([], result['existingBudgetReferences'])

    def test_runtime_catalog_drift_and_ambiguous_points_fail_closed(self):
        with tempfile.TemporaryDirectory() as directory:
            runtime, op = self.fixture(Path(directory))
            (runtime / 'catalog.json').write_text('{"operations":[]}')
            with self.assertRaisesRegex(ValueError, 'mismatch'):
                runtime_freeze(Path(directory), runtime)
            (runtime / 'schemas.json').write_text(json.dumps({'operations': [op, {**op, 'action': 'other:read'}]}))
            with self.assertRaisesRegex(ValueError, 'Ambiguous runtime execution point'):
                runtime_freeze(Path(directory), runtime)

    def test_runtime_module_ownership_requires_complete_unique_mapping(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            runtime, _ = self.fixture(root)
            modules = runtime / 'modules.json'
            modules.write_text(json.dumps({'modules': [{'id': 'example', 'actions': ['example:read']}]}))
            self.assertEqual('example', runtime_freeze(root, runtime)['operations'][0]['ownerModule'])
            modules.write_text('{"modules":[]}')
            with self.assertRaisesRegex(ValueError, 'module/action mismatch'):
                runtime_freeze(root, runtime)

    def test_nested_modules_are_included_without_build_or_test_copies(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            sources = [
                'tiny-access-control-web/src/main/java/example/Controller.java',
                'tiny-workflow/tiny-workflow-web/src/main/java/example/Controller.java',
                'tiny-workflow/tiny-workflow-web/target/generated/src/main/java/example/Controller.java',
                'tiny-workflow/tiny-workflow-web/src/test/java/example/Controller.java',
            ]
            for name in sources:
                path = root / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text('@GetMapping public void read() {}')
            result = inventory(root)
            self.assertEqual({'GetMapping': 2}, result['counts'])
            self.assertEqual(sources[:2], [entry['source'] for entry in result['entries']])
            self.assertEqual('SOURCE_TEXT_ONLY', result['evidenceLevel'])


if __name__ == '__main__':
    unittest.main()
