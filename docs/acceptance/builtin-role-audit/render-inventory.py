#!/usr/bin/env python3
# Pure local evidence renderer; no database writes or network access.
import json,csv,collections,pathlib,hashlib
p=pathlib.Path(__file__).resolve().parent;s=json.loads((p/'inventory-snapshot.json').read_text());rs={r['id']:r for r in s['roles']}
def both(v):return False if False in v else None if None in v else True
def either(v):return True if True in v else None if None in v else False
def judge(x,subject):
 if not x:return None
 k=x.get('kind')
 if k=='constant':return x.get('value')
 if k=='all':return both([judge(y,subject) for y in x['conditions']])
 if k=='any':return either([judge(y,subject) for y in x['conditions']])
 if k=='not':
  y=judge(x['condition'],subject);return None if y is None else not y
 if k=='equal' and x.get('attribute')=={'namespace':'SUBJECT','name':'id'}:return x['expected']=={'kind':'text','value':str(subject)}
 return None
with (p/'assignment-boundaries.tsv').open('w') as f:
 w=csv.writer(f,delimiter='\t');w.writerow(['assignment_id','role_id','principal_id','status','scope_matches_role','active_no_end','source_proven','source_absent','subject_definitely_excluded','subject_not_excluded_object_pending'])
 for a in s['assignments']:
  r=rs[a['role_id']];bs=[b for b in s['bindings'] if b['role_id']==r['id']];good=[b for b in bs if b['integrity']==['MATCHED']]
  matches=a['scope_type']==r['role_level'] and a['tenant_id']==r['tenant_id'] and a['scope_id']==r['tenant_id']
  excluded=0
  for b in good:
   allows=b['authorization'].get('allowPolicies',[])
   v=both([judge(b['condition_parsed'],a['principal_id']),either([judge(x['condition'],a['principal_id']) for x in allows]) if allows else True])
   excluded+=v is False
  w.writerow([a['id'],r['id'],a['principal_id'],a['status'],matches,a['status']=='ACTIVE' and a['end_time'] is None,len(good),len(bs)-len(good),excluded,len(good)-excluded])
with (p/'permission-sources.tsv').open('w') as f:
 w=csv.writer(f,delimiter='\t');w.writerow(['role_id','binding_id','permission_id','action','resource_type','integrity','provenance','receipt_id','condition_revision','condition_sha256','authorization_sha256'])
 for b in s['bindings']:
  a=b['source'] or {};w.writerow([b['role_id'],b['id'],b['permission_id'],b['action'],b['resource_type'],','.join(b['integrity']),a.get('provenance_kind',''),a.get('receipt_id',''),b['condition_revision'],a.get('condition_sha256',''),a.get('authorization_sha256','')])
