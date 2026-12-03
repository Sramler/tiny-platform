import sys,json,subprocess,os,pathlib
sys.path.insert(0,'scripts/platform');import resource_authority_retirement as m
plan=json.load(open('scripts/platform/resource-authority-retirement-reviewed.json'))
r=next(r for r in plan['entries'] if r['level']=='PLATFORM' and r['name']=='menu-create-authority')
count="SELECT COUNT(*) FROM ui_action u WHERE "+m.guard(r)+';'
sql='START TRANSACTION;'+count+"SAVEPOINT before_mutation; UPDATE ui_action SET enabled=1 WHERE id=653;"+count+"ROLLBACK TO SAVEPOINT before_mutation; UPDATE ui_action_permission_requirement SET negated=1 WHERE ui_action_id=653;"+count+"ROLLBACK TO SAVEPOINT before_mutation; UPDATE ui_action SET enabled=0 WHERE id=9440;"+count+"ROLLBACK TO SAVEPOINT before_mutation; DELETE FROM ui_action_api_dependency WHERE ui_action_id=9440;"+count+"ROLLBACK TO SAVEPOINT before_mutation; UPDATE ui_action SET page_path='/unreviewed' WHERE id=653;"+count+'ROLLBACK;'
p=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web'],input=sql,env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
if p.returncode:raise RuntimeError(p.stderr)
assert p.stdout.split()==['1','0','0','0','0','0'],p.stdout
pathlib.Path('docs/acceptance/authority-carrier-consolidation-20261025/negative-guard-check.json').write_text(json.dumps({'baseline':1,'enabledSource':0,'negatedRequirement':0,'disabledSuccessor':0,'missingSuccessorApis':0,'changedSourcePath':0,'finalAction':'ROLLBACK','status':'passed'},indent=2)+'\n')
print('Five actual-DB drift exclusions passed; final ROLLBACK')
