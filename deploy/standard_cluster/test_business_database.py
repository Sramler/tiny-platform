import copy
import json
import unittest
from business_database import resolve_business_database

class Cluster:
    def __init__(self):
        self.deployment={'metadata':{'namespace':'tiny-platform','uid':'owned-deployment','resourceVersion':'1'},
            'spec':{'template':{'spec':{'containers':[{'name':'app','env':[{'name':'SPRING_DATASOURCE_URL',
            'value':'jdbc:mysql://mysql:3306/tiny_web?useSSL=false'}]}]}}}}
    def k(self,*args):
        assert args==('get','deployment','tiny-platform','-o','json')
        return json.dumps(self.deployment).encode()

class BusinessDatabaseTest(unittest.TestCase):
    def test_live_database_is_authoritative(self):
        binding=resolve_business_database(Cluster())
        self.assertEqual('tiny_web',binding['database'])
        self.assertEqual(64,len(binding['sourceDigest']))
    def test_wrong_historical_database_is_rejected(self):
        with self.assertRaises(ValueError):resolve_business_database(Cluster(),'tiny_platform')
    def test_different_sql_host_is_rejected(self):
        c=Cluster();c.deployment['spec']['template']['spec']['containers'][0]['env'][0]['value']='jdbc:mysql://other:3306/tiny_web'
        with self.assertRaises(ValueError):resolve_business_database(c)
    def test_secret_reference_is_not_read(self):
        c=Cluster();c.deployment['spec']['template']['spec']['containers'][0]['env'][0]={'name':'SPRING_DATASOURCE_URL','valueFrom':{'secretKeyRef':{'name':'not-read','key':'url'}}}
        with self.assertRaises(ValueError):resolve_business_database(c)
    def test_missing_identity_is_rejected(self):
        c=Cluster();del c.deployment['metadata']['uid']
        with self.assertRaises(ValueError):resolve_business_database(c)
    def test_unrelated_resource_version_does_not_change_identity_digest(self):
        c=Cluster();first=resolve_business_database(c);c.deployment['metadata']['resourceVersion']='2';second=resolve_business_database(c)
        self.assertEqual(first['sourceDigest'],second['sourceDigest'])
        self.assertNotEqual(first['resourceVersion'],second['resourceVersion'])

    def test_runtime_timezone_change_invalidates_source_binding(self):
        c=Cluster();first=resolve_business_database(c)
        c.deployment['spec']['template']['spec']['containers'][0]['env'][0]['value']+='&serverTimezone=UTC'
        second=resolve_business_database(c)
        self.assertEqual(first['database'],second['database'])
        self.assertNotEqual(first['sourceDigest'],second['sourceDigest'])
        self.assertNotEqual(first['datasourceValueSha256'],second['datasourceValueSha256'])
        self.assertNotIn('jdbc:mysql:',json.dumps(second))

if __name__=='__main__':unittest.main()
