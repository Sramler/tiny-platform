import unittest
from atomic_conversion import validate_target_fence


class CutoverTargetFenceTest(unittest.TestCase):
    def setUp(self):
        self.binding = dict(database='tiny_web', namespace='tiny-standard', deploymentUid='deployment-actual', sourceDigest='a'*64, serverUuid='mysql-actual')
        self.plan = dict(environment='standard_cluster', schemaVersion=3, businessDeployment=self.binding.copy(), policyFence=dict(epoch=0, documentSha256=None))

    def test_actual_target_and_operational_callback_required(self):
        calls=[]
        self.assertTrue(validate_target_fence('tiny_web', self.plan, self.binding, lambda:calls.append(True)))
        self.assertEqual(calls,[True])
        with self.assertRaises(ValueError):validate_target_fence('tiny_web',self.plan,self.binding,None)

    def test_identical_source_does_not_make_other_database_valid(self):
        with self.assertRaises(ValueError):validate_target_fence('tiny_platform',self.plan,self.binding,lambda:None)

    def test_deployment_or_physical_server_swap_rejected(self):
        for key in ('deploymentUid','serverUuid','sourceDigest'):
            wrong={**self.binding,key:'wrong'}
            with self.assertRaises(ValueError):validate_target_fence('tiny_web',self.plan,wrong,lambda:None)

    def test_head_zero_digest_and_positive_head_missing_digest_rejected(self):
        for fence in (dict(epoch=0,documentSha256='a'*64),dict(epoch=1,documentSha256=None)):
            with self.assertRaises(ValueError):validate_target_fence('tiny_web',{**self.plan,'policyFence':fence},self.binding,lambda:None)

    def test_legacy_plan_not_accepted_on_business_database(self):
        with self.assertRaises(ValueError):validate_target_fence('tiny_web',{**self.plan,'schemaVersion':2},self.binding,lambda:None)
        self.assertFalse(validate_target_fence('tp_pbac_'+'a'*32,dict(environment='owned-mysql',schemaVersion=2),None,None))


if __name__=='__main__':unittest.main()
