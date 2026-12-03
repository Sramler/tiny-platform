import os,subprocess,json,pathlib
res=[]
for sql in ["UPDATE resource_carrier_archive SET reason=reason WHERE carrier_namespace='ui_action' AND carrier_id=333", "DELETE FROM resource_carrier_archive WHERE carrier_namespace='ui_action' AND carrier_id=333"]:
 r=subprocess.run(['mysql','--protocol=TCP','--batch','--raw','--skip-column-names','-h',os.environ['DB_HOST'],'-P',os.getenv('DB_PORT','3306'),'-u',os.environ['DB_USER'],'tiny_web'],input='START TRANSACTION;'+sql+';ROLLBACK;',env={**os.environ,'MYSQL_PWD':os.environ['DB_PASSWORD']},capture_output=True,text=True)
 assert r.returncode and '45000' in r.stderr and 'immutable' in r.stderr,r.stderr
 res.append({'operation':sql.split()[0],'rejected':True,'sqlState':'45000'})
pathlib.Path('docs/acceptance/retired-carriers-completion-20261025/immutable-archive-check.json').write_text(json.dumps(res,indent=2)+'\n');print('Actual UPDATE and DELETE both rejected by immutable archive triggers')
