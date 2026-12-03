#!/usr/bin/env python3
"""Read-only source audit; rebuild the 102 MENU edge classifications from frozen evidence."""
import collections
import hashlib
import json
import pathlib
import re
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[3]
OUT = pathlib.Path(__file__).resolve().parent
SNAPSHOT = ROOT / 'docs/acceptance/resource-action-relations-20261106/after/snapshot.json'
UI = 'tiny-platform-ui/packages/'
WF = 'tiny-workflow/tiny-workflow-ui/src/'
SC = 'tiny-scheduling/tiny-scheduling-ui/src/'
NU = 'tiny-numbering/tiny-numbering-ui/src/'

def evidence(path, needle):
    file = ROOT / path
    lines = file.read_text().splitlines()
    matches = [(i, line.strip()) for i, line in enumerate(lines, 1) if needle in line]
    assert matches, (path, needle)
    i, line = matches[0]
    return dict(path=path, line=i, excerpt=line, sha256=hashlib.sha256(file.read_bytes()).hexdigest())

def ui(package, path):
    return UI + package + '-ui/src/' + path

catalogue = {}
def register(path, purpose, rationale, api, api_needle, page, page_needle, extra=()):
    catalogue[path] = dict(purpose=purpose, rationale=rationale,
                           evidence=[evidence(api, api_needle), evidence(page, page_needle)] +
                           [evidence(p, n) for p, n in extra])

register('/sys/roles', 'EXECUTE', '角色页加载、搜索和分页的主体角色目录读取。',
         ui('access-control','api/role.ts'), "request.get('/sys/roles',", ui('access-control','pages/role/role.vue'), 'await roleList(params)')
register('/sys/menus', 'EXECUTE', '菜单管理表格的主体列表读取。',
         ui('access-control','api/menu.ts'), "request.get('/sys/menus',", ui('access-control','pages/menu/Menu.vue'), 'await menuList(params)')
register('/sys/menus/parent/{parentId}', 'EXECUTE', '菜单树展开时读取子层级，属于同一菜单目录查询。',
         ui('access-control','api/menu.ts'), 'request.get(`/sys/menus/parent/', ui('access-control','pages/menu/Menu.vue'), 'await getMenusByParentId(recordId)')
register('/sys/users', 'EXECUTE', '租户用户页主体列表读取；页面明确拒绝平台作用域。',
         ui('identity','api/user.ts'), "request.get<PageResponse<ScopedUserSummary>>('/sys/users',", ui('identity','pages/user/user.vue'), 'await userList(params)')
for path, api_name, page, call in [
    ('deployments','DeploymentPage','Deployment','deploymentApi.getDeployments('),
    ('definitions','DefinitionPage','Definition','processApi.getProcessDefinitions('),
    ('instances','InstancePage','Instance','instanceApi.getProcessInstances('),
    ('history/instances','HistoryPage<HistoricInstance>','Instance','historyApi.getHistoricInstances('),
    ('tasks','TaskPage','Task','taskApi.getTasks('),
]:
    register('/process/'+path, 'EXECUTE', '流程页面所选列表模式的主体业务查询；历史实例与运行实例仍是独立后端动作。',
             WF+'api/process.ts', "('/process/"+path+"',", WF+'pages/'+page+'.vue', 'await '+call)
for scope in ['sys','platform']:
    register('/'+scope+'/export/tasks', 'EXECUTE', '导出任务页主体任务列表，作用域由显式 platform 参数决定。',
             ui('export','api/export.ts'), 'listTasks: (platform: boolean)', ui('export','pages/export/ExportTask.vue'), 'await exportApi.listTasks(platform.value)',
             [(ui('export','api/export.ts'), "return platform ? '/platform/export/tasks'")])
register('/demo/export-usage', 'EXECUTE', '导出演示数据表主体列表；view/edit 目的参数仍由已有控制逻辑决定。',
         ui('export','api/demoExportUsage.ts'), "request.get('/demo/export-usage',", ui('export','pages/export/testData.vue'), 'await demoExportUsageList(params)')
for resource, page, call in [('chains','Chain','chainList(params)'),('tasks','Task','taskList(params)')]:
    register('/sys/scheduling/'+resource, 'EXECUTE', '调度定义页主体列表读取，完整保留原作用域与来源检查。',
             SC+'api/scheduling.ts', "const context = schedulingReadContext('"+resource+"')", SC+'pages/'+page+'.vue', 'await '+call,
             [(SC+'api/scheduling.ts', "return { path: `${platform ? '/platform' : '/sys'}/scheduling/${resource}`")])
