// Runtime values belong to this Runner iteration.
const origin = 'http://localhost:9000';
const stateKey = 'approvalLifecycleRuntime';
const approval = '/platform/role-assignment-requests';
const targetId = 3290;
const roleId = 4093;
const roleCode = 'ROLE_PLATFORM_TENANT_USER_VIEWER';
const actors = {
  requester: {id:'1481',username:'platform_admin',scope:'PLATFORM',passwordKey:'password'},
  reviewer: {id:'3289',username:'platform_governance_reviewer',scope:'PLATFORM',passwordKey:'approvalReviewerPassword'},
  tenant: {username:'admin',scope:'TENANT',tenantCode:'default',passwordKey:'approvalTenantPassword'},
};

function requireValue(condition, message) {
  if (!condition) throw new Error(message);
}

function expectStatus(response, code, label) {
  requireValue(response.code === code, label + ' HTTP ' + response.code + '，预期 ' + code);
}

function remember(actor, response) {
  for (const header of response.headers.all()) {
    if (header.key.toLowerCase() !== 'set-cookie') continue;
    const [pair] = header.value.split(';');
    const index = pair.indexOf('=');
    if (index < 1) continue;
    const name = pair.slice(0,index), value = pair.slice(index+1);
    if (value) actor.cookies[name] = value;
    else delete actor.cookies[name];
  }
}

function cookie(actor) {
  return ['postmanApproval=1', ...Object.entries(actor.cookies).map(([key,value]) => key + '=' + value)].join('; ');
}

async function send(actor, method, path, body, extra = {}) {
  const request = {url:origin + path,method,header:{Accept:'application/json',Cookie:cookie(actor),...extra}};
  if (body !== undefined) {
    request.header['Content-Type'] = 'application/json';
    request.body = {mode:'raw',raw:JSON.stringify(body)};
  }
  let response;
  try {
    response = await pm.sendRequest(request);
  } catch {
    throw new Error(method + ' ' + path.split('?')[0] + ' 未收到响应');
  }
  remember(actor,response);
  return response;
}

function csrf(response) {
  expectStatus(response,200,'获取 CSRF');
  const {headerName,token} = response.json();
  requireValue(headerName && token,'CSRF 响应字段缺失');
  return {[headerName]:token};
}

async function write(actor, path, body) {
  return send(actor,'POST',path,body,csrf(await send(actor,'GET','/csrf')));
}

async function read(actor,path) {
  const response = await send(actor,'GET',path);
  expectStatus(response,200,'读取 ' + path.split('?')[0]);
  return response.json();
}

async function candidates(actor, action) {
  const rows = await read(actor,'/platform/roles/options?limit=50&targetUserId=' + targetId
    + '&keyword=' + roleCode + '&actionType=' + action);
  requireValue(Array.isArray(rows),'审批候选响应不是数组');
  return rows.filter(row => String(row.roleId) === String(roleId) && row.code === roleCode);
}

async function requests(actor, status) {
  const result = await read(actor,approval + '?targetUserId=' + targetId + '&status=' + status + '&page=0&size=50');
  requireValue(Array.isArray(result.content),'审批列表响应缺少 content');
  return result.content;
}

async function submit(actor, proposal) {
  expectStatus(await write(actor,approval + '/precheck',proposal),204,'正式预检 ' + proposal.actionType);
  const response = await write(actor,approval,proposal);
  expectStatus(response,200,'提交 ' + proposal.actionType);
  const rows = response.json();
  requireValue(rows.length === 1 && rows[0].status === 'PENDING' && /^\d+$/.test(String(rows[0].id)),
    '预期单条待审批申请');
  return rows[0];
}

async function approve(actor,row,reason) {
  const response = await write(actor,approval + '/' + row.id + '/approve',{comment:reason});
  expectStatus(response,200,'独立审批');
  const result = response.json();
  requireValue(String(result.id) === String(row.id) && result.status === 'APPLIED'
    && String(result.reviewedBy) === actors.reviewer.id,'审批未由指定独立审批人生效');
}

