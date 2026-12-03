#!/usr/bin/env python3
"""Read-only local deployment evidence. No credentials are written or printed."""
import argparse, json, os, pathlib, subprocess

parser=argparse.ArgumentParser()
parser.add_argument('phase',choices=['before','after'])
parser.add_argument('--migration',choices=['495','496'],default='495')
args=parser.parse_args()
env=os.environ.copy()
env['MYSQL_PWD']=env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD') or env.get('MYSQL_PASSWORD','')
def read(sql):
    result=subprocess.run(['mysql','-h127.0.0.1','-u',env.get('DB_USER','root'),'-N','-B','--raw','tiny_web','-e',sql],env=env,text=True,capture_output=True,check=True)
    return [json.loads(line) for line in result.stdout.splitlines() if line]
points="'demo.usage.native.platform.read','demo.usage.native.platform.update','demo.usage.native.tenant.read','demo.usage.native.tenant.update'"
if args.migration=='496': points="'demo.usage.native.platform.create','demo.usage.native.tenant.create'"
actions=f"SELECT DISTINCT action FROM operation_execution_binding WHERE execution_point IN({points})"
snapshot={
    'deployment':read("SELECT JSON_OBJECT('database',DATABASE(),'serverUuid',@@server_uuid,'at',NOW())")[0],
    'head':read("SELECT JSON_OBJECT('revision',revision,'digest',digest) FROM operation_configuration_head WHERE id=1")[0],
    'counts':read("SELECT JSON_OBJECT('users',(SELECT COUNT(*) FROM user),'roles',(SELECT COUNT(*) FROM role),'bindings',(SELECT COUNT(*) FROM role_permission),'sources',(SELECT COUNT(*) FROM pbac_source_authorization),'assignments',(SELECT COUNT(*) FROM role_assignment),'policy',(SELECT epoch FROM pbac_policy_head WHERE id=1))")[0],
    'bindings':read(f"SELECT JSON_OBJECT('point',execution_point,'action',action) FROM operation_execution_binding WHERE action IN({actions}) ORDER BY execution_point"),
    'sources':read(f"SELECT JSON_OBJECT('binding',role_permission_id,'receipt',receipt_id,'conditionRevision',condition_revision,'conditionDigest',condition_sha256,'bindingGeneration',binding_generation,'conditionGeneration',condition_generation,'document',authorization_document,'digest',authorization_sha256,'scope',scope_kind,'scopeId',scope_id,'action',action) FROM pbac_source_authorization WHERE action IN({actions}) ORDER BY role_permission_id"),
    'receipts':read(f"SELECT JSON_OBJECT('receipt',receipt_id,'document',authorization_document,'digest',authorization_sha256) FROM pbac_source_authorization_receipt WHERE action IN({actions}) ORDER BY receipt_id"),
}
if snapshot['deployment']['database']!='tiny_web': raise RuntimeError('Wrong database')
prefix='delivery' if args.migration=='495' else 'create-fields'
output=pathlib.Path(__file__).parent/f'{prefix}-{args.phase}'
output.mkdir(exist_ok=True)
(output/'field-migration.json').write_text(json.dumps(snapshot,ensure_ascii=False,indent=2)+'\n')
if args.phase=='after':
    before=json.loads((output.parent/f'{prefix}-before/field-migration.json').read_text())
    assert before['counts']==snapshot['counts'], 'Protected row counts changed'
    assert before['deployment']['serverUuid']==snapshot['deployment']['serverUuid']
    assert before['bindings']==snapshot['bindings']
    assert snapshot['head']['revision']==before['head']['revision']+1
    receipts={r['receipt']:r for r in snapshot['receipts']}
    assert all(receipts.get(r['receipt'])==r for r in before['receipts']), 'Historical receipt changed'
    prior={s['binding']:s for s in before['sources']}
    assert set(prior)=={s['binding'] for s in snapshot['sources']}, 'Source activated or removed'
    for source in snapshot['sources']:
        old=prior[source['binding']]
        for key in ['conditionRevision','conditionDigest','bindingGeneration','conditionGeneration','scope','scopeId','action']:
            assert source[key]==old[key], (source['binding'],key)
        original=json.loads(old['document']);current=json.loads(source['document'])
        assert source['receipt']!=old['receipt']
        assert current.pop('id')==source['receipt'];original.pop('id')
        fields=current.pop('fieldRules');assert current==original
        assert len(fields['readable'])==(0 if args.migration=='496' else 36)
        assert len(fields['writable'])==(36 if source['action'].endswith((':update',':create')) else 0)
    print('PASS: same bindings, sources, conditions and old receipts; explicit successor fields verified')
else: print(f"Baseline recorded: {len(snapshot['sources'])} affected sources")
