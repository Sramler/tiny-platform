#!/usr/bin/env python3
"""Finite identifier normalization. Keeps carrier IDs, business permission codes and relations."""
import json
from pathlib import Path
from resource_display_names import literal as lit
ROOT=Path(__file__).resolve().parents[2]
REASON='475-normalize-presentation-identifiers'

def validate(plan):
 seen=set()
 for r in plan['entries']:
  if set(r)!={'id','tenantId','level','pagePath','oldName','oldActionKey','newName','newActionKey','enabled'}:raise ValueError('Only identifier changes supported')
  if r['id'] in seen or '-authority' in r['newName'] or '-authority' in r['newActionKey']:raise ValueError('Unique canonical identifiers required')
  seen.add(r['id'])
  if not r['newName'] or not r['newActionKey'] or r['oldName']==r['newName']:raise ValueError('An actual bounded rename is required')
  if len(r['newName'])>100 or len(r['newActionKey'])>100:raise ValueError('Identifier too long')
  if r['level'] not in ['PLATFORM','TENANT'] or (r['level']=='PLATFORM' and r['tenantId'] is not None):raise ValueError('Explicit owner required')
 return plan['entries']
def guard(r,reverse=False):
 name=r['newName' if reverse else 'oldName'];key=r['newActionKey' if reverse else 'oldActionKey'];tn='NULL' if r['tenantId'] is None else str(r['tenantId'])
 return f"id={r['id']} AND tenant_id <=> {tn} AND CAST(resource_level AS BINARY)=CAST({lit(r['level'])} AS BINARY) AND CAST(name AS BINARY)=CAST({lit(name)} AS BINARY) AND CAST(action_key AS BINARY)=CAST({lit(key)} AS BINARY) AND CAST(page_path AS BINARY)=CAST({lit(r['pagePath'])} AS BINARY) AND enabled={r['enabled']}"
def sql(plan,reverse=False):
 rows=validate(plan);out=[]
 owners=' UNION '.join('SELECT tenant_id,resource_level FROM ui_action WHERE '+guard(r,reverse) for r in rows)
 out.append("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) SELECT 'MENU_CONFIG',tenant_id,resource_level,tenant_id,UUID(),1,'"+REASON+"',NOW(),NOW() FROM ("+owners+") o GROUP BY tenant_id,resource_level ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason='"+REASON+"',updated_at=NOW();")
 for r in rows:out.append('UPDATE ui_action SET name='+lit(r['oldName' if reverse else 'newName'])+',action_key='+lit(r['oldActionKey' if reverse else 'newActionKey'])+',updated_at=NOW() WHERE '+guard(r,reverse)+';')
 return '\n'.join(out)+'\n'
def migration(plan):
 rows=validate(plan)
 # A target collision halts the entire migration, never merges existing carriers.
 checks=[]
 for r in rows:
  tn='NULL' if r['tenantId'] is None else str(r['tenantId'])
  checks.append(f"SELECT COUNT(*) n FROM ui_action WHERE id<>{r['id']} AND tenant_id <=> {tn} AND resource_level='{r['level']}' AND (CAST(name AS BINARY)=CAST({lit(r['newName'])} AS BINARY) OR (CAST(page_path AS BINARY)=CAST({lit(r['pagePath'])} AS BINARY) AND CAST(action_key AS BINARY)=CAST({lit(r['newActionKey'])} AS BINARY)))")
 return {'databaseChangeLog':[{'changeSet':{'id':REASON,'author':'tiny-platform','runInTransaction':True,'preConditions':[{'onFail':'HALT'},{'onError':'HALT'},{'dbms':{'type':'mysql'}},{'sqlCheck':{'expectedResult':'0','sql':'SELECT SUM(n) FROM ('+' UNION ALL '.join(checks)+') c'}}],'changes':[{'sql':{'splitStatements':True,'sql':sql(plan)}}],'rollback':[{'sql':{'splitStatements':True,'sql':sql(plan,True)}}]}}]}
if __name__=='__main__':
 p=json.loads(Path(__file__).with_name('resource-identifier-names-reviewed.json').read_text());(ROOT/'tiny-platform-boot/src/main/resources/db/changelog/475-normalize-presentation-identifiers.json').write_text(json.dumps(migration(p),ensure_ascii=False,indent=2)+'\n')