async function lifecycle(state) {
  const {requester,reviewer,tenant} = state.sessions;
  requireValue(Object.keys(actors).every(key => state.sessions[key].verified),'三个会话均需完成身份校验');
  const sessionIds = Object.values(state.sessions).map(session => session.cookies.JSESSIONID);
  requireValue(sessionIds.every(Boolean) && new Set(sessionIds).size === 3,'三个账号必须持有不同会话');
  const grants = await candidates(requester,'GRANT');
  requireValue(grants.length === 1 && grants[0].riskLevel === 'LOW' && grants[0].approvalMode === 'ONE_STEP'
    && grants[0].enabled === true,'测试角色未满足 LOW、ONE_STEP 和启用约束');
  requireValue((await candidates(requester,'REVOKE')).length === 0,'已有角色分配，禁止覆盖');
  requireValue(!(await requests(requester,'PENDING')).some(row => String(row.roleId) === String(roleId)),
    '已有相同角色待审批申请，禁止覆盖');
  await requests(reviewer,'PENDING');
  const reason = 'Postman dev approval ' + pm.variables.replaceIn('{{$guid}}');
  console.log('审批写入回查标识',reason);
  const grant = {targetUserId:targetId,roleIds:[roleId],actionType:'GRANT',reason,
    requestedEndTime:new Date(Math.floor(Date.now()/1000)*1000+600000).toISOString().replace('.000Z','Z')};
  let submissionAttempted = false;
  let failure;
  try {
    submissionAttempted = true;
    const row = await submit(requester,grant);
    requireValue(String(row.requestedBy) === actors.requester.id,'申请人不匹配');
    const pending = (await requests(reviewer,'PENDING')).find(item => item.id === row.id);
    requireValue(pending?.allowedActions?.includes('approve'),'独立审批人待办未给出批准操作');
    pm.test('申请提交后进入独立审批人待办', () => {});
    const denied = await write(tenant,approval + '/' + row.id + '/approve',{comment:reason});
    expectStatus(denied,403,'普通租户账号批准');
    pm.test('普通租户账号带有效 CSRF 审批返回 403', () => {});
    await approve(reviewer,row,reason);
    const result = await read(requester,approval + '/' + row.id);
    requireValue(result.status === 'APPLIED' && String(result.reviewedBy) === actors.reviewer.id,
      '申请人读回的审批决定不一致');
    const effective = await candidates(requester,'REVOKE');
    requireValue(effective.length === 1 && effective[0].assignmentEffectiveStatus === 'ACTIVE',
      '批准后未读到唯一生效来源');
    pm.test('独立审批生效且申请人读回 APPLIED 和唯一有效分配', () => {});
  } catch (error) {
    failure = error;
  } finally {
    if (submissionAttempted) {
      const pending = (await requests(requester,'PENDING')).filter(row => row.reason === reason);
      for (const row of pending) {
        expectStatus(await write(requester,approval + '/' + row.id + '/cancel'),204,'取消本轮未完成申请');
      }
      const matching = (await requests(requester,'APPLIED')).find(row => row.actionType === 'GRANT' && row.reason === reason);
      const sources = await candidates(requester,'REVOKE');
      if (matching) {
        requireValue(sources.length === 1 && /^\d+$/.test(String(sources[0].assignmentId))
          && /^\d+$/.test(String(sources[0].assignmentRevision)),'无法唯一定位本轮撤销来源');
        const source = sources[0];
        const revoke = await submit(requester,{targetUserId:targetId,roleIds:[roleId],actionType:'REVOKE',
          reason:reason + ' revoke',assignmentTargets:[{roleId,assignmentId:String(source.assignmentId),
            expectedRevision:String(source.assignmentRevision)}]});
        await approve(reviewer,revoke,reason);
        requireValue((await candidates(requester,'REVOKE')).length === 0,'正式撤销后来源仍在候选中');
        pm.test('按分配 ID 和修订号撤销本轮来源', () => {});
      } else {
        requireValue(sources.length === 0,'发现无法关联到本轮申请的分配，停止补偿');
      }
    }
  }
  if (failure) throw failure;
}

async function execute(action) {
  const before = action.endsWith(':prerequest');
  let state = JSON.parse(pm.variables.get(stateKey) || 'null');
  try {
    if (action === 'requesterCsrf:prerequest') {
      requireValue(pm.variables.replaceIn('{{baseUrl}}') === origin,'本用例仅支持 localhost:9000 dev');
      requireValue(pm.environment.get('approvalLifecycleEnabled') === 'true','审批写入仅允许在已配置的本机 dev 环境运行');
      for (const config of Object.values(actors)) {
        requireValue(pm.environment.get(config.passwordKey),'缺少本机凭据 ' + config.passwordKey);
      }
      state = {sessions:Object.fromEntries(Object.keys(actors).map(key => [key,{cookies:{}}]))};
      return;
    }
    if (!state || (state.failed && !action.includes('Logout:'))) {
      if (before) pm.execution.skipRequest();
      return;
    }
    if (action === 'lifecycle:test') {
      expectStatus(pm.response,200,'审批 Runner 入口');
      await lifecycle(state);
      return;
    }
    const key = action.match(/^(requester|reviewer|tenant)/)?.[1];
    if (!key) return;
    const actor = state.sessions?.[key], config = actors[key];
    if (action.includes('Logout:')) {
      if (!actor?.verified) {
        if (before) pm.execution.skipRequest();
        return;
      }
      if (before) {
        const headers = csrf(await send(actor,'GET','/csrf'));
        for (const [header,value] of Object.entries({...headers,Cookie:cookie(actor)})) {
          pm.request.headers.upsert({key:header,value});
        }
      } else {
        expectStatus(pm.response,302,'注销 ' + key);
        expectStatus(await send(actor,'GET','/sys/users/current'),401,'注销后校验 ' + key);
      }
      return;
    }
    if (action.endsWith('Csrf:test')) {
      remember(actor,pm.response);
      actor.csrf = csrf(pm.response);
    }
    if (action.endsWith('Login:prerequest')) {
      for (const [header,value] of Object.entries({...actor.csrf,Cookie:cookie(actor)})) {
        pm.request.headers.upsert({key:header,value});
      }
      const fields = {username:config.username,password:pm.environment.get(config.passwordKey)};
      if (config.tenantCode) fields.tenantCode = config.tenantCode;
      pm.request.body.update({mode:'urlencoded',urlencoded:Object.entries(fields).map(([key,value])=>({key,value}))});
    }
    if (action.endsWith('Login:test')) {
      remember(actor,pm.response);
      expectStatus(pm.response,302,'登录 ' + key);
      const current = await read(actor,'/sys/users/current');
      requireValue(current.username === config.username && current.activeScopeType === config.scope &&
        (!config.id || String(current.id ?? current.userId) === config.id),'会话身份与作用域不匹配');
      actor.verified = true;
    }
  } catch (error) {
    state = {...state,failed:true};
    pm.test('审批写入闭环 ' + action, () => { throw error; });
    if (before) pm.execution.skipRequest();
  } finally {
    if (action === 'requesterLogout:test') pm.variables.unset(stateKey);
    else if (state) pm.variables.set(stateKey,JSON.stringify(state));
  }
}
