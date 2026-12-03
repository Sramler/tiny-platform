#!/usr/bin/env python3
"""Build frozen reviewed migration manifest; never accesses or writes a database."""
import hashlib,json,pathlib
ROOT=pathlib.Path(__file__).resolve().parents[2]
C=ROOT/'docs/acceptance/resource-action-relations-closure-20261106'
OUT=ROOT/'tiny-platform-migration/src/main/resources/com/tiny/platform/migration/506-api-dependency-classification.json'
def canonical_fixed(value):
 if isinstance(value,str):value=json.loads(value)
 return json.dumps(value,sort_keys=True,separators=(',',':'))
def build():
 capture=json.loads((C/'dependency-live-baseline.json').read_text());baseline=capture['rows']
 original=json.loads((ROOT/'docs/acceptance/resource-action-relations-20261106/after/snapshot.json').read_text())
 original_capture=next(r for r in original if r.get('type')=='capture')
 if any(capture[k]!=original_capture[k] for k in ('database','serverUuid')):raise ValueError('Reviewed deployment drift')
 def requirements(rows,kind,owner):
  return sorted((r['group'],r['permission'],r['negated'],r['sort'],canonical_fixed(r.get('fixed'))) for r in rows if r.get('kind')==kind and r.get('owner')==owner and (r.get('type','req')=='req'))
 bykey={(r['kind'],r['ownerId'],r['apiEndpointId']):r for r in baseline}
 if len(bykey)!=965: raise ValueError('Expected reviewed historical 965 identities')
 rows=[]
 for filename in ['page-classification.json','ui-action-classification.json']:
  for review in json.loads((C/filename).read_text())['rows']:
   key=(review.get('kind',review.get('ownerKind')),review['ownerId'],review['apiEndpointId'])
   row=dict(bykey.pop(key))
   owner=next(r for r in original if r.get('type')==('menu' if key[0]=='MENU' else 'ui') and r['id']==key[1])
   endpoint=next(r for r in original if r.get('type')=='api' and r['id']==key[2])
   for field,old in [('ownerMenuType',owner.get('kind') if key[0]=='MENU' else None),('ownerUiParent',owner.get('parent') if key[0]=='UI_ACTION' else None),('ownerEnabled',owner['enabled']),('endpointEnabled',endpoint['enabled']),('ownerDeclared',owner['declared']),('ownerPath',owner['path']),('ownerParent',owner.get('parent') if key[0]=='MENU' else owner.get('page')),('ownerPresentation',owner.get('presentation') if key[0]=='MENU' else owner.get('kind'))]:
    if row[field]!=old:raise ValueError('Reviewed owner mounting drift '+str(key)+' '+field)
   for field,old in [('ownerScope',review.get('ownerScope',review.get('scope'))),('tenantId',review['tenantId']),('method',review['method']),('uri',review.get('uri',review.get('path')))]:
    if row[field]!=old:raise ValueError('Reviewed identity drift '+str(key)+' '+field)
   for field,old in [('ownerName',review.get('actionKey',review.get('ownerIdentifier'))),('ownerDependencyRevision',review.get('ownerDependencyRevision')),('oldPurpose',review.get('oldPurpose')),('oldAuthorizationRelation',review.get('oldAuthorizationRelation')),('oldBusinessAction',review.get('oldBusinessAction'))]:
    if old is not None and row[field]!=old:raise ValueError('Review drift '+str(key)+' '+field)
   for kind,owner in [(key[0],key[1]),('API',key[2])]:
    if any(r.get('tenant')!=row['tenantId'] for r in capture['requirements'] if r['kind']==kind and r['owner']==owner):raise ValueError('Requirement tenant drift')
    if requirements(original,kind,owner)!=requirements(capture['requirements'],kind,owner):raise ValueError('Reviewed requirements drift '+str((kind,owner)))
   row.update(purpose=review['purpose'],authorizationRelation=review['authorizationRelation'],action=review.get('action',review.get('businessAction')),executionPoint=review['executionPoint'])
   status=review.get('classificationStatus',review.get('status'))
   if status not in ('CONFIRMED','SOURCE_CONFIRMED_NOT_APPLIED','OBSOLETE_HTTP_DEPENDENCY'):raise ValueError(status)
   row['retire']=status=='OBSOLETE_HTTP_DEPENDENCY'
   if row['retire'] and not review.get('archiveConfirmed'):raise ValueError('Unconfirmed archive')
   row['replacement']=review.get('replacement')
   row['reason']=review.get('reason',review.get('rationale'))
   row['sourceEvidence']=[]
   for e in review['sourceEvidence']+review.get('archiveSourceEvidence',[]):
    p=ROOT/e['path'];data=p.read_bytes();text=e.get('text',e.get('excerpt'));line=e['line']
    if hashlib.sha256(data).hexdigest()!=e['sha256'] or text.strip()!=data.decode().splitlines()[line-1].strip():raise ValueError('Source evidence drift: '+str(p))
    row['sourceEvidence'].append(dict(path=e['path'],line=line,text=text,sha256=e['sha256']))
   rows.append(row)
 if bykey:raise ValueError('Missing reviewed rows')
 keys={(r['kind'],r['ownerId'],r['apiEndpointId']) for r in rows}
 for row in rows:
  if row['retire']:
   r=row['replacement']
   if (r['kind'],r['ownerId'],r['apiEndpointId']) not in keys:raise ValueError('Replacement outside reviewed closure')
 if sum(r['retire'] for r in rows)!=4:raise ValueError('Expected exactly four reviewed obsolete edges')
 return {'database':capture['database'],'serverUuid':capture['serverUuid'],'schemaVersion':1,'rows':sorted(rows,key=lambda r:(r['kind'],r['ownerId'],r['apiEndpointId']))}
if __name__=='__main__':
 manifest=build();OUT.write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n');print(f'{len(manifest["rows"])} reviewed rows -> {OUT}')
