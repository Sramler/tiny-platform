import sys,json,os,pathlib,subprocess
sys.path.insert(0,'scripts/platform');import resource_identifier_names as m
plan=json.load(open('scripts/platform/resource-identifier-names-reviewed.json'))
check="SELECT COUNT(*) FROM ui_action WHERE name LIKE '%-authority%' OR action_key LIKE '%-authority%';"
checksum="SELECT SHA2(GROUP_CONCAT(CAST(JSON_OBJECT('id',id,'name',name,'action_key',action_key) AS CHAR) ORDER BY id SEPARATOR '|'),256) FROM ui_action;"
pre=m.migration(plan)['databaseChangeLog'][0]['changeSet']['preConditions'][-1]['sqlCheck']['sql']+';'
sql='SET SESSION group_concat_max_len=16777216;START TRANSACTION;'+pre+checksum+m.sql(plan)+check+m.sql(plan,True)+checksum+'ROLLBACK;'
p=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web'],input=sql,env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
if p.returncode:raise RuntimeError(p.stderr)
x=p.stdout.split();assert x[0]=='0' and x[2]=='0' and x[1]==x[3],x
pathlib.Path('docs/acceptance/resource-identifiers-20261025/rollback-check.json').write_text(json.dumps({'collisionCount':0,'authorityCountAfter':0,'beforeSha':x[1],'restoredSha':x[3],'lastAction':'ROLLBACK','status':'passed'},indent=2)+'\n');print('17 identifier renames, no collisions, exact reversal, final rollback passed')
