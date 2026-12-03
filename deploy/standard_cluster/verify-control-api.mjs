// Real HTTPS/Session/MFA smoke test. Never prints credentials or persists cookies.
import { createHmac, randomUUID } from 'node:crypto';
import { loadEnvFile } from 'node:process';
loadEnvFile(new URL('../../tiny-platform-ui/.env.e2e.local', import.meta.url));
const base = process.env.CONTROL_BASE_URL || 'https://192.168.64.2:30443';
if (!['http://localhost:5173','http://127.0.0.1:5173','http://127.0.0.1:9000','https://192.168.64.2:30443'].includes(base)) {
  throw new Error('Verification endpoint must be an explicitly supported local environment');
}
// Shared-cluster evidence is retained only by an explicit diagnostic switch.
// Until a symmetric history cleanup is provided, the default is read-only.
if (['CONTROL_RUN_DRAIN','CONTROL_RUN_CHILD_DRAIN','CONTROL_RUN_FAILURE_RETRY'].some(k => process.env[k] === '1')
    && process.env.CONTROL_KEEP_EVIDENCE !== '1') {
  throw new Error('Business verification requires CONTROL_KEEP_EVIDENCE=1 to explicitly retain dedicated diagnostic definitions/history');
}
const cookies = new Map();
async function request(path, options = {}) {
  const response = await fetch(base + path, {
    ...options, redirect: 'manual', signal: AbortSignal.timeout(15000),
    headers: {Accept: 'application/json', Cookie: [...cookies].map(([k,v]) => `${k}=${v}`).join('; '), ...options.headers},
  });
  for (const value of response.headers.getSetCookie()) {
    const first = value.split(';')[0]; const split = first.indexOf('=');
    cookies.set(first.slice(0, split), first.slice(split + 1));
  }
  return response;
}
function totp(secret) {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  const bits = [...secret.toUpperCase().replace(/[=\s]/g, '')].map(c => {
    const n = alphabet.indexOf(c); if (n < 0) throw new Error('Invalid configured TOTP secret');
    return n.toString(2).padStart(5, '0');
  }).join('');
  const key = Buffer.from(bits.match(/.{8}/g).map(b => parseInt(b, 2)));
  const counter = Buffer.alloc(8); counter.writeBigUInt64BE(BigInt(Math.floor(Date.now()/30000)));
  const hash = createHmac('sha1', key).update(counter).digest(); const offset = hash[19] & 15;
  return String((hash.readUInt32BE(offset) & 0x7fffffff) % 1000000).padStart(6, '0');
}
async function form(path, values) {
  const csrfResponse = await request('/csrf');
  if (!csrfResponse.ok) throw new Error(`CSRF failed: ${csrfResponse.status}`);
  const csrf = await csrfResponse.json();
  return request(path, {method: 'POST', headers: {'Content-Type': 'application/x-www-form-urlencoded', Accept: 'text/html'},
    body: new URLSearchParams({...values, [csrf.parameterName || '_csrf']: csrf.token})});
}
const username = process.env.CONTROL_USERNAME || process.env.E2E_PLATFORM_USERNAME;
const password = process.env.CONTROL_PASSWORD || process.env.E2E_PLATFORM_PASSWORD;
// Never reuse a different account's configured MFA secret.
const secret = process.env.CONTROL_USERNAME ? process.env.CONTROL_TOTP_SECRET : process.env.E2E_PLATFORM_TOTP_SECRET;
if (!username || !password) throw new Error('Explicit verification credentials required');
const tenantCode = process.env.CONTROL_TENANT_CODE;
let response = await form('/auth/login', {username, password, ...(tenantCode ? {tenantCode} : {}), authenticationProvider:'LOCAL', authenticationType:'PASSWORD', redirect:'/'});
let location = response.headers.get('location') || '';
console.log(`Login stage: HTTP ${response.status}, next=${new URL(location || '/', base).pathname}`);
if (location.includes('/self/security/totp-bind') && process.env.CONTROL_SKIP_OPTIONAL_MFA === '1') {
  response = await form('/self/security/totp/skip', {redirect:'/'});
  location = response.headers.get('location') || '';
  if (location.includes('totp-bind') || location.includes('totp-verify')) throw new Error('Account policy rejected optional MFA skip');
  console.log('PASS server-approved optional MFA reminder skip');
}
if (location.includes('/self/security/totp-verify')) {
  if (!secret) throw new Error('Password accepted; account-specific MFA verification required');
  response = await form('/self/security/totp/check-form', {totpCode:totp(secret), redirect:'/'});
  location = response.headers.get('location') || '';
  if (location.includes('totp-verify') || ![302,303].includes(response.status)) throw new Error('MFA verification did not complete');
}
response = await request('/sys/users/current');
if (!response.ok) throw new Error(`Authenticated identity failed: ${response.status}`);
const identity = await response.json();
console.log(`PASS real Session identity userId=${identity.id}; scope=${tenantCode ? 'TENANT' : 'PLATFORM'}`);
if (process.env.CONTROL_VERIFY_MENUS === '1') {
  const menusResponse = await request('/sys/menus/tree');
  if (!menusResponse.ok) throw new Error(`Menu tree failed: ${menusResponse.status}`);
  const components = [];
  function collect(value) {
    if (!value || typeof value !== 'object') return;
    if (typeof value.component === 'string') components.push(value.component);
    for (const child of Object.values(value)) collect(child);
  }
  collect(await menusResponse.json());
  if (components.some(c => /^\/views\/scheduling\/Dag(?:History|Detail)?\.vue$/.test(c))) {
    throw new Error('Menu tree still contains obsolete Dag components');
  }
  // Platform menus are aggregated into the scheduling module; tenant menus may expose pages directly.
  if (!components.includes('/views/platform/runtime/PlatformSchedulingModule.vue')) {
    for (const expected of ['/views/scheduling/Chain.vue', '/views/scheduling/ChainHistory.vue']) {
      if (!components.includes(expected)) throw new Error(`Menu tree missing ${expected}`);
    }
  }
  console.log('PASS authenticated menu tree: scheduling entry present, no obsolete Dag components');
}
for (const path of ['/scheduling/chain/list?page=0&size=10', '/scheduling/task/list?page=0&size=10']) {
  response = await request(path);
  console.log(`${response.ok ? 'PASS' : 'FAIL'} ${path.split('?')[0]} HTTP ${response.status}`);
  if (!response.ok) process.exitCode = 1;
}