for path in ['/scheduling/chain/runs','/scheduling/chain/{chainId}/runs']:
    register(path, 'EXECUTE', '运行历史表根据是否选择任务链查询全列表或单链列表；两者是同一运行列表业务动作。',
             SC+'api/scheduling.ts', "return runtimeRead(chainId == null ? '/scheduling/chain/runs'", SC+'pages/ChainHistory.vue', 'await getChainRuns(effectiveChainId.value, params)')
register('/sys/scheduling/audits','EXECUTE','调度审计页主体列表查询。',
         SC+'api/scheduling.ts','const res = await request.get(scope.path,',SC+'pages/Audit.vue','await auditList(')
for prefix, domain in [('/dict/','tenant'),('/platform/dict/','platform')]:
    for resource, page, call in [('types','dictType','getPlatformDictTypeList(params) : await getDictTypeList(params)'),('items','dictItem','getPlatformDictItemList(params) : await getDictItemList(params)')]:
        register(prefix+resource,'EXECUTE','字典页对应类型/字典项页签主体列表；父页面的 OR 分组不转成共同必需动作。',
                 ui('dict','api/dict.ts'), "request.get('"+prefix+resource+"',", ui('dict','pages/dict/'+page+'.vue'),call)
register('/dict/types/current','REFERENCE_QUERY','字典项页筛选和表单选择所用的可见字典类型候选。',
         ui('dict','api/dict.ts'),"request.get('/dict/types/current')",ui('dict','pages/dict/dictItem.vue'),'await getVisibleDictTypes()',
         [(ui('dict','pages/dict/DictItemForm.vue'),'await getVisibleDictTypes()')])
register('/sys/platform/token-debug/decode','EXECUTE','用户明确提交令牌诊断，返回诊断结果；不是仅因 POST 方法判定执行。',
         ui('identity','api/tokenDebug.ts'),"request.post<TokenDebugDecodeResponse>('/sys/platform/token-debug/decode'",ui('identity','pages/platform/token-debug/TokenDebug.vue'),'await decodePlatformToken(submitted)')
for prefix in ['/sys','/platform']:
    for domain, page, api_call, page_call in [
        ('authentication','AuthenticationAudit','listAuthenticationAuditLogs','listAuthenticationAuditLogs(buildQueryParams(true)'),
        ('authorization','AuthorizationAudit','listAuditLogs','listAuditLogs(buildQueryParams(true)'),
    ]:
        register(prefix+'/audit/'+domain,'EXECUTE','审计页主体记录列表读取。',ui('audit','api/audit.ts'),'export function '+api_call,ui('audit','pages/audit/'+page+'.vue'),'await '+page_call)
        summary='get'+domain.title()+'AuditSummary'
        register(prefix+'/audit/'+domain+'/summary','AUXILIARY_READ','审计表同次加载的概览卡片统计，辅助解释当前查询结果。',ui('audit','api/audit.ts'),'export function '+summary,ui('audit','pages/audit/'+page+'.vue'),'await '+summary+'(buildQueryParams(false)')
register('/sys/org/tree','EXECUTE','组织管理主体组织树读取。',ui('tenant','api/org.ts'),"request.get<OrgUnit[]>('/sys/org/tree')",ui('tenant','pages/org/Organization.vue'),'await getOrgTree()')
register('/sys/roles/all','REFERENCE_QUERY','角色约束页的角色选择候选；不会因参照用途跳过角色目录读取权。',ui('access-control','api/role.ts'),"request.get<Role[]>('/sys/roles/all')",ui('access-control','pages/constraint/RoleConstraint.vue'),'await getAllRoles()')
register('/sys/tenants','EXECUTE','租户管理主体目录查询。',ui('tenant','api/tenant.ts'),"request.get<PageResponse<Tenant>>('/sys/tenants',",ui('tenant','pages/tenant/Tenant.vue'),'await tenantList(params)')
for path, call in [('/metrics/idempotent','getIdempotentMetrics(activeTenantId)'),('/metrics/idempotent/mq','getIdempotentMqMetrics(activeTenantId)'),('/metrics/idempotent/top-keys','getIdempotentTopKeys(10, activeTenantId)')]:
    register(path,'EXECUTE','幂等治理监控台同次采样的主体指标、消息指标或热点数据面板。',ui('idempotent','api/idempotent.ts'),"'"+path+"'",ui('idempotent','pages/idempotent/Overview.vue'),call)
