import sys,json,subprocess,os,pathlib
sys.path.insert(0,'scripts/platform')
import resource_authority_retirement as m
plan=json.loads(pathlib.Path('scripts/platform/resource-authority-retirement-reviewed.json').read_text())
checks="SELECT 'remaining',COUNT(*) FROM ui_action WHERE id IN(80,81,346,347,592,593,594,595,596,597,598,599,653,654,655,656,657,658,659,660); SELECT 'archived',COUNT(*) FROM resource_lineage_repair_receipt WHERE reason='"+m.REASON+"';"
checksum="SELECT 'exact',SHA2(GROUP_CONCAT(CAST("+m.definition()+" AS CHAR) ORDER BY u.id SEPARATOR '|'),256) FROM ui_action u; SELECT 'req',SHA2(GROUP_CONCAT(CAST(JSON_OBJECT('tenant',tenant_id,'id',ui_action_id,'g',requirement_group,'s',sort_order,'p',permission_id,'n',negated,'c',created_at,'u',updated_at) AS CHAR) ORDER BY ui_action_id,permission_id,requirement_group,sort_order SEPARATOR '|'),256) FROM ui_action_permission_requirement;"
sql='SET SESSION group_concat_max_len=16777216; START TRANSACTION;'+checksum+m.sql(plan)+checks+m.rollback()+checksum+checks+'ROLLBACK;'
p=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web'],input=sql,env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
if p.returncode:raise RuntimeError(p.stderr)
lines=[x.split('\t') for x in p.stdout.splitlines()]
assert lines[2:4]==[['remaining','0'],['archived','20']],lines
assert lines[:2]==lines[4:6],lines
assert lines[6:]==[['remaining','20'],['archived','20']],lines
pathlib.Path('docs/acceptance/authority-carrier-consolidation-20261025/rollback-check.json').write_text(json.dumps({'rows':lines,'finalAction':'ROLLBACK','status':'passed'},indent=2)+'\n')
print('Archived 20; restored exact definitions and requirements; final ROLLBACK passed')
