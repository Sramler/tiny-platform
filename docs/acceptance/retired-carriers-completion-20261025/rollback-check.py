import sys,os,subprocess,json,pathlib
sys.path.insert(0,'scripts/platform');import resource_carrier_archive as m
p=pathlib.Path('docs/acceptance/retired-carriers-completion-20261025');plan=json.load(open('scripts/platform/resource-retired-carriers-reviewed.json'))
checksum=''
for t in m.NAMES:
 for tab in (t,t+'_permission_requirement'):
  checksum+=f"SELECT '{tab}',COUNT(*),SHA2(GROUP_CONCAT(CAST("+m.obj(tab,'o')+f" AS CHAR) ORDER BY o.id SEPARATOR '|'),256) FROM {tab} o;"
check="SELECT carrier_namespace,COUNT(*) FROM resource_carrier_archive GROUP BY carrier_namespace ORDER BY carrier_namespace;"
creation=m.structure()[0].replace('CREATE TABLE','CREATE TEMPORARY TABLE',1)
sql='SET SESSION group_concat_max_len=16777216;'+creation+'START TRANSACTION;'+checksum+m.sql(plan)+check+m.rollback()+checksum+'ROLLBACK;'
r=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web'],input=sql,env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
if r.returncode:raise RuntimeError(r.stderr)
lines=[z.split('\t') for z in r.stdout.splitlines()]
assert lines[6:9]==[['api_endpoint','264'],['menu','22'],['ui_action','114']],lines[6:9]
assert lines[:6]==lines[9:],(lines[:6],lines[9:])
(p/'rollback-check.json').write_text(json.dumps({'before':lines[:6],'archived':lines[6:9],'restored':lines[9:],'lastAction':'ROLLBACK','archiveTable':'TEMPORARY shadow table only','status':'passed'},indent=2)+'\n');print('400 archives and exact restoration of all six tables passed; transaction rolled back')
