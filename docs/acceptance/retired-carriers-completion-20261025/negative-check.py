import os,sys,subprocess,pathlib,json
sys.path.insert(0,'scripts/platform');import resource_carrier_archive as m
plan=json.load(open('scripts/platform/resource-retired-carriers-reviewed.json'));r=next(r for r in plan['entries'] if r['namespace']=='ui_action' and r['source']['id']==333)
s=m.structure()[0].replace('CREATE TABLE','CREATE TEMPORARY TABLE',1)+'START TRANSACTION;'
count='SELECT COUNT(*) FROM ui_action o WHERE '+m.guard(r)+';'
s+=count+'SAVEPOINT p; UPDATE ui_action SET enabled=1 WHERE id=333;'+count+'ROLLBACK TO SAVEPOINT p; UPDATE ui_action_permission_requirement SET negated=1 WHERE ui_action_id=333;'+count+'ROLLBACK TO SAVEPOINT p; UPDATE ui_action SET parent_ui_action_id=333 WHERE id=9687;'+count+'ROLLBACK TO SAVEPOINT p; UPDATE ui_action SET enabled=0 WHERE id=9436;'+count+'ROLLBACK TO SAVEPOINT p;'+"INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id) VALUES(333,40);"+count+'ROLLBACK TO SAVEPOINT p;ROLLBACK;'
p=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web'],input=s,env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
if p.returncode:raise RuntimeError(p.stderr)
assert p.stdout.split()==['1','0','0','0','0','0'],p.stdout
pathlib.Path('docs/acceptance/retired-carriers-completion-20261025/negative-check.json').write_text(json.dumps({'baseline':1,'enabledSource':0,'changedRequirement':0,'newChild':0,'missingReplacement':0,'newApiDependency':0,'lastAction':'ROLLBACK','status':'passed'},indent=2)+'\n');print('Five actual drift exclusions passed; final ROLLBACK')
