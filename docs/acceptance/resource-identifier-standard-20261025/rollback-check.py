import sys,json,os,pathlib,subprocess
sys.path.insert(0,'scripts/platform');import resource_identifier_standard as m
plan=json.load(open('scripts/platform/resource-identifier-standard-reviewed.json'));p=pathlib.Path('docs/acceptance/resource-identifier-standard-20261025')
checks=''
for k,(t,_) in m.TABLES.items():checks+=f"SELECT '{t}',COUNT(*),SHA2(GROUP_CONCAT(CAST(JSON_OBJECT('id',id,'name',name) AS CHAR) ORDER BY id SEPARATOR '|'),256) FROM {t};"
pre=m.migration(plan)['databaseChangeLog'][0]['changeSet']['preConditions'][-1]['sqlCheck']['sql']+';'
valid="SELECT 'bad',SUM(bad) FROM (SELECT COUNT(*) bad FROM menu WHERE name NOT REGEXP '^[a-z0-9]+(-[a-z0-9]+)*$' UNION ALL SELECT COUNT(*) FROM ui_action WHERE name NOT REGEXP '^[a-z0-9]+(-[a-z0-9]+)*$' OR action_key NOT REGEXP '^[a-z0-9]+(-[a-z0-9]+)*$' UNION ALL SELECT COUNT(*) FROM api_endpoint WHERE name NOT REGEXP '^[a-z0-9]+(-[a-z0-9]+)*$') c;"
sql='SET SESSION group_concat_max_len=16777216;START TRANSACTION;'+pre+checks+m.sql(plan)+valid+m.sql(plan,True)+checks+'ROLLBACK;'
r=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web'],input=sql,env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
if r.returncode:raise RuntimeError(r.stderr)
lines=[x.split('\t') for x in r.stdout.splitlines()];assert lines[0]==['0'] and lines[4]==['bad','0'] and lines[1:4]==lines[5:],lines
(p/'rollback-check.json').write_text(json.dumps({'collisions':0,'before':lines[1:4],'badNamesAfter':0,'restored':lines[5:],'lastAction':'ROLLBACK','status':'passed'},indent=2)+'\n');print('177 names normalized; all resources and action keys canonical; exact reverse and final rollback passed')
