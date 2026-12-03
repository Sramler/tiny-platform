import importlib.util, pathlib, unittest
DIR=pathlib.Path(__file__).parent
spec=importlib.util.spec_from_file_location('metrics',DIR/'measure_http.py'); metrics=importlib.util.module_from_spec(spec); spec.loader.exec_module(metrics)
class MeasurementContract(unittest.TestCase):
    def test_nearest_rank_preserves_tail(self):
        self.assertEqual(95,metrics.quantile(list(range(1,101)),.95))
        self.assertEqual(99,metrics.quantile(list(range(1,101)),.99))
        self.assertIsNone(metrics.quantile([],.99))
    def test_tenant_isolation_and_security_oracle(self):
        rows=[{'tenant':'A','latencyMs':100,'status':403,'expected':True},{'tenant':'B','latencyMs':2,'status':200,'expected':False}]
        report=metrics.report(rows,2)
        self.assertEqual(100,report['A']['p99Ms']); self.assertEqual(2,report['B']['p99Ms'])
        self.assertEqual(0,report['A']['unexpectedStatus']); self.assertEqual(1,report['B']['unexpectedStatus'])
        self.assertIsNone(report['A']['sqlCount'])
if __name__=='__main__': unittest.main()
