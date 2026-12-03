import unittest
from first_policy_publication import finite_subjects, publish
from unittest.mock import patch
from live_cutover_authority import build_authority

class FiniteFirstPolicyTest(unittest.TestCase):
    def equal(self,user):return {'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':str(user)}}
    def test_explicit_subject_union_is_finite(self):
        self.assertEqual(finite_subjects({'kind':'any','conditions':[self.equal(7),self.equal(9)]}),{'7','9'})
    def test_true_branch_cannot_make_default_allow(self):
        self.assertIsNone(finite_subjects({'kind':'any','conditions':[self.equal(7),{'kind':'constant','value':True}]}))
    def test_all_retains_mandatory_subject_bound(self):
        self.assertEqual(finite_subjects({'kind':'all','conditions':[{'kind':'constant','value':True},self.equal(7)]}),{'7'})
    def test_negation_is_not_finite_subject_authority(self):
        self.assertIsNone(finite_subjects({'kind':'not','condition':self.equal(7)}))
    def test_malformed_subject_ids_rejected(self):
        for value in ('0','01','-1','9223372036854775808'):
            with self.assertRaises(ValueError):finite_subjects(self.equal(value))
class FirstPublicationOperationalFenceTest(unittest.TestCase):
    def test_live_publish_cannot_use_app_only_callback(self):
        intent={'database':'tiny_web','environment':'standard_cluster','namespace':'tiny-platform','deploymentUid':'owned-uid'}
        binding={k:intent[k] for k in ('database','namespace','deploymentUid')}
        with patch('first_policy_publication.MysqlTransaction') as transport:
            with self.assertRaisesRegex(ValueError,'all-writer/session'):
                publish('tiny_web',intent,b'',{}, {},binding,lambda:None)
            transport.assert_not_called()

    def test_publication_and_conversion_tickets_are_not_interchangeable(self):
        freeze={'kind':'PBAC_WRITERS_FROZEN','writersDrained':True}
        for selected,ticket in (
            ('PBAC_FIRST_RELEASE_CHANGE_TICKET','PBAC_AUTHORITY_CONVERSION_CHANGE_TICKET'),
            ('PBAC_AUTHORITY_CONVERSION_CHANGE_TICKET','PBAC_FIRST_RELEASE_CHANGE_TICKET')):
            with self.assertRaisesRegex(ValueError,'exact offline maintenance'):
                build_authority('tiny_web',freeze,{'kind':ticket,'approved':True},ticket_kind=selected)
        with self.assertRaisesRegex(ValueError,'Supported exact maintenance'):
            build_authority('tiny_web',freeze,{},ticket_kind='UNREVIEWED_OPERATION')

if __name__=='__main__':unittest.main()