async function api(path, method = 'GET', body) {
  const headers = {};
  if (method !== 'GET') {
    const csrf = await (await request('/csrf')).json();
    headers[csrf.headerName] = csrf.token;
    headers['X-Idempotency-Key'] = randomUUID();
    headers['Content-Type'] = 'application/json';
  }
  const r = await request(path, {method, headers, ...(body === undefined ? {} : {body: JSON.stringify(body)})});
  if (!r.ok) {
    const error = await r.json().catch(() => ({}));
    throw new Error(`${method} ${path}: HTTP ${r.status}; code=${error.code || error.error || 'unknown'}; message=${error.detail || error.message || ''}`);
  }
  const text = await r.text(); return text ? JSON.parse(text) : null;
}
async function until(check, label, timeout = 120000) {
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const value = await check(); if (value) return value;
    await new Promise(resolve => setTimeout(resolve, 1000));
  }
  throw new Error(`Timed out: ${label}`);
}
if (process.env.CONTROL_VERIFY_CAPABILITIES === '1') {
  console.log(`Live handler capabilities: ${JSON.stringify(await api('/scheduling/executors?capabilities=true'))}`);
}
if(process.env.CONTROL_QUARANTINE_TASK==='1048') {
  if(!base.startsWith('http://127.0.0.1:')||process.env.CONTROL_KEEP_EVIDENCE!=='1') throw new Error('Local approved quarantine only');
  const task=await api('/scheduling/task/1048');
  if(task.code!=='e2e_unload_b515337c683d-S02'||task.scheduleType!=='NONE'||task.autoScheduleEnabled) throw new Error('Quarantine identity changed');
  await api('/scheduling/task/1048','PUT',{name:task.name,maxRetry:task.maxRetry,enabled:false,description:'诊断隔离：实例 1420 提交结果未知；禁止再次触发，不修改执行终态。用户已批准保留。'});
  if((await api('/scheduling/task/1048')).enabled) throw new Error('Quarantine disable failed');
  console.log('PASS quarantined task 1048 disabled through authorized API; instance 1420 unchanged');
}
if (process.env.CONTROL_MYSQL_RECOVERY_DATASET) {
  if (process.env.CONTROL_KEEP_EVIDENCE !== '1' || process.exitCode) throw new Error('Explicit retained evidence required');
  const {verifyMysqlRecovery}=await import('./verify-mysql-recovery-api.mjs');
  await verifyMysqlRecovery({api,until,dataset:process.env.CONTROL_MYSQL_RECOVERY_DATASET});
}
if (process.env.CONTROL_MYSQL_DATASET) {
  if (process.env.CONTROL_KEEP_EVIDENCE !== '1' || process.exitCode) throw new Error('Explicit retained business evidence and successful read access required');
  const { verifyMysqlBusiness } = await import('./verify-mysql-business-api.mjs');
  await verifyMysqlBusiness({api, until, dataset:process.env.CONTROL_MYSQL_DATASET});
}
if (process.env.CONTROL_MYSQL_CHAIN_DATASET) {
  if (process.env.CONTROL_KEEP_EVIDENCE !== '1' || process.exitCode) throw new Error('Explicit retained business evidence required');
  const { verifyMysqlChain } = await import('./verify-mysql-business-api.mjs');
  await verifyMysqlChain({api, until, dataset:process.env.CONTROL_MYSQL_CHAIN_DATASET});
}
if (process.env.CONTROL_RESUME_VERIFICATION_RUN) {
  const [chainId,runId] = process.env.CONTROL_RESUME_VERIFICATION_RUN.split(':').map(Number);
  const chain = await api(`/scheduling/chain/${chainId}`);
  if (!chain.code?.startsWith('e2e-control-')) throw new Error('Not a dedicated verification chain');
  const prefix = `/scheduling/chain/${chainId}/run/${runId}`;
  const control = await api(`${prefix}/control`);
  if (control.phase !== 'PAUSED' || Number(control.activeExecutions) !== 0) throw new Error('Run not drained');
  await api(`${prefix}/control`, 'POST', {commandId:randomUUID(),action:'RESUME',expectedVersion:control.version,reason:'恢复验收脚本中断现场'});
  await until(async () => (await api(prefix)).status === 'SUCCESS', 'recovered verification run');
  console.log(`PASS verification run recovered ${runId}`);
}
if (process.env.CONTROL_RUN_CHILD_DRAIN === '1') {
  const childChainId = Number(process.env.CONTROL_REUSE_CHAIN);
  const childVersionId = Number(process.env.CONTROL_CHILD_VERSION);
  const tailTask = Number(process.env.CONTROL_TAIL_TASK);
  const childChain = await api(`/scheduling/chain/${childChainId}`);
  if (!childChain.code?.startsWith('e2e-control-') || !childVersionId || !tailTask) throw new Error('Explicit verification child and tail required');
  const parent = await api('/scheduling/chain','POST',{code:`e2e-control-parent-${Date.now()}`,name:'验收父子链独立排空',enabled:true});
  const definition = JSON.stringify({controlFlow:{version:1,start:{x:40,y:160},end:{x:800,y:160},edges:[
    {fromNodeCode:'__chain_start__',toNodeCode:'child'},{fromNodeCode:'tail',toNodeCode:'__chain_end__'}]}});
  const v = await api(`/scheduling/chain/${parent.id}/version`,'POST',{status:'ACTIVE',definition,
    graphNodes:[{nodeCode:'child',nodeType:'SUBCHAIN',name:'子链',childVersionId,timeoutSec:120},
      {nodeCode:'tail',nodeType:'TASK',name:'父链收尾',taskId:tailTask}],graphEdges:[{fromNodeCode:'child',toNodeCode:'tail'}]});
  const run = await api(`/scheduling/chain/${parent.id}/trigger`,'POST');
  const p = `/scheduling/chain/${parent.id}/run/${run.id}`;
  const childNode = await until(async()=> (await api(`${p}/nodes`)).find(n=>n.nodeCode==='child'&&n.childRunId),'child run created');
  const c = `/scheduling/chain/${childChainId}/run/${childNode.childRunId}`;
  console.log(`RUN parentChain=${parent.id} version=${v.id} parentRun=${run.id} childRun=${childNode.childRunId}`);
  await until(async()=> (await api(`${c}/nodes`)).some(n=>n.nodeCode==='a'&&n.status==='RUNNING'),'child A running');
  async function command(prefix,action) {
    const s=await api(`${prefix}/control`);
    return api(`${prefix}/control`,'POST',{commandId:randomUUID(),action,expectedVersion:s.version,reason:'父子链独立暂停验收'});
  }
  await command(c,'PAUSE');
  await command(p,'PAUSE');
  await until(async()=> (await api(`${p}/control`)).phase==='PAUSED','parent drained');
  await until(async()=> (await api(`${c}/control`)).phase==='PAUSED','child drained');
  if (!(await api(`${c}/control`)).inheritedPause) throw new Error('Missing inherited pause');
  await command(p,'RESUME');
  await new Promise(resolve=>setTimeout(resolve,4000));
  const childStatus=await api(`${c}/control`);
  const childNodes=await api(`${c}/nodes`), parentNodes=await api(`${p}/nodes`);
  if(childStatus.phase!=='PAUSED'||childStatus.inheritedPause||!childNodes.some(n=>n.nodeCode==='b'&&n.status==='PENDING')||!parentNodes.some(n=>n.nodeCode==='tail'&&n.status==='PENDING')) throw new Error('Parent resume incorrectly cleared child independent pause');
  console.log('PASS parent resume preserves child independent pause and blocks parent tail');
  await command(c,'RESUME');
  await until(async()=> (await api(p)).status==='SUCCESS','parent succeeds after child resume');
  const completed=await api(`${c}/nodes`);
  if(completed.filter(n=>n.nodeCode==='a').length!==1||completed.filter(n=>n.nodeCode==='b').length!==1||completed.some(n=>n.status!=='SUCCESS')) throw new Error('Child tasks duplicated or not successful');
  console.log(`PASS real parent/child drain and resume parentRun=${run.id} childRun=${childNode.childRunId}`);
}
if (process.env.CONTROL_RUN_FAILURE_RETRY === '1') {
  const chainId=Number(process.env.CONTROL_REUSE_CHAIN), taskId=Number(process.env.CONTROL_TAIL_TASK);
  const chain=await api(`/scheduling/chain/${chainId}`);
  if(!chain.code?.startsWith('e2e-control-')||!taskId) throw new Error('Dedicated verification resources required');
  const definition=JSON.stringify({controlFlow:{version:1,start:{x:40,y:160},end:{x:800,y:160},edges:[
    {fromNodeCode:'__chain_start__',toNodeCode:'a'},{fromNodeCode:'b',toNodeCode:'__chain_end__'}]}});
  const version=await api(`/scheduling/chain/${chainId}/version`,'POST',{status:'ACTIVE',definition,
    graphNodes:[{nodeCode:'a',nodeType:'TASK',taskId,overrideParams:JSON.stringify({delayMs:500})},
      {nodeCode:'b',nodeType:'TASK',taskId,overrideParams:JSON.stringify({delayMs:500,fail:true}),maxRetry:0}],
    graphEdges:[{fromNodeCode:'a',toNodeCode:'b'}]});
  const nodes=await api(`/scheduling/chain/${chainId}/version/${version.id}/nodes`);
  const failedNode=nodes.find(n=>n.nodeCode==='b');
  const run=await api(`/scheduling/chain/${chainId}/trigger`,'POST');
  const prefix=`/scheduling/chain/${chainId}/run/${run.id}`;
  console.log(`RUN failure retry chain=${chainId} version=${version.id} run=${run.id}`);
  await until(async()=>['FAILED','PARTIAL_FAILED'].includes((await api(prefix)).status),'initial business failure');
  const before=await api(`${prefix}/nodes`);
  if(!before.some(n=>n.nodeCode==='a'&&n.status==='SUCCESS')||!before.some(n=>n.nodeCode==='b'&&n.status==='FAILED')) throw new Error('Failure fixture unexpected');
  await api(`${prefix}/node/${failedNode.id}/retry`,'POST');
  await until(async()=>['FAILED','PARTIAL_FAILED'].includes((await api(prefix)).status),'retried business failure');
  const after=await api(`${prefix}/nodes`), a=after.filter(n=>n.nodeCode==='a'), b=after.filter(n=>n.nodeCode==='b');
  if(a.length!==1||a[0].id!==before.find(n=>n.nodeCode==='a').id||a[0].status!=='SUCCESS'||b.length!==2||b.some(n=>n.status!=='FAILED')||!b.some(n=>Number(n.attemptNo)===2)) throw new Error('Manual retry altered success or overwrote failure attempt');
  console.log(`PASS basic manual retry preserves success and failed attempts run=${run.id}; instances=${after.map(n=>`${n.id}:${n.nodeCode}:${n.status}:attempt${n.attemptNo}`).join(',')}`);
}
if (process.env.CONTROL_RUN_DRAIN === '1') {
  if (process.exitCode) throw new Error('Read access failed; refusing to create fixtures');
  const code = `e2e-control-${Date.now()}`;
  const tasks = [];
  const reuseChain = process.env.CONTROL_REUSE_CHAIN;
  const reuseTasks = (process.env.CONTROL_REUSE_TASKS || '').split(',').filter(Boolean).map(Number);
  if (reuseChain && (reuseTasks.length !== 2 || reuseTasks.some(id => !Number.isSafeInteger(id)))) throw new Error('Explicit two task IDs required');
  if (reuseChain) tasks.push(...reuseTasks.map(id => ({id})));
  else {
  for (const [name, delayMs] of [['a', 15000], ['b', 2000]]) {
    const task = await api('/scheduling/task', 'POST', {code:`${code}-${name}`, name:`验收排空 ${name}`,
      executor:'delayTaskExecutor', params:JSON.stringify({delayMs}), enabled:true, scheduleType:'NONE',
      autoScheduleEnabled:false, blockStrategy:'WAIT', routeStrategy:'ROUND', timeoutSec:60, maxRetry:0});
    tasks.push(task); console.log(`CREATED taskId=${task.id}`);
  }
  }
  const chain = reuseChain ? await api(`/scheduling/chain/${Number(reuseChain)}`) : await api('/scheduling/chain', 'POST', {code, name:`验收排空 ${code}`, enabled:true});
  if (reuseChain && !chain.code?.startsWith('e2e-control-')) throw new Error('Refusing to reuse non-verification chain');
  console.log(`CREATED chainId=${chain.id}; no automatic schedule configured`);
  const nodes = [
    ...tasks.map((task,i) => ({nodeCode:i ? 'b':'a', nodeType:'TASK', name:i ? '后继':'排空中的任务', taskId:task.id})),
  ];
  const codes = nodes.map(n => n.nodeCode);
  const definition = JSON.stringify({controlFlow:{version:1,start:{x:40,y:160},end:{x:800,y:160},edges:[
    {fromNodeCode:'__chain_start__',toNodeCode:'a'},{fromNodeCode:'b',toNodeCode:'__chain_end__'}]}});
  const version = await api(`/scheduling/chain/${chain.id}/version`, 'POST', {status:'ACTIVE', definition,
    graphNodes:nodes, graphEdges:codes.slice(1).map((to,i) => ({fromNodeCode:codes[i], toNodeCode:to}))});
  console.log(`PUBLISHED versionId=${version.id}`);
  const run = await api(`/scheduling/chain/${chain.id}/trigger`, 'POST');
  console.log(`RUN runId=${run.id}`);
  const prefix = `/scheduling/chain/${chain.id}/run/${run.id}`;
  await until(async () => (await api(`${prefix}/nodes`)).some(n => n.nodeCode==='a' && n.status==='RUNNING'), 'A running');
  let control = await api(`${prefix}/control`);
  const pauseCommand = {commandId:randomUUID(), action:'PAUSE', expectedVersion:control.version, reason:'真实业务验收排空'};
  control = await api(`${prefix}/control`, 'POST', pauseCommand);
  if (!['PAUSING','PAUSED'].includes(control.phase)) throw new Error('Pause not accepted');
  const duplicate = await api(`${prefix}/control`, 'POST', pauseCommand);
  if (duplicate.version !== control.version) throw new Error('Duplicate pause created another ledger entry');
  console.log(`PASS pause idempotency runId=${run.id}; ledgerVersion=${control.version}`);
  async function expectConflict(body, label) {
    try { await api(`${prefix}/control`, 'POST', body); }
    catch (e) { if (e.message.includes('HTTP 409')) { console.log(`PASS ${label}`); return; } throw e; }
    throw new Error(`Expected conflict: ${label}`);
  }
  await expectConflict({...pauseCommand, reason:'same key changed payload'}, 'same command key changed payload rejected');
  if (control.phase === 'PAUSING') {
    await expectConflict({commandId:randomUUID(),action:'RESUME',expectedVersion:control.version,reason:'premature resume'}, 'resume before physical drain rejected');
  } else throw new Error('Scenario missed PAUSING window');
  control = await until(async () => { const c = await api(`${prefix}/control`); return c.phase==='PAUSED' && c; }, 'drained');
  let instances = await api(`${prefix}/nodes`);
  if (!instances.some(n => n.nodeCode==='a' && n.status==='SUCCESS') || instances.some(n => n.nodeCode==='b' && n.status!=='PENDING')) throw new Error('Pause did not preserve A success and block B');
  await new Promise(resolve => setTimeout(resolve, 4000));
  instances = await api(`${prefix}/nodes`);
  if (!instances.some(n => n.nodeCode==='b' && n.status==='PENDING') || Number(control.activeExecutions) !== 0) throw new Error('Paused barrier or resource drain failed');
  console.log(`PASS drained runId=${run.id}; A=SUCCESS B=PENDING`);
  await api(`${prefix}/control`, 'POST', {commandId:randomUUID(), action:'RESUME', expectedVersion:control.version, reason:'真实业务验收恢复'});
  await until(async () => (await api(prefix)).status==='SUCCESS', 'chain success');
  await expectConflict({commandId:randomUUID(),action:'PAUSE',expectedVersion:(await api(`${prefix}/control`)).version,reason:'terminal cannot pause'}, 'terminal run pause rejected');
  instances = await api(`${prefix}/nodes`);
  if (instances.filter(n => n.nodeCode==='a').length!==1 || instances.filter(n => n.nodeCode==='b').length!==1) throw new Error('Unexpected repeated task attempt');
  console.log(`PASS real Worker DRAIN/resume runId=${run.id}; instances=${instances.map(n => `${n.id}:${n.nodeCode}:${n.status}`).join(',')}`);
  console.log('Verification definitions and execution history retained for user inspection; no timer enabled');
}
