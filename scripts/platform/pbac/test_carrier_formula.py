import unittest
from carrier_formula import project

class FormulaTests(unittest.TestCase):
    def test_positive_composite_preserves_and(self):
        p=project([[{'permissionId':1,'negated':False}]],{1:['a','b']})
        self.assertEqual(p['groups'],[[{'action':'a','negated':False},{'action':'b','negated':False}]])
    def test_negative_composite_distributes_without_flattening(self):
        p=project([[{'permissionId':1,'negated':True},{'permissionId':2,'negated':False}]],{1:['a','b'],2:['c']})
        self.assertEqual(len(p['groups']),2)
        self.assertTrue(all({'action':'c','negated':False} in g for g in p['groups']))
    def test_retirement_cannot_make_public(self):
        self.assertEqual(project([[{'permissionId':1,'negated':False}]],{1:[]})['disposition'],'FALSE_DISABLE_REQUIRED')
        self.assertEqual(project([[{'permissionId':1,'negated':True}]],{1:[]})['disposition'],'TRUE_REQUIRES_EXPLICIT_REVIEW')
    def test_unknown_and_empty_block(self):
        for groups,mapping in [([],{}),([[]],{}),([[{'permissionId':1,'negated':False}]],{})]:
            with self.assertRaises(ValueError):project(groups,mapping)
    def test_budget_and_contradiction(self):
        with self.assertRaises(ValueError):project([[{'permissionId':1,'negated':True}]],{1:['a','b']},max_groups=1)
        self.assertEqual(project([[{'permissionId':1,'negated':True},{'permissionId':2,'negated':False}]],{1:['a'],2:['a']})['disposition'],'FALSE_DISABLE_REQUIRED')
if __name__=='__main__':unittest.main()
