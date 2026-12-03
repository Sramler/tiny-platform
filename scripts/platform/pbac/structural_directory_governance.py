"""Exact reviewed one-row structural path repair; never creates an executable ALLOW."""
import json,re
from mysql_transaction import literal
from authority_snapshot import digest
COLUMNS=('id','tenant_id','resource_level','name','title','path','icon','show_icon','sort','component','redirect','hidden','keep_alive','type','parent_id','enabled','created_by','required_permission_id')
def hidden_flag(value):
    if type(value) is bool:return value
    if type(value) is int and value in (0,1):return bool(value)
    if value=='base64:type16:AA==':return False
    if value=='base64:type16:AQ==':return True
    raise ValueError('Unrecognized original hidden flag encoding')
def apply_locked(tx,review):
    if set(review)!={'kind','directory','parent','requirements','replacementPath','semanticEvidenceSha256'} or review['kind']!='WORKFLOW_STRUCTURAL_DIRECTORY_PATH_REPAIR' or review['replacementPath']!='/process':raise ValueError('Exact reviewed structural repair required')
    original=review['directory'];parent=review['parent']
    if isinstance(original.get('hidden'),str) and tx.query("SELECT DATA_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='menu' AND COLUMN_NAME='hidden'")!=['bit']:raise ValueError('Encoded hidden flag requires actual MySQL BIT column')
    if set(original)!=set(COLUMNS) or original['path']!='' or original['type']!=0 or not original['enabled'] or hidden_flag(original['hidden']) or original['parent_id']!=parent['id'] or parent['path']!='/monitor' or parent['type']!=0 or original['tenant_id']!=parent['tenant_id'] or original['resource_level']!=parent['resource_level']:raise ValueError('Original structural path/parent/scope differs')
    if not isinstance(review['semanticEvidenceSha256'],str) or not re.fullmatch('[a-f0-9]{64}',review['semanticEvidenceSha256']):raise ValueError('Pinned code-owned route evidence required')
    expression=','.join("'%s',`%s`"%(c,c) for c in COLUMNS)
    rows=tx.query('SELECT HEX(JSON_OBJECT('+expression+')) FROM menu WHERE id IN('+literal(original['id'])+','+literal(parent['id'])+') ORDER BY id FOR UPDATE')
    actual={x['id']:x for x in (json.loads(bytes.fromhex(r))for r in rows)}
    if digest(actual.get(original['id']))!=digest(original) or digest(actual.get(parent['id']))!=digest(parent):raise ValueError('Exact current structural rows changed')
    req=tx.query("SELECT HEX(JSON_OBJECT('id',id,'tenant_id',tenant_id,'menu_id',menu_id,'permission_id',permission_id,'requirement_group',requirement_group,'negated',negated,'sort_order',sort_order)) FROM menu_permission_requirement WHERE menu_id IN("+literal(original['id'])+','+literal(parent['id'])+') ORDER BY menu_id,id FOR UPDATE')
    if digest([json.loads(bytes.fromhex(r))for r in req])!=digest(review['requirements']):raise ValueError('Full original grouped structural requirements changed')
    changed=tx.query('UPDATE menu SET path='+literal('/process')+' WHERE id='+literal(original['id'])+" AND BINARY path=BINARY '' AND type=0 AND tenant_id <=> "+literal(original['tenant_id'])+' AND BINARY resource_level=BINARY '+literal(original['resource_level'])+'; SELECT ROW_COUNT()')
    if changed!=['1']:raise ValueError('Structural path CAS failed')
    owner=original['tenant_id'];scope=original['resource_level']
    tx.query("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',"+literal(owner)+','+literal(scope)+','+literal(owner)+",UUID(),1,'pbac-structural-path-repair',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason='pbac-structural-path-repair',updated_at=UTC_TIMESTAMP(6)")
    return {'kind':review['kind'],'before':original,'after':{**original,'path':'/process'},'parent':parent,'requirements':review['requirements'],'semanticEvidenceSha256':review['semanticEvidenceSha256'],'businessAuthorityCreated':False}
