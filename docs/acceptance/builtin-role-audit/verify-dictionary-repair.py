#!/usr/bin/env python3
"""Read-only preflight or deployed migration verification against actual tiny_web."""
import argparse,json,pathlib,subprocess,os,sys,tempfile,hashlib
p=pathlib.Path(__file__).resolve().parent
ap=argparse.ArgumentParser();ap.add_argument('phase',choices=['pre','post']);ap.add_argument('--output',type=pathlib.Path);args=ap.parse_args()
env=os.environ.copy();env['MYSQL_PWD']=env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD') or env.get('MYSQL_PASSWORD','')
def read(sql):
 r=subprocess.run(['mysql','-h127.0.0.1','-u',env.get('DB_USER','root'),'--default-character-set=utf8mb4','--batch','--raw','--skip-column-names','tiny_web','-e',sql],env=env,text=True,capture_output=True)
 if r.returncode:raise RuntimeError(r.stderr)
 return r.stdout.strip()
checks=[]
def record(name,ok,actual=None,expected=None):checks.append({'check':name,'passed':bool(ok),'actual':actual,'expected':expected})
if args.phase=='pre':
 migration=json.loads((p.parents[2]/'tiny-platform-boot/src/main/resources/db/changelog/493-tenant-dictionary-presentation-lineage.yaml').read_text())
 conditions=[c['sqlCheck'] for entry in migration['databaseChangeLog'] for c in entry['changeSet'].get('preConditions',[]) if 'sqlCheck' in c]
 for i,c in enumerate(conditions):
  # Receipt DDL is the first formal changeSet. Before its creation no receipt can exist.
  if 'FROM role_navigation_lineage_receipt' in c['sql'] and read("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='role_navigation_lineage_receipt'")=='0':
   actual='0'
  else: actual=read(c['sql'])
  record('precondition-'+str(i+1),actual==str(c['expectedResult']),actual,str(c['expectedResult']))
else:
 baseline=json.loads((p/'inventory-snapshot.json').read_text())
 with tempfile.TemporaryDirectory(prefix='builtin-role-493-readback-') as d:
  subprocess.run([sys.executable,str(p/'collect-inventory.py'),'--output-dir',d],check=True,capture_output=True,text=True)
  after=json.loads((pathlib.Path(d)/'inventory-snapshot.json').read_text())
 def normalized(items):return sorted(json.dumps(x,sort_keys=True,ensure_ascii=False) for x in items)
 for key in ['roles','assignments','inheritance','bindings']:
  record(key+'-unchanged',normalized(baseline[key])==normalized(after[key]),len(after[key]),len(baseline[key]))
 def selected(data):return {(x['role_id'],x['carrier_type'],x['carrier_id']) for x in data['navigation']}
 before_nav=selected(baseline);after_nav=selected(after)
 removed={(21,'UI_ACTION',i) for i in [64,66,68,70]};added={(21,'UI_ACTION',i) for i in [5818,5819,5820,5821,9438,9439]}
 record('exact-navigation-removals',before_nav-after_nav==removed,sorted(before_nav-after_nav),sorted(removed))
 record('exact-navigation-additions',after_nav-before_nav==added,sorted(after_nav-before_nav),sorted(added))
 record('other-25-role-navigation-unchanged',{x for x in before_nav if x[0]!=21}=={x for x in after_nav if x[0]!=21})
 for name,sql,expected in [
  ('role21-revision','SELECT revision FROM role_navigation_revision WHERE role_id=21','16'),
  ('retired-still-disabled','SELECT COUNT(*) FROM ui_action WHERE id IN(64,66,68,70) AND enabled=FALSE','4'),
  ('receipt-before-snapshot',"SELECT COUNT(*) FROM role_navigation_lineage_receipt WHERE repair_id='tenant-dictionary-presentation-493' AND role_id=21 AND prior_revision=15 AND result_revision=16 AND JSON_LENGTH(JSON_EXTRACT(original_document,'$.selected'))=46 AND JSON_LENGTH(JSON_EXTRACT(replacement_document,'$.replacements'))=4 AND JSON_LENGTH(JSON_EXTRACT(replacement_document,'$.requiredPresentationContainers'))=2",'1'),
  ('real-liquibase','SELECT COUNT(*) FROM databasechangelog WHERE id IN(\'493-role-navigation-lineage-receipt\',\'493-tenant-dictionary-presentation-lineage\') AND EXECTYPE=\'EXECUTED\'','2'),
  ('scope-version','SELECT COUNT(*) FROM runtime_version_signal WHERE version_domain=\'MENU_CONFIG\' AND scope_type=\'TENANT\' AND tenant_id=1 AND scope_id=1 AND reason IN(\'TENANT_DICTIONARY_PRESENTATION_493\',\'NUMBERING_PRESENTATION_CLOSURE_494\')','1')]:
  actual=read(sql);record(name,actual==expected,actual,expected)
result={'phase':args.phase,'passed':all(x['passed'] for x in checks),'checks':checks}
if args.output:args.output.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
print(json.dumps(result,ensure_ascii=False,indent=2));sys.exit(0 if result['passed'] else 1)
