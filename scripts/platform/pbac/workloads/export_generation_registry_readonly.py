"""Actual tiny_web read-only registry export. No credential output, writes or fallback registry."""
import importlib.util,json,pathlib,sys
ROOT=pathlib.Path(__file__).resolve().parents[4]
spec=importlib.util.spec_from_file_location('readonly',ROOT/'docs/acceptance/workload-source-governance-20261116/finite-approved-20261117/read_assignments.py');helper=importlib.util.module_from_spec(spec);spec.loader.exec_module(helper)
def export():
 rows=helper.read("""SELECT JSON_OBJECT('database',DATABASE(),'serverUuid',@@server_uuid,'head',(SELECT JSON_OBJECT('revision',revision,'digest',digest,'enabled',enabled) FROM operation_configuration_head WHERE id=1),'definitions',(SELECT JSON_ARRAYAGG(JSON_OBJECT('action',action,'resourceType',resource_type,'attributes',attribute_document,'revision',revision,'tenantTemplateAllowed',tenant_template_allowed,'fieldCapabilities',field_capabilities_document)) FROM operation_definition),'bindings',(SELECT JSON_ARRAYAGG(JSON_OBJECT('executionPoint',execution_point,'action',action,'revision',revision)) FROM operation_execution_binding))""")
 if len(rows)!=1:raise ValueError('Exact one current configuration required')
 value=json.loads(rows[0][0])
 if value['database']!='tiny_web' or value['serverUuid']!='dc67ad14-9914-11f0-8286-9863279b9310':raise ValueError('Wrong actual database')
 return value
if __name__=='__main__':
 out=pathlib.Path(sys.argv[1])
 with out.open('x') as f:out.chmod(0o600);json.dump(export(),f,ensure_ascii=False,indent=2)
 print('Read-only registry export written; no authorization issued')
