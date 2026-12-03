import copy
import json
import unittest

from authority_snapshot import COLUMNS, compare, digest, parse_snapshot, snapshot_sql


def capture(rows=None):
    lines = ['__table__\t%s\tInnoDB' % table for table in COLUMNS]
    for table, records in (rows or {}).items():
        lines += [table + '\t' + json.dumps(row).encode().hex() for row in records]
    return ('\n'.join(lines) + '\n__snapshot_complete__\n').encode()


def row(table, **values):
    return {**dict.fromkeys(COLUMNS[table]), 'id': 1, **values}


class AuthoritySnapshotTest(unittest.TestCase):
    def test_empty_tables_are_explicit_not_absent(self):
        result = parse_snapshot(capture())
        self.assertEqual(set(COLUMNS), set(result['relations']))
        self.assertFalse(result['cutoverReady'])
        self.assertTrue(compare(result, result)['sourceUnchanged'])

    def test_transport_preserves_literals_and_large_ids(self):
        record = row('permission', id=9223372036854775806, permission_code='反斜\\引号"\t\n')
        result = parse_snapshot(capture({'permission': [record]}))
        self.assertEqual(record, result['relations']['permission'][0])

    def test_partial_or_nontransactional_snapshot_rejected(self):
        for data in [capture().replace(b'__snapshot_complete__\n', b''),
                     capture().replace(b'__table__\tpermission\tInnoDB\n', b''),
                     capture().replace(b'InnoDB', b'MyISAM', 1)]:
            with self.subTest(data=data), self.assertRaises(ValueError):
                parse_snapshot(data)

    def test_duplicate_identity_and_unexpected_column_rejected(self):
        record = row('role_permission')
        for records in [[record, record], [{**record, 'password': 'never-export'}]]:
            with self.assertRaises(ValueError):
                parse_snapshot(capture({'role_permission': records}))

    def test_expiry_scope_and_revocation_drift_never_report_equal(self):
        source = row('role_assignment', end_time='2026-10-01 00:00:00', scope_type='TENANT', scope_id=1)
        before = parse_snapshot(capture({'role_assignment': [source]}))
        for changed in [[], [{**source, 'end_time': None}], [{**source, 'scope_id': 2}]]:
            with self.subTest(changed=changed):
                result = compare(before, parse_snapshot(capture({'role_assignment': changed})))
                self.assertFalse(result['sourceUnchanged'])
                self.assertFalse(result['cutoverReady'])
                self.assertNotIn('principal_id', json.dumps(result))

    def test_digest_tampering_and_missing_relation_rejected(self):
        before = parse_snapshot(capture())
        after = copy.deepcopy(before)
        after['relations']['role_permission'].append(row('role_permission'))
        with self.assertRaises(ValueError):
            compare(before, after)
        del after['relations']['user_unit']
        after['sourceSha256'] = digest(after['relations'])
        with self.assertRaises(ValueError):
            compare(before, after)

    def test_other_environment_is_not_comparable(self):
        before = parse_snapshot(capture())
        before.update(environment='standard_cluster', database='tiny_platform')
        after = {**before, 'environment': 'local'}
        with self.assertRaises(ValueError):
            compare(before, after)

    def test_rehashed_offline_snapshot_cannot_bypass_identity_validation(self):
        for identity in (True, '1', 0, -1, 9223372036854775808):
            with self.subTest(identity=identity):
                snapshot = parse_snapshot(capture())
                snapshot['relations']['role_permission'] = [row('role_permission', id=identity)]
                snapshot['sourceSha256'] = digest(snapshot['relations'])
                with self.assertRaises(ValueError):
                    compare(snapshot, snapshot)
                with self.assertRaises(ValueError):
                    parse_snapshot(capture({'role_permission': [row('role_permission', id=identity)]}))

    def test_rehashed_wrong_relation_shape_and_boolean_schema_are_rejected(self):
        for invalid in ({'schemaVersion': True}, {'relations': None},
                        {'relation_rows': {}}, {'relation_rows': [None]}):
            snapshot = parse_snapshot(capture())
            if 'relation_rows' in invalid:
                snapshot['relations']['role_permission'] = invalid['relation_rows']
            else:
                snapshot.update(invalid)
            snapshot['sourceSha256'] = digest(snapshot['relations'])
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                compare(snapshot, snapshot)

    def test_single_readonly_snapshot_and_fixed_columns(self):
        sql = snapshot_sql("tp_pbac_owned")
        self.assertEqual(1, sql.count('START TRANSACTION'))
        self.assertIn('WITH CONSISTENT SNAPSHOT, READ ONLY', sql)
        self.assertNotIn('SELECT *', sql)
        self.assertNotIn('FOR UPDATE', sql)


if __name__ == '__main__':
    unittest.main()