protected={k:s[k] for k in ['roles','assignments','inheritance','bindings']}
(p/'protected-inventory-sha256.txt').write_text(hashlib.sha256(json.dumps(protected,sort_keys=True,ensure_ascii=False,separators=(',',':')).encode()).hexdigest()+'\n')
lines=['# 内置角色职责与授权来源核查','',f"只读快照：{s['metadata']['snapshot_at']}，实际数据库 `{s['metadata']['database']}`。以 `role.builtin=TRUE` 为唯一入选条件，不按 ROLE_ 名称前缀推定内置。本轮共 26 个角色：平台 9、租户 17；直接权限绑定 830、展示选择 297、角色分配 17，无涉及内置角色的继承边。",'', '## 来源与数据范围','', '830 条绑定中，765 条按运行时 `JdbcSourceAuthorizationStore.current` 的字段语义核对通过：绑定/条件世代、条件修订、条件与授权文档 SHA-256、不可变回执全字段、scope/action/resource 及文档内部目标均一致。65 条缺少当前生效来源，未激活或补权。全部动作有当前执行点、权限定义启用。来源完整不等于某主体对某对象允许；当前账号资格、精确作用域、来源中的主体限制、对象范围和显式拒绝仍需最终 PEP。','', '完整未经扁平化的条件及来源允许文档见 [inventory-snapshot.json](inventory-snapshot.json)，逐绑定索引见 [permission-sources.tsv](permission-sources.tsv)。不同来源的动作和条件不得分开求并集。','', '|角色|作用域|绑定/完整证明/缺证明|展示数|分配数|职责核查|','|---|---|---:|---:|---:|---|']
notes={5:'租户系统管理员；已有42项受条件限制来源，无当前分配，不能按管理说明补齐其余功能。',21:'default租户管理；156项均有来源，受主体与对象范围限制。',683:'tenant3管理员；82项来源，不能复制default的156项作为补权依据。',1040:'平台超级管理员；“全部权限”文案不是真实允许范围，8项workflow仍未激活。',1050:'平台控制面管理员；168项证明、8项workflow未激活，另有已撤销与限定主体分配。',1396:'代码称租户管理员，但真实作用域PLATFORM且无分配；不能迁到TENANT或照名称赋权。',1397:'tenant7历史管理员；41项无生效证明、无分配，不激活、不归档其有效引用。',2018:'产品审批职责说明；4项workflow启动绑定未激活，启动不等于审批，当前不能认定可履职。',2019:'运营复核职责说明；1项workflow启动未激活，当前不能认定可履职。',2020:'安全审批职责说明；3项workflow启动未激活，不等于安全审批权。',4089:'旧账号本人基线角色；6项来源及1481分配仍存在，与现有效账号自服务基线重叠，但未证明可删除，不做撤销。',4091:'独立角色治理审批；12项有来源，description固定近期TOTP文案过时，执行以显式安全配置及凭据协议为准，不改受管定义。'}
for r in s['roles']:
 bs=[b for b in s['bindings'] if b['role_id']==r['id']];matched=sum(b['integrity']==['MATCHED'] for b in bs)
 lines.append(f"|{r['id']} `{r['code']}`|{r['role_level']} {r['tenant_id'] or ''}|{len(bs)}/{matched}/{len(bs)-matched}|{sum(n['role_id']==r['id'] for n in s['navigation'])}|{sum(a['role_id']==r['id'] for a in s['assignments'])}|{notes.get(r['id'],'只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。')}|")
lines+=['','## 真实缺口与本轮不变边界','','- 65项缺证明分布：1040=8、1050=8、1397=41、2018=4、2019=1、2020=3。与[历史逐来源追溯](../grant-policy-convergence-20261027/inactive-source-migration-review.md)一致：24项平台workflow为PRESERVE_PHASE_ONLY，41项tenant7不在首份有限主体允许映射。存在转换谱系不等于已批准生效，不重复激活。','- 14个角色零业务绑定；包含平台审计员和租户用户/只读/运营/开发者等。其名称描述无法作为补权授权；“缺少符合职责的正式业务授权”独立列出，实际责任范围需要产品/治理确认。','- 分配338/339把PLATFORM角色1040挂在TENANT1主体1/1299名下。是历史错域引用，不能算作平台有效使用者，不能用它跨域允许。分配1077已REVOKED。逐分配见 [assignment-boundaries.tsv](assignment-boundaries.tsv)。','- 来源经常保留显式SUBJECT.id集合。同一角色被分配给新增主体，不等于历史有限主体来源对该主体生效。静态表只确定排除或保留对象待判，绝不把UNKNOWN算为ALLOW。','- 1040“全部权限”、1396租户职责与PLATFORM域、2018–2020“审批”与workflow启动绑定、4091固定TOTP文案均属职责说明漂移。本轮不改受管角色定义、不根据文案扩大权限。','- 4089仍有有效分配及6项正式来源。当前本人资料/TOTP/密码状态由账号自服务基线实现，不依赖角色有效期；这可以证明旧角色不应成为本人功能前置，但不能直接证明可撤销全部旧来源。清理需逐动作历史用途和显式治理，当前保留。','','## 证据边界','','本子项只有只读数据/代码审计，未修改角色、账号、来源或配置。缺乏某角色有效本人会话时，不将其他管理员会话的访问结果视为该角色的实际验收。页面/接口/撤权验收另见主记录。', '']
(p/'role-sources-review.md').write_text('\n'.join(lines))