register('/platform/role-assignment-requests','EXECUTE','审批页主体申请列表；父页面存在多个 OR 权限组，列表动作不是所有分支共同要求。',ui('access-control','api/platform-role-approval.ts'),"request.get<PageResponse<PlatformRoleAssignmentRequestItem>>('/platform/role-assignment-requests'",ui('access-control','pages/platform/role-assignment-requests/PlatformRoleApprovals.vue'),'await listPlatformRoleAssignmentRequests(')
register('/sys/numbering/rules','EXECUTE','编号管理页主体规则列表查询。',NU+'api/numbering.ts',"request.get<NumberingRuleSummary[]>('/sys/numbering/rules'",NU+'pages/NumberingRuleManagement.vue','await listNumberingRules()')
register('/sys/numbering/governance/quota','AUXILIARY_READ','编号规则页独立授权的配额信息读取；可用性判定不能替代治理鉴权。',NU+'api/numbering.ts',"request.get<NumberingQuotaSnapshot>('/sys/numbering/governance/quota'",NU+'pages/NumberingRuleManagement.vue','await getNumberingQuota()')
register('/sys/numbering/governance/template-diff','REFERENCE_QUERY','读取模板差异及可选择的稳定模板候选，供显式派生操作参照。',NU+'api/numbering.ts',"request.get<NumberingTemplateDiff>('/sys/numbering/governance/template-diff'",NU+'pages/NumberingRuleManagement.vue','await getNumberingTemplateDiff()')
register('/platform/policies/proposals','EXECUTE','策略发布页主体提案列表读取。',ui('access-control','api/policy-publication.ts'),"const base = '/platform/policies/proposals'",ui('access-control','pages/platform/policies/PolicyProposals.vue'),'await api.list(page.value)')
register('/platform/users','EXECUTE','平台用户页签主体用户列表。',ui('identity','api/platform-user.ts'),"request.get<PageResponse<PlatformUserListItem>>('/platform/users'",ui('identity','pages/platform/users/components/PlatformUserGovernanceTab.vue'),'await listPlatformUsers(')
register('/platform/tenants/{tenantId}/users','EXECUTE','租户用户代管页签所选租户的主体成员列表；复合最终 PEP 保留。',ui('identity','api/platform-tenant-user.ts'),'request.get<PageResponse<PlatformTenantUserListItem>>(`/platform/tenants/',ui('identity','pages/platform/users/components/PlatformTenantStewardshipTab.vue'),'await listPlatformTenantUsers(')
register('/sys/menus/tree/all','EXECUTE','资源层级页签主体目录/页面树读取。',ui('access-control','api/menu.ts'),"request.get<MenuItem[]>('/sys/menus/tree/all')",ui('access-control','pages/resource/ResourceHierarchy.vue'),'const menuRows=await menuTreeAll()')
for path, kind in [('/sys/ui-actions','UI_ACTION'),('/sys/api-endpoints','API_ENDPOINT')]:
    register(path,'EXECUTE','载体页签主体分页列表；列表读取不等于载体业务权限或写权限。',ui('access-control','api/carrier.ts'),"if (kind === '"+kind+"')",ui('access-control','pages/resource/CarrierManagement.vue'),'await listCarrierPage(scope,',[(ui('access-control','api/carrier.ts'),'export function listCarrierPage(')])
for resource, call in [('profile','readSelfProfile()'),('credential','readSelfCredential()'),('totp','readSelfTotp()')]:
    register('/self/identity/'+resource,'EXECUTE','个人设置中本人资料/密码状态/验证器状态的主体读取，使用统一账号自服务基线。',ui('identity','api/nativeIdentity.ts'),"('/self/identity/"+resource+"')",ui('identity','pages/Setting.vue'),call)
register('/sys/users/current/avatar','AUXILIARY_READ','当前账号头像展示辅助读取；头像独立动作不等同于资料读取动作。',ui('identity','api/scopedAvatar.ts'),'`${base()}/sys/users/current/avatar`',ui('identity','pages/Profile.vue'),'await readOwnAvatar(',[(ui('identity','pages/Setting.vue'),'await readOwnAvatar(')])

