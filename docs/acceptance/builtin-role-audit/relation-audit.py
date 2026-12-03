from pathlib import Path
import json,csv,re,sys,collections as C
D=Path(sys.argv[2]) if len(sys.argv)>2 else Path(__file__).resolve().parent;D.mkdir(parents=True,exist_ok=True)
X=[json.loads(x) for x in open(sys.argv[1])]
def t(k):return [x for x in X if x['type']==k]
def group(xs,f):
 d=C.defaultdict(list)
 for x in xs:d[f(x)].append(x)
 return d
roles={x['id']:x for x in t('role')};owners={(k,x['id']):x for k,typ in [('MENU','menu'),('UI_ACTION','ui')] for x in t(typ)}
apis={x['id']:x for x in t('api')};perms={x['id']:x for x in t('permission')};ops={x['point']:x for x in t('operation')}
grants=group(t('grant'),lambda x:x['role']);edges=group(t('edge'),lambda x:(x['kind'],x['owner']));req=group(t('req'),lambda x:(x['kind'],x['owner']));rp=group(t('rolePermission'),lambda x:x['role'])
def shape(s):return re.sub(r'\{[^/{}]+\}','{}',s)
bindings=group(t('binding'),lambda x:(x['method'],shape(x['path'])))
def same(a,b):return a['scope']==b['scope'] and a['tenant']==b['tenant']
def chain(key):
 seen=set();out=[];err=[]
 while key:
  if key in seen:err.append('CYCLE:'+str(key));break
  seen.add(key);n=owners.get(key)
  if not n:err.append('MISSING:'+str(key));break
  out.append(key)
  if key[0]=='MENU':key=('MENU',n['parent']) if n['parent'] else None
  else:key=('UI_ACTION',n['parent']) if n['parent'] else ('MENU',n['page']) if n['page'] else None
 return list(reversed(out)),err
def join(xs):return '|'.join(str(x) for x in sorted(set(xs)))
def label(k):return f'{k[0]}:{k[1]}'
def j(x):return json.dumps(x,ensure_ascii=False,separators=(',',':'))
def write(name,headers,rows):
 with open(D/name,'w') as f:
  w=csv.writer(f,delimiter='\t',lineterminator='\n');w.writerow(headers);w.writerows(rows)
rows=[];erows=[];srows=[];findings=[];actionRows=[]
for rid,role in sorted(roles.items()):
 selected={(x['kind'],x['id']) for x in grants[rid]};roleperm={x['permission'] for x in rp[rid]};allapis=set();allpts=set();allacts=set();issues=[];empty=[];direct=0;edgecount=0
 for key in sorted(selected):
  n=owners.get(key);path,problem=chain(key)
  if not n:
   issues+=problem;findings.append({'role':rid,'entry':label(key),'issues':problem});continue
  if not same(role,n):problem.append('CROSS_SCOPE_ENTRY')
  if not n['enabled']:problem.append('DISABLED_ENTRY')
  for ancestor in path:
   if ancestor not in selected:problem.append('UNSELECTED_ANCESTOR:'+label(ancestor))
   if not same(role,owners[ancestor]):problem.append('CROSS_SCOPE_ANCESTOR:'+label(ancestor))
   if not owners[ancestor]['enabled']:problem.append('DISABLED_ANCESTOR:'+label(ancestor))
  ds=edges[key];direct+=bool(ds);edgecount+=len(ds)
  if not ds:empty.append(label(key))
  pts=set();actions=set();apiids=set();edgeErrors=[]
  for e in ds:
   aid=e['api'];a=apis.get(aid);err=[];bs=[];point='';action='';resource=''
   if not a:err.append('MISSING_API')
   else:
    if not same(n,a):err.append('CROSS_SCOPE_API')
    if not a['enabled']:err.append('DISABLED_API')
    bs=[b for b in bindings[(a['method'],shape(a['path']))] if b['scope'] in (role['scope'],'PLATFORM_OR_TENANT')]
    if len(bs)!=1:err.append('BINDING_COUNT:'+str(len(bs)))
    else:
     point=bs[0]['platformPoint' if role['scope']=='PLATFORM' else 'tenantPoint']
     if not point:err.append('MISSING_SCOPE_EXECUTION')
     elif point not in ops:err.append('MISSING_EXECUTION_POINT')
     else:
      op=ops[point];action=op['action'];resource=op['resourceType']
      if not resource:err.append('MISSING_OPERATION_DEFINITION')
      pts.add(point);actions.add(action)
    apiids.add(aid)
   edgeErrors+=err
   erows.append([rid,role['code'],label(key),aid,e['usage'],a['method'] if a else '',a['path'] if a else '',j([b['id'] for b in bs]),point,action,resource,join(err) or 'OK'])
  allapis|=apiids;allpts|=pts;allacts|=actions
  accesses=[]
  for q in sorted(req[key],key=lambda x:(x['group'],x['sort'],x['permission'])):
   p=perms.get(q['permission']);accesses.append(dict(group=q['group'],sort=q['sort'],negated=q['negated'],permission=q['permission'],action=p['action'] if p else None,enabled=p['enabled'] if p else None,directRoleBinding=q['permission'] in roleperm,fixed=q['fixed']))
  for action in actions:
   ids=[p['id'] for p in perms.values() if p['action']==action]
   actionRows.append([rid,label(key),action,join(ids),join(set(ids)&roleperm),'DIRECT_BINDING' if set(ids)&roleperm else 'NO_DIRECT_BINDING_REQUIRES_SOURCE_BASELINE_REVIEW'])
  problem+=edgeErrors
  rows.append([rid,role['code'],role['scope'],role['tenant'],label(key),n['name'],n['title'].replace('\n',' '),n.get('path'),n['enabled'],' > '.join(map(label,path)),join(problem) or 'OK',j(accesses),len(ds),join(apiids),join(pts),join(actions),n['declared']])
  if problem:findings.append({'role':rid,'entry':label(key),'issues':problem});issues+=problem
 srows.append([rid,role['code'],role['scope'],role['tenant'],len(selected),sum(k[0]=='MENU' for k in selected),sum(k[0]=='UI_ACTION' for k in selected),direct,edgecount,len(allapis),len(allpts),len(allacts),len(issues),join(empty)])
write('entry-relations.tsv',['角色ID','角色编码','作用域','租户','载体','资源标识','名称','路由','启用','完整父链','结构与执行校验','访问要求_保留分组与否定','关联数','API_ID','执行点','动作','已声明依赖'],rows)
write('entry-api-executions.tsv',['角色ID','角色编码','入口','API_ID','关联用途','方法','路径','部署绑定ID','执行点','业务动作','对象类型','检查结果'],erows)
write('entry-role-summary.tsv',['角色ID','角色编码','作用域','租户','展示选择数','MENU数','UI_ACTION数','有直接API入口数','边数','API数','执行点数','动作数','结构错误数','空直接依赖入口'],srows)
write('entry-action-source-links.tsv',['角色ID','入口','动作','权限ID','角色直接绑定的权限ID','核对范围'],actionRows)
(D/'relation-findings.json').write_text(j({'capture':t('capture')[0],'roleCount':len(roles),'entries':len(rows),'edges':len(erows),'findings':findings})+'\n')
print('roles',len(roles),'entries',len(rows),'edges',len(erows),'findings',len(findings))
for r in srows:print(r[:13])
for f in findings:print(f)
