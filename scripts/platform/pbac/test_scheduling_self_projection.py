import unittest,json
from scheduling_self_projection import self_condition

class SchedulingSelfProjectionTest(unittest.TestCase):
    def setUp(self):
        self.ownership={'subjects':[{'id':7,'username':'old_owner'},{'id':8,'username':'peer_owner'}], 'relations':{'scheduling_task':[{'id':101,'tenant_id':21,'created_by':'old_owner'},{'id':102,'tenant_id':21,'created_by':'peer_owner'},{'id':103,'tenant_id':22,'created_by':'old_owner'},{'id':104,'tenant_id':21,'created_by':None}]}}
        self.attrs={'SUBJECT.id':'TEXT','RESOURCE.id':'TEXT','RESOURCE.createdBy':'TEXT'}
    def test_actor_and_owner_literal_and_finite_id_are_all_required(self):
        condition=self_condition(self.ownership,21,'scheduling-task',self.attrs,'scheduling:task:list','tenant.scheduling.task.list')
        self.assertEqual(condition['conditions'][0]['kind'],'same')
        branches=condition['conditions'][1:]
        self.assertEqual(len(branches),2)
        self.assertEqual([[v['expected']['value'] for v in b['conditions']] for b in branches],[['7','old_owner','101'],['8','peer_owner','102']])
        self.assertNotIn('103',json.dumps(condition));self.assertNotIn('104',json.dumps(condition))
    def test_runtime_or_detail_resource_cannot_be_projected(self):
        with self.assertRaises(ValueError):self_condition(self.ownership,21,'scheduling-runtime',self.attrs,'scheduling:task:list','tenant.scheduling.task.list')
    def test_detail_action_with_identical_resource_still_cannot_borrow_read_tuple(self):
        with self.assertRaises(ValueError):self_condition(self.ownership,21,'scheduling-task',self.attrs,'scheduling:task:read','tenant.scheduling.task.read')
    def test_owner_schema_must_be_actual_declared_text_contract(self):
        with self.assertRaises(ValueError):self_condition(self.ownership,21,'scheduling-task',{'SUBJECT.id':'TEXT','RESOURCE.id':'TEXT'},'scheduling:task:list','tenant.scheduling.task.list')
    def test_ambiguous_subject_name_rejected(self):
        self.ownership['subjects'][1]['username']='old_owner'
        with self.assertRaises(ValueError):self_condition(self.ownership,21,'scheduling-task',self.attrs,'scheduling:task:list','tenant.scheduling.task.list')

if __name__=='__main__':unittest.main()