snapshot=json.loads(SNAPSHOT.read_text())
menus={x['id']:x for x in snapshot if x['type']=='menu'}
apis={x['id']:x for x in snapshot if x['type']=='api'}
permissions={x['id']:x for x in snapshot if x['type']=='permission'}
operations={x['point']:x for x in snapshot if x['type']=='operation'}
bindings=[x for x in snapshot if x['type']=='binding']
java_files=subprocess.check_output(['rg','--files','-g','*.java'],cwd=ROOT,text=True).splitlines()
java=[(p,(ROOT/p).read_text().splitlines()) for p in java_files if '/src/main/java/' in p]
def execution_evidence(point):
    # Some final services assemble the fixed point from their domain/verb instead
    # of repeating the complete literal. Cite that execution, not only its registry declaration.
    identity='tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/'
    if '-authentication-audit.' in point:
        return evidence(identity+'audit/pbac/JdbcAuthenticationAuditQueries.java','String point="self".equals(suffix)')
    if '-authorization-audit.' in point:
        return evidence(identity+'audit/pbac/JdbcAuthorizationAuditQueries.java','String point=(isPlatform?')
    if point in ['identity.self.totp.read','identity.platform.self.totp.read']:
        return evidence(identity+'user/pbac/JdbcNativeTotpCommands.java','@Override public View read()')
    if point in ['ui-action.list','api-endpoint.list']:
        return evidence('tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/PbacCarrierAdministration.java','public List<CarrierView> list(CarrierKind kind,CarrierCommands.Query query)')
    matches=[]
    for path, lines in java:
        for i,line in enumerate(lines,1):
            if '"'+point+'"' in line:
                matches.append((('Contracts' in path or 'ContractProvider' in path), 'requireExecutionPoints' not in line, len(line), path, i, line))
    assert matches,point
    _,_,_,path,i,line=sorted(matches)[0]
    return evidence(path,line.strip())

