#!/usr/bin/env python3
"""Exact reviewed carrier-name migration. Never normalize permission codes or execution points."""
import json,re
from pathlib import Path
from resource_display_names import literal as lit
ROOT=Path(__file__).resolve().parents[2]
REASON='476-unified-resource-identifiers'
TABLES={'MENU':('menu','path'),'UI_ACTION':('ui_action','page_path'),'API_ENDPOINT':('api_endpoint','uri')}
PATTERN=re.compile(r'[a-z0-9]+(?:-[a-z0-9]+)*\Z')
def normalize(s):
 return re.sub('[^a-z0-9]+','-',re.sub(r'([a-z0-9])([A-Z])',r'\1-\2',s).lower()).strip('-')
def validate(plan):
 if plan.get('schemaVersion')!=1 or not plan.get('entries'):raise ValueError('Finite reviewed migration required')
 seen=set()
 for r in plan['entries']:
  if set(r)!={'carrier','id','tenantId','level','oldName','newName','path','method'}:raise ValueError('Only carrier name matching fields allowed')
  if r['carrier'] not in TABLES or (r['carrier'],r['id']) in seen:raise ValueError('Explicit unique carrier identity required')
  if r['level'] not in ('PLATFORM','TENANT') or r['level']=='PLATFORM' and r['tenantId'] is not None:raise ValueError('Exact scope required')
  if not r['newName'] or len(r['newName'])>100 or not PATTERN.fullmatch(r['newName']) or r['newName']!=normalize(r['oldName']) or r['oldName']==r['newName']:raise ValueError('Exact reviewed canonical spelling required')
  seen.add((r['carrier'],r['id']))
 return plan['entries']
def eq(a,b):return 'CAST('+a+' AS BINARY)=CAST('+b+' AS BINARY)'
def guard(r,reverse=False):
 _,path=TABLES[r['carrier']];owner='NULL' if r['tenantId'] is None else str(r['tenantId'])
 s=f"id={r['id']} AND tenant_id <=> {owner} AND "+eq('resource_level',lit(r['level']))+' AND '+eq('name',lit(r['newName' if reverse else 'oldName']))+' AND '+eq(path,lit(r['path']))
 if r['carrier']=='API_ENDPOINT':s+=' AND '+eq('method',lit(r['method']))
 return s

def sql(plan,reverse=False):
 rows=validate(plan);parts=[]
 owners=['SELECT tenant_id,resource_level FROM '+TABLES[r['carrier']][0]+' WHERE '+guard(r,reverse) for r in rows if r['carrier']!='API_ENDPOINT']
 if owners:
  parts.append("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) SELECT 'MENU_CONFIG',tenant_id,resource_level,tenant_id,UUID(),1,'"+REASON+"',NOW(),NOW() FROM ("+' UNION '.join(owners)+") changed WHERE resource_level='PLATFORM' OR tenant_id IS NOT NULL GROUP BY tenant_id,resource_level ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason='"+REASON+"',updated_at=NOW();")
 for r in rows:parts.append('UPDATE '+TABLES[r['carrier']][0]+' SET name='+lit(r['oldName' if reverse else 'newName'])+',updated_at=NOW() WHERE '+guard(r,reverse)+';')
 return '\n'.join(parts)+'\n'
def migration(plan):
 rows=validate(plan);checks=[]
 for r in rows:
  owner='NULL' if r['tenantId'] is None else str(r['tenantId'])
  checks.append(f"SELECT COUNT(*) n FROM {TABLES[r['carrier']][0]} WHERE id<>{r['id']} AND tenant_id <=> {owner} AND "+eq('resource_level',lit(r['level']))+' AND '+eq('name',lit(r['newName'])))
 return {'databaseChangeLog':[{'changeSet':{'id':REASON,'author':'tiny-platform','runInTransaction':True,'preConditions':[{'onFail':'HALT'},{'onError':'HALT'},{'dbms':{'type':'mysql'}},{'sqlCheck':{'expectedResult':'0','sql':'SELECT SUM(n) FROM ('+' UNION ALL '.join(checks)+') collisions'}}],'changes':[{'sql':{'splitStatements':True,'sql':sql(plan)}}],'rollback':[{'sql':{'splitStatements':True,'sql':sql(plan,True)}}]}}]}
if __name__=='__main__':
 p=json.loads(Path(__file__).with_name('resource-identifier-standard-reviewed.json').read_text());(ROOT/'tiny-platform-boot/src/main/resources/db/changelog/476-unified-resource-identifiers.json').write_text(json.dumps(migration(p),ensure_ascii=False,indent=2)+'\n')
