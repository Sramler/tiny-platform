"""Old offline writers cannot claim success after source activation migration."""
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path[:0] = [str(ROOT), str(ROOT / 'human-self'), str(ROOT / 'policy-governance426')]
import human_self_entitlement
import human_policy_governance


class RetiredSourceWritersTest(unittest.TestCase):
    def test_new_model_rejected_before_any_mutation_or_plan_processing(self):
        for module in (human_self_entitlement, human_policy_governance):
            with self.subTest(module=module.__name__):
                class Transaction:
                    def __init__(self):
                        self.queries = []
                    def query(self, sql):
                        self.queries.append(sql)
                        if not sql.startswith('SELECT COUNT(*) FROM information_schema.tables'):
                            raise AssertionError('Unexpected SQL before retirement guard')
                        return ['1']
                tx = Transaction()
                with self.assertRaisesRegex(ValueError, 'retired'):
                    module.apply(tx, {}, {}, {}, {}, None)
                self.assertEqual(len(tx.queries), 1)


if __name__ == '__main__':
    unittest.main()