rows=[]
for edge in sorted((x for x in snapshot if x['type']=='edge' and x['kind']=='MENU'),key=lambda x:(x['owner'],x['api'])):
    owner,api=menus[edge['owner']],apis[edge['api']]
    entry=json.loads(json.dumps(catalogue[api['path']]))
    # Explicit page-specific purposes: same endpoint can serve different UI interactions.
    if api['path']=='/sys/scheduling/chains' and owner['path']=='/scheduling/chain/history':
        entry.update(purpose='REFERENCE_QUERY',rationale='运行历史页加载任务链下拉候选，供筛选历史记录；角色原有 chain:list 正向要求保留。')
        entry['evidence'][1]=evidence(SC+'pages/ChainHistory.vue','await chainList({ current: 1, pageSize: 500 })')
    if api['path']=='/sys/tenants' and owner['id'] in [647,5760]:
        entry.update(purpose='REFERENCE_QUERY',rationale='幂等指标或代管成员查询前的租户选择候选；所选租户对象授权仍由最终 PEP 独立校验。')
        path=ui('idempotent','pages/idempotent/Overview.vue') if owner['id']==647 else ui('identity','pages/platform/users/components/PlatformTenantStewardshipTab.vue')
        entry['evidence'][1]=evidence(path,'await tenantList(')
    if api['path']=='/sys/menus/tree/all' and owner['id'] in [9420,9424]:
        entry.update(purpose='REFERENCE_QUERY',rationale='目录与页面编辑表单读取可选父菜单树，并复核编辑对象仍可读；并非页面表格的主体列表。')
        entry['evidence'][1]=evidence(ui('access-control','pages/menu/MenuForm.vue'),'const data = await menuTreeAll()')
        entry['evidence'].append(evidence(ui('access-control','pages/menu/Menu.vue'),'const rows = await menuTreeAll()'))
    if api['path']=='/sys/ui-actions' and owner['id'] in [9419,9423]:
        entry.update(purpose='AUXILIARY_READ',rationale='资源层级页在目录/页面树下补充按钮叶子；其列表权限独立于菜单读取，缺权仅显示可读取部分。')
        entry['evidence'][1]=evidence(ui('access-control','pages/resource/ResourceHierarchy.vue'),"await listCarriers('UI_ACTION'")
    normalize=lambda value:re.sub(r'\{[^}]+\}','{}',value)
    matches=[b for b in bindings if b['method']==api['method'] and normalize(b['path'])==normalize(api['path']) and b['scope'] in [owner['scope'],'PLATFORM_OR_TENANT']]
    assert len(matches)==1,(owner,api,matches)
    binding=matches[0]
    point=binding['platformPoint' if owner['scope']=='PLATFORM' else 'tenantPoint']
    action=operations[point]['action']
    requirements=[x for x in snapshot if x['type']=='req' and x['kind']=='MENU' and x['owner']==owner['id']]
    groups={g:set() for g in {x['group'] for x in requirements}}
    for requirement in requirements:
        permission=permissions[requirement['permission']]
        if not requirement['negated'] and permission['enabled']:
            groups[requirement['group']].add(permission['action'])
    mandatory=set.intersection(*groups.values()) if groups else set()
    relation='CURRENT_ACTION' if action in mandatory else 'INDEPENDENT_ACTION'
    warnings=[]
    if owner['scope']=='TENANT' and owner['tenant'] is None:
        warnings.append('TENANT template with NULL tenant: classify using resource scope, never platform branch; do not activate or assign template during migration.')
    if not owner['enabled'] or not api['enabled']:warnings.append('Disabled row: classification must not enable it.')
    if not requirements:warnings.append('No owner requirements: do not synthesize them; self-service baseline and final authorization stay independent.')
    if len(groups)>1 and not mandatory:warnings.append('Alternative requirement groups have no common positive action; independent classification preserves them verbatim.')
    assert entry['purpose'] not in ['AUXILIARY_READ','REFERENCE_QUERY','REFRESH'] or api['method'] in ['GET','HEAD']
    rows.append(dict(ownerKind='MENU',ownerId=owner['id'],apiEndpointId=api['id'],ownerPath=owner['path'],ownerTitle=owner['title'],scope=owner['scope'],tenantId=owner['tenant'],ownerEnabled=owner['enabled'],endpointEnabled=api['enabled'],usage=edge['usage'],method=api['method'],path=api['path'],purpose=entry['purpose'],authorizationRelation=relation,businessAction=action,executionPoint=point,bindingId=binding['id'],mandatoryPositiveActions=sorted(mandatory),requirementGroups=[dict(group=g,positiveActions=sorted(v)) for g,v in sorted(groups.items())],rationale=entry['rationale'],sourceEvidence=entry['evidence'],backendExecutionEvidence=execution_evidence(point),warnings=warnings,status='SOURCE_CONFIRMED_NOT_APPLIED'))
assert len(rows)==102
result=dict(schemaVersion=1,sourceSnapshot=str(SNAPSHOT.relative_to(ROOT)),sourceSnapshotSha256=hashlib.sha256(SNAPSHOT.read_bytes()).hexdigest(),scope='102 existing MENU edges only; no additions/deletions, no grants or live mutations',purposePolicy={'EXECUTE':'Primary page/tab business query or explicit command; GET may execute a business read.','AUXILIARY_READ':'Supporting display data alongside the primary result.','REFERENCE_QUERY':'Candidates/reference data for selecting an object or filtering another query.','REFRESH':'Reserved for post-completion-only reads; no MENU edge here is solely such a read.'},authorizationRelationPolicy='CURRENT_ACTION only when actual action is a positive enabled requirement in every existing alternative group; otherwise INDEPENDENT_ACTION. Preserve all groups, negation, fixed conditions, usage, scope, enabled state and grants.',summary=dict(total=len(rows),purposes=dict(collections.Counter(x['purpose'] for x in rows)),relations=dict(collections.Counter(x['authorizationRelation'] for x in rows)),warnings=sum(bool(x['warnings']) for x in rows),sourceOnly=True),rows=rows)
(OUT/'page-classification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
columns=['ownerKind','ownerId','apiEndpointId','scope','tenantId','usage','method','path','purpose','authorizationRelation','businessAction','executionPoint','rationale']
(OUT/'page-classification.tsv').write_text('\t'.join(columns)+'\n'+'\n'.join('\t'.join('' if row[c] is None else str(row[c]) for c in columns) for row in rows)+'\n')
print(json.dumps(result['summary'],ensure_ascii=False))
