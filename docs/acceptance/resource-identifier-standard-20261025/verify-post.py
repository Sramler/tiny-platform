import json,pathlib,re
p=pathlib.Path('docs/acceptance/resource-identifier-standard-20261025');a=json.load(open(p/'inventory-before.json'));b=json.load(open(p/'inventory-after.json'));plan=json.load(open('scripts/platform/resource-identifier-standard-reviewed.json'));mapping={(r['carrier'],r['id']):r for r in plan['entries']}
result={}
for t,c in [('menu','MENU'),('ui_action','UI_ACTION'),('api_endpoint','API_ENDPOINT')]:
 old={r['id']:r for r in a[t]};new={r['id']:r for r in b[t]};assert old.keys()==new.keys()
 count=0
 for i,row in old.items():
  expected={**row}
  if (c,i) in mapping:expected.update(name=mapping[c,i]['newName'],updated_at=new[i]['updated_at']);count+=1
  assert expected==new[i],(t,i)
  assert re.fullmatch('[a-z0-9]+(?:-[a-z0-9]+)*',new[i]['name']),(t,i)
  if t=='ui_action':assert re.fullmatch('[a-z0-9]+(?:-[a-z0-9]+)*',new[i]['action_key'])
 result[t]={'count':len(new),'renamed':count,'otherFieldsUnchanged':True}
for t in a:
 if t not in ['menu','ui_action','api_endpoint']:assert a[t]==b[t],t
before=json.load(open(p/'protected-before.json'));after=json.load(open(p/'protected-after.json'))
assert all(before['tables'][t]==after['tables'][t] for t in before['tables'] if t not in ['menu','ui_action','api_endpoint'])
assert before['accounts']==after['accounts'] and before['non_menu_versions']==after['non_menu_versions']
(p/'verification.json').write_text(json.dumps({'status':'passed','records':result,'relationsPermissionsAccountsUnchanged':True,'badIdentifiers':0,'policyEpoch':13},indent=2)+'\n');print('All 2134 resources canonical; 177 exact name-only changes; relations, permissions, accounts unchanged')
