"""Read-only inventory. Different objects are review items, never auto-granted or merged."""
import argparse,json,collections,pathlib
p=argparse.ArgumentParser();p.add_argument('snapshot');p.add_argument('output');args=p.parse_args()
rows=json.loads(pathlib.Path(args.snapshot).read_text());permissions={r['id']:r for r in rows if r['type']=='permission'};definitions={r['action']:r for r in rows if r['type']=='definition'}
requirements=collections.defaultdict(list)
for r in rows:
 if r['type']=='req':requirements[(r['kind'],r['owner'])].append(r)
result=[]
for node in rows:
 if node['type'] not in ('menu','ui') or not node['enabled']:continue
 kind='MENU' if node['type']=='menu' else 'UI_ACTION';groups=collections.defaultdict(list)
 for r in requirements[(kind,node['id'])]:groups[r['group']].append(r)
 for group,reqs in groups.items():
  actions=[];missing=[]
  for r in reqs:
   if r['negated'] or r['fixed']:continue
   permission=permissions.get(r['permission']);definition=definitions.get(permission['action']) if permission else None
   if not permission or not permission['enabled'] or not definition:missing.append(r['permission']);continue
   actions.append({'permissionId':r['permission'],'action':permission['action'],'resource':definition['resource']})
  objects=sorted({a['resource'] for a in actions})
  status='missing-definition' if missing else 'explicit-alternative' if len(groups)>1 or any(r['negated'] for r in reqs) else 'cross-object-mapping-required' if len(objects)>1 else 'same-object-schema-review' if len(actions)>1 else 'single-action' if actions else 'fixed-or-structural'
  result.append({'key':f"{kind}:{node['id']}",'title':node['title'],'scope':node['scope'],'tenant':node['tenant'],'group':group,'status':status,'actions':actions,'missing':missing})
output={'source':str(pathlib.Path(args.snapshot)),'capture':next(r for r in rows if r['type']=='capture'),'note':'Snapshot structure only; same-object does not prove attribute mappings or live authorization. No automatic grants.','counts':dict(collections.Counter(r['status'] for r in result)),'functions':result}
pathlib.Path(args.output).write_text(json.dumps(output,ensure_ascii=False,indent=2)+'\n');print(json.dumps(output['counts']))
