// Runs inside Postman. State and credentials stay within the Runner iteration.
const stateKey = 'oauthRenameRunState';
const origin = 'http://localhost:9000';
const callback = 'http://127.0.0.1:8765/callback';
const clientId = 'tiny-postman-regression';
const crypto = require('crypto-js');

function check(condition, message) {
  if (!condition) throw new Error(message);
}
function status(response, expected, label) {
  check(response.code === expected, label + ' HTTP ' + response.code + '，预期 ' + expected);
}
function input(key) {
  const value = pm.environment.get(key);
  check(typeof value === 'string' && value.length > 0, '缺少本地环境变量 ' + key);
  return value;
}
function form(fields) {
  return Object.entries(fields).map(([key, value]) => ({key, value}));
}
function query(fields) {
  return Object.entries(fields).map(([key, value]) => encodeURIComponent(key) + '=' + encodeURIComponent(value)).join('&');
}
function base64url(value) {
  return crypto.enc.Base64.stringify(value).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function auth() {
  return 'Basic ' + crypto.enc.Base64.stringify(crypto.enc.Utf8.parse(clientId + ':' + input('oauthRegressionClientSecret')));
}
function tokenClaims(token) {
  check(typeof token === 'string' && token.split('.').length === 3, '预期 JWT');
  const payload = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
  return JSON.parse(crypto.enc.Utf8.stringify(crypto.enc.Base64.parse(payload)));
}
function remember(session, response) {
  for (const header of response.headers.all()) {
    if (header.key.toLowerCase() !== 'set-cookie') continue;
    const [pair] = header.value.split(';');
    const separator = pair.indexOf('=');
    const key = pair.slice(0, separator);
    const value = pair.slice(separator + 1);
    if (value) session[key] = value;
    else delete session[key];
  }
}
function cookie(session) {
  return ['postmanRegression=1', ...Object.entries(session).map(([key,value]) => key + '=' + value)].join('; ');
}
async function send(session, method, path, {kind, fields, headers = {}} = {}) {
  const request = {url: origin + path, method, header: form({Accept:'application/json', Cookie:cookie(session), ...headers})};
  if (kind === 'form') request.body = {mode:'urlencoded', urlencoded:form(fields)};
  if (kind === 'json') request.body = {mode:'raw',raw:JSON.stringify(fields)};
  let response;
  try { response = await pm.sendRequest(request); }
  catch { throw new Error(method + ' ' + path.split('?')[0] + ' 请求失败'); }
  remember(session,response);
  return response;
}
async function csrf(session) {
  const result = await send(session,'GET','/csrf');
  status(result,200,'获取 CSRF');
  const {headerName,token} = result.json();
  check(headerName && token,'CSRF 响应缺少必需字段');
  return {[headerName]:token};
}
async function current(session, username, scope, id) {
  const result = await send(session,'GET','/sys/users/current');
  status(result,200,'读取登录身份');
  const user = result.json();
  check(user.username === username && user.activeScopeType === scope,'登录账号或活动作用域错误');
  if (id) check(String(user.id ?? user.userId) === id,'登录账号 ID 与专用测试账号不匹配');
}
async function identity(state) {
  const result = await send(state.platform,'GET','/platform/identities/' + state.id + '/edit');
  status(result,200,'读取身份编辑快照');
  const record = result.json();
  check(String(record.userId) === state.id && record.builtin === false && record.deleted === false &&
    record.editPresentation.editableFields.includes('username'),'身份不满足专用账号改名条件');
  return record;
}
async function changeName(state, record, username) {
  const result = await send(state.platform,'PUT','/platform/identities/' + state.id,{
    kind:'json',headers:{'Content-Type':'application/json',...await csrf(state.platform)},
    fields:{commandId:pm.variables.replaceIn('{{$guid}}'),expectedRevision:record.revision,definition:{...record.definition,username}},
  });
  status(result,200,'提交正式改名');
  check(result.json().definition.username === username,'改名响应与目标用户名不一致');
}
function saveLoginCsrf(state, session) {
  status(pm.response,200,'登录前获取 CSRF');
  remember(session,pm.response);
  const {headerName,token} = pm.response.json();
  check(headerName && token,'登录 CSRF 响应缺少必需字段');
  state.loginCsrf = {[headerName]:token};
}
function prepareLogin(state, session, username, password, tenantCode) {
  const headers = state.loginCsrf;
  for (const [key,value] of Object.entries({...headers,Cookie:cookie(session)})) pm.request.headers.upsert({key,value});
  pm.request.body.update({mode:'urlencoded',urlencoded:form({username,password,...(tenantCode ? {tenantCode} : {})})});
}
function prepareAuthorization(state, session) {
  state.pkce = {verifier:base64url(crypto.lib.WordArray.random(32)), nonce:base64url(crypto.lib.WordArray.random(24))};
  pm.request.headers.upsert({key:'Cookie',value:cookie(session)});
  pm.request.headers.upsert({key:'Accept',value:'text/html'});
  pm.request.url.update(origin + '/oauth2/authorize?' + query({
    client_id:clientId,redirect_uri:callback,response_type:'code',scope:'openid profile',
    resource:'urn:tiny-platform:resource:platform-api',state:state.pkce.nonce,
    code_challenge_method:'S256',code_challenge:base64url(crypto.SHA256(state.pkce.verifier)),prompt:'none',
  }));
}
async function exchange(state) {
  status(pm.response,302,'静默授权');
  const location = pm.response.headers.get('Location') || '';
  check(location.startsWith(callback + '?'),'静默授权未返回已注册的回调');
  const values = Object.fromEntries(location.slice(callback.length + 1).split('&').map(pair => {
    const [key,value] = pair.split('=');
    return [decodeURIComponent(key),decodeURIComponent(value || '')];
  }));
  check(values.state === state.pkce.nonce && values.code && !values.error,'静默授权未取得授权码，请核对同意记录或登录状态');
  const result = await send({},'POST','/oauth2/token',{kind:'form',headers:{Authorization:auth()},
    fields:{grant_type:'authorization_code',redirect_uri:callback,code:values.code,code_verifier:state.pkce.verifier}});
  status(result,200,'交换授权码');
  const tokens = result.json();
  check(tokens.refresh_token && tokens.access_token && tokens.id_token,'响应缺少授权令牌');
  return tokens;
}
async function logout(session) {
  if (!Object.keys(session).length) return;
  const before = await send(session,'GET','/sys/users/current');
  if (before.code === 401) return;
  status(before,200,'注销前会话检查');
  await send(session,'POST','/auth/logout',{headers:await csrf(session)});
  status(await send(session,'GET','/sys/users/current'),401,'注销后会话检查');
}
async function restoreName(state) {
  if (state.restore) {
    const record = await identity(state);
    if (record.definition.username === state.changedName) await changeName(state,record,state.username);
    check((await identity(state)).definition.username === state.username,'恢复核对失败，当前用户名不是原名');
    state.restore = false;
    pm.test('专用租户测试账号已恢复原名', () => {});
  }
}
async function run(action) {
  const before = action.endsWith(':before');
  let state;
  try {
    if (action === 'tenantCsrf:before') {
      check(pm.variables.replaceIn('{{baseUrl}}') === origin,'改名回归仅允许 localhost:9000 dev');
      const username = input('oauthRenameUsername');
      const id = input('oauthRenameUserId');
      check(/^postman-oauth-[0-9a-f]{10}$/.test(username) && /^[1-9]\d*$/.test(id),'仅允许专用改名测试账号');
      state = {username,id,changedName:username + '-' + pm.variables.replaceIn('{{$guid}}').slice(0,8),
        original:{},renamed:{},platform:{}};
      input('oauthRenamePassword');
      input('password');
      input('oauthRegressionClientSecret');
    } else {
      state = JSON.parse(pm.variables.get(stateKey) || 'null');
      if (!state || (state.failed && !action.startsWith('cleanup:'))) {
        if (before) pm.execution.skipRequest();
        return;
      }
      switch (action) {
        case 'tenantCsrf:after':
          saveLoginCsrf(state,state.original);
          break;
        case 'tenantLogin:before':
          prepareLogin(state,state.original,state.username,input('oauthRenamePassword'),'default');
          break;
        case 'tenantLogin:after':
          remember(state.original,pm.response);
          status(pm.response,302,'原账号登录');
          await current(state.original,state.username,'TENANT',state.id);
          break;
        case 'beforeAuthorization:before':
          prepareAuthorization(state,state.original);
          break;
        case 'beforeAuthorization:after': {
          const tokens = await exchange(state);
          state.oldRefresh = tokens.refresh_token;
          state.subject = tokenClaims(tokens.id_token).sub;
          check(typeof state.subject === 'string' && state.subject,'改名前 ID Token 缺少 sub');
          break;
        }
        case 'platformCsrf:after':
          saveLoginCsrf(state,state.platform);
          break;
        case 'platformLogin:before':
          prepareLogin(state,state.platform,'platform_admin',input('password'));
          break;
        case 'platformLogin:after':
          remember(state.platform,pm.response);
          status(pm.response,302,'平台账号登录');
          await current(state.platform,'platform_admin','PLATFORM');
          break;
        case 'renamedCsrf:before': {
          const record = await identity(state);
          check(record.definition.username === state.username,'专用账号当前用户名与环境配置不一致');
          state.restore = true;
          pm.variables.set(stateKey,JSON.stringify(state));
          await changeName(state,record,state.changedName);
          break;
        }
        case 'renamedCsrf:after':
          saveLoginCsrf(state,state.renamed);
          break;
        case 'renamedLogin:before':
          prepareLogin(state,state.renamed,state.changedName,input('oauthRenamePassword'),'default');
          break;
        case 'renamedLogin:after':
          remember(state.renamed,pm.response);
          status(pm.response,302,'新用户名登录');
          await current(state.renamed,state.changedName,'TENANT',state.id);
          break;
        case 'afterAuthorization:before':
          prepareAuthorization(state,state.renamed);
          break;
        case 'afterAuthorization:after': {
          const tokens = await exchange(state);
          pm.test('改名后同一 scope 无需再次同意', () => {});
          const info = await send({},'GET','/userinfo',{headers:{Authorization:'Bearer ' + tokens.access_token}});
          status(info,200,'读取 UserInfo');
          check(tokenClaims(tokens.id_token).sub === state.subject && info.json().sub === state.subject,'改名前后 sub 不一致');
          pm.test('ID Token 和 UserInfo 的 sub 与改名前一致', () => {});
          const old = await send({},'POST','/oauth2/token',{kind:'form',headers:{Authorization:auth()},
            fields:{grant_type:'refresh_token',refresh_token:state.oldRefresh}});
          status(old,400,'旧刷新令牌');
          check(old.json().error === 'invalid_grant','旧刷新令牌应返回 invalid_grant');
          pm.test('正式改名后旧刷新令牌失效', () => {});
          break;
        }
        case 'cleanup:before': {
          await restoreName(state);
          for (const session of [state.original,state.renamed]) await logout(session);
          const platform = await send(state.platform,'GET','/sys/users/current');
          if (platform.code === 401) {
            state = null;
            pm.execution.skipRequest();
            break;
          }
          status(platform,200,'注销前平台会话检查');
          for (const [key,value] of Object.entries({...await csrf(state.platform),Cookie:cookie(state.platform)})) {
            pm.request.headers.upsert({key,value});
          }
          break;
        }
        case 'cleanup:after':
          status(pm.response,302,'平台会话注销');
          status(await send(state.platform,'GET','/sys/users/current'),401,'平台会话注销后检查');
          break;
      }
    }
  } catch (error) {
    if (state) state.failed = true;
    pm.test('OAuth 改名用例：' + action, () => { throw error; });
    if (before) pm.execution.skipRequest();
  } finally {
    if (action === 'cleanup:after') pm.variables.unset(stateKey);
    else if (state) pm.variables.set(stateKey,JSON.stringify(state));
  }
}
