import unittest
from atomic_conversion import compile_changes
from authority_snapshot import COLUMNS


class AtomicPlanTest(unittest.TestCase):
    def fixture(self):
        r = {t: [] for t in COLUMNS}
        r['role'] = [{'id': 1, 'tenant_id': 11, 'role_level': 'TENANT', 'enabled': 1}]
        r['permission'] = [dict(id=1,tenant_id=11,permission_code='old:user:view',module_code='user',action_code='view',enabled=1),dict(id=2,tenant_id=11,permission_code='system:user:read',module_code='user',action_code='read',enabled=1)]
        r['role_permission'] = [dict(id=1,tenant_id=11,role_id=1,permission_id=1)]
        c = {'operations': [dict(action='system:user:read',resource='user')]}
        s = {'evidenceLevel':'ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS','operations':[dict(action='system:user:read',resource='user',attributes=[])]}
        g = [dict(sourceRelationId=1,targetAction='system:user:read',conditionDocument='{"kind":"constant","value":true}',semanticEvidenceSha256='a'*64,legacyExecutionBinding=dict(module='owned',accessType='NO_DATA_SCOPE_CONSUMER',conditionId=None,consumerEvidence='Owned legacy no DataScope consumer'))]
        return r,dict(conditions=[],generations=[dict(source_kind='ROLE_PERMISSION',source_id=1,generation=1),dict(source_kind='ROLE_PERMISSION',source_id=2,generation=1)]),c,s,g,[]

    def union_fixture(self):
        import copy,json
        from authority_snapshot import digest
        args=list(self.fixture());args[0]['permission'].append(dict(id=3,tenant_id=11,permission_code='old:second:read',module_code='owned',action_code='read',enabled=1))
        args[0]['role_permission'].append(dict(id=3,tenant_id=11,role_id=1,permission_id=3));args[1]['generations'].append(dict(source_kind='ROLE_PERMISSION',source_id=3,generation=7))
        g=copy.deepcopy(args[4][0]);g.update(sourceRelationId=3,conditionDocument='{"kind":"constant","value":false}');args[4].append(g)
        review=dict(roleId=1,tenantId=11,targetAction='system:user:read',contributions=[dict(sourceRelationId=g['sourceRelationId'],conditionSha256=digest(json.loads(g['conditionDocument']))) for g in args[4]],semanticEvidenceSha256='c'*64)
        return args,review

    def test_source_union_requires_all_exact_reviewed_contributions(self):
        import copy
        args,review=self.union_fixture()
        with self.assertRaisesRegex(ValueError,'separately proven union'):compile_changes(*args)
        selected,groups,_=compile_changes(*args,reviewed_source_unions=[review])
        group=next(iter(groups.values()));self.assertEqual(group['sources'],[1,3]);self.assertEqual(group['condition']['kind'],'all');self.assertEqual(len(group['condition']['conditions']),3)
        for field in ('tenantId','roleId','targetAction'):
            bad=copy.deepcopy(review);bad[field]=99 if field!='targetAction' else 'system:wrong:read'
            with self.assertRaises(ValueError):compile_changes(*args,reviewed_source_unions=[bad])
        for contributions in (review['contributions'][:1],[dict(sourceRelationId=1,conditionSha256='0'*64),review['contributions'][1]]):
            bad=copy.deepcopy(review);bad['contributions']=contributions
            with self.assertRaises(ValueError):compile_changes(*args,reviewed_source_unions=[bad])

    def test_reviewed_union_still_preserves_each_original_native_constraint(self):
        args,review=self.union_fixture();args[1]['conditions']=[dict(role_permission_id=1,condition_document='{"kind":"constant","value":false}',revision=9)]
        with self.assertRaisesRegex(ValueError,'constraint lost'):compile_changes(*args,reviewed_source_unions=[review])

    def test_disabled_original_permission_cannot_resurrect_as_target_allow(self):
        args=self.fixture();args[0]['permission'][0]['enabled']=0
        with self.assertRaisesRegex(ValueError,'Disabled original permission'):compile_changes(*args)

    def test_finite_native_target(self):
        selected,groups,_ = compile_changes(*self.fixture())
        self.assertEqual(selected, {1:{1}})
        self.assertEqual(len(groups),1)

    def test_unknown_existing_grant_rejected(self):
        args=self.fixture();args[0]['role_permission'].append(dict(id=2,tenant_id=11,role_id=1,permission_id=2))
        with self.assertRaisesRegex(ValueError,'Unknown existing'):compile_changes(*args)

    def test_partial_permission_rejected(self):
        args=self.fixture();args[0]['role_permission'].append(dict(id=2,tenant_id=11,role_id=1,permission_id=1))
        with self.assertRaisesRegex(ValueError,'Partial'):compile_changes(*args)

    def test_original_false_not_widened(self):
        args=self.fixture();args[1]['conditions']=[dict(role_permission_id=1,condition_document='{"kind":"constant","value":false}',revision=1)]
        with self.assertRaisesRegex(ValueError,'constraint lost'):compile_changes(*args)

    def test_cross_scope_rejected(self):
        args=self.fixture();args[4][0]['targetAction']='platform:user:read';args[2]['operations'][0]['action']='platform:user:read';args[3]['operations'][0]['action']='platform:user:read'
        with self.assertRaisesRegex(ValueError,'Cross-scope'):compile_changes(*args)

    def test_read_range_not_attached_to_write(self):
        args=self.fixture()
        for row in (args[0]['permission'][1],):row['permission_code']='system:user:profile:update'
        for operation in (args[2]['operations'][0],args[3]['operations'][0]):operation['action']='system:user:profile:update'
        args[4][0]['targetAction']='system:user:profile:update'
        args[4][0]['legacyExecutionBinding']['accessType']='READ'
        with self.assertRaisesRegex(ValueError,'READ range'):compile_changes(*args)

    def test_missing_read_tuple_cannot_become_all(self):
        args=self.fixture();args[4][0]['legacyExecutionBinding']['accessType']='READ'
        with self.assertRaisesRegex(ValueError,'SELF'):compile_changes(*args)

    def test_foreign_condition_tuple_rejected(self):
        args=self.fixture();args[0]['role_data_scope']=[dict(id=1,role_id=99,tenant_id=11,module='owned',access_type='READ',scope_type='ALL')]
        args[4][0]['legacyExecutionBinding'].update(accessType='READ',conditionId=1)
        with self.assertRaisesRegex(ValueError,'another source'):compile_changes(*args)

    def test_duplicate_json_predicate_rejected(self):
        args=self.fixture();args[4][0]['conditionDocument']='{"kind":"constant","value":false,"value":true}'
        with self.assertRaisesRegex(ValueError,'Duplicate native JSON'):compile_changes(*args)

    def test_retirement_has_no_allow(self):
        args=list(self.fixture());args[4]=[];args[5]=[dict(permissionId=1,sourceRelationIds=[1],dispositionSha256='b'*64)]
        _,groups,retired=compile_changes(*args)
        self.assertFalse(groups);self.assertEqual(set(retired),{1})

    def test_mixed_valid_and_wrong_scope_edges_retire_without_losing_valid_source(self):
        args=list(self.fixture())
        args[0]['role'].append(dict(id=9,tenant_id=22,role_level='TENANT',enabled=1))
        args[0]['role_permission'].append(dict(id=9,tenant_id=22,role_id=9,permission_id=1))
        args[1]['generations'].append(dict(source_kind='ROLE_PERMISSION',source_id=9,generation=1))
        args[5]=[dict(permissionId=1,sourceRelationIds=[9],dispositionSha256='b'*64)]
        selected,groups,retired=compile_changes(*args)
        self.assertEqual(selected[1],{1,9})
        self.assertEqual(next(iter(groups.values()))['sources'],[1])
        self.assertEqual(retired[1]['sourceRelationIds'],[9])

    def test_same_edge_cannot_be_both_allow_and_retired(self):
        args=list(self.fixture());args[5]=[dict(permissionId=1,sourceRelationIds=[1],dispositionSha256='b'*64)]
        with self.assertRaisesRegex(ValueError,'without ALLOW'):compile_changes(*args)

if __name__ == '__main__':unittest.main()
