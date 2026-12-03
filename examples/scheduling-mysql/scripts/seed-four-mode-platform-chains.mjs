#!/usr/bin/env node
// 隔离验收环境专用：通过平台 API 创建四条手动任务链并真实触发。
// 退出前禁用依赖临时验收 Worker 的链；不修改既有 801 链。
import { createHmac, randomUUID } from 'node:crypto';

process.loadEnvFile('tiny-platform-ui/.env.e2e.local');
const base = process.env.CHECKPOINT_PLATFORM_URL || 'http://localhost:5175';
const database = process.env.CHECKPOINT_DATABASE;
if (!/^tp_example_[0-9a-f]{12}$/.test(database || '')) throw new Error('需要显式指定本轮隔离示例库 CHECKPOINT_DATABASE');
const username = process.env.E2E_PLATFORM_USERNAME;
const password = process.env.E2E_PLATFORM_PASSWORD;
if (!username || !password) throw new Error('缺少平台专用 E2E 登录身份');
const cookies = new Map();
function absorb(response) {
  for (const value of response.headers.getSetCookie()) {
    const [pair] = value.split(';'); const at = pair.indexOf('=');
    if (at > 0) cookies.set(pair.slice(0, at), pair.slice(at + 1));
  }
}
function cookie() { return [...cookies].map(([key, value]) => `${key}=${value}`).join('; '); }
async function raw(path, options = {}) {
  const response = await fetch(base + path, { redirect: 'manual', signal: AbortSignal.timeout(15000),
    ...options, headers: { Cookie: cookie(), ...(options.headers || {}) } });
  absorb(response); return response;
}
async function csrf() {
  const response = await raw('/csrf');
  if (!response.ok) throw new Error(`CSRF HTTP ${response.status}`);
  return response.json();
}
function totp(secret) {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'; let bits = '';
  for (const char of secret.replace(/=+$/g, '').replace(/\s+/g, '').toUpperCase()) {
    const index = alphabet.indexOf(char); if (index < 0) throw new Error('无效 TOTP 配置');
    bits += index.toString(2).padStart(5, '0');
  }
  const bytes = []; for (let i = 0; i + 8 <= bits.length; i += 8) bytes.push(parseInt(bits.slice(i, i + 8), 2));
  const counter = Buffer.alloc(8); counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)));
  const digest = createHmac('sha1', Buffer.from(bytes)).update(counter).digest();
  const at = digest[19] & 15;
  const value = ((digest[at] & 127) << 24) | (digest[at + 1] << 16) | (digest[at + 2] << 8) | digest[at + 3];
  return String(value % 1000000).padStart(6, '0');
}
async function login() {
  let token = await csrf();
  const body = new URLSearchParams({ username, password, authenticationProvider: 'LOCAL',
    authenticationType: 'PASSWORD', redirect: '/', [token.parameterName]: token.token });
  let response = await raw('/auth/login', { method: 'POST', body,
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' } });
  let location = response.headers.get('location') || '';
  if (location.includes('totp-verify')) {
    const code = process.env.E2E_PLATFORM_TOTP_CODE || totp(process.env.E2E_PLATFORM_TOTP_SECRET || '');
    token = await csrf();
    response = await raw('/self/security/totp/check-form', { method: 'POST',
      body: new URLSearchParams({ totpCode: code, redirect: '/', [token.parameterName]: token.token }),
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' } });
    location = response.headers.get('location') || '';
  }
  if (location.includes('/login') || location.includes('totp-verify')) throw new Error(`平台登录失败: ${location}`);
  const current = await api('/sys/users/current');
  if (current.activeScopeType !== 'PLATFORM') throw new Error('当前会话不是平台域，拒绝创建');
}
async function api(path, method = 'GET', body) {
  const headers = {};
  if (method !== 'GET') {
    const token = await csrf(); headers[token.headerName] = token.token;
    headers['Content-Type'] = 'application/json'; headers['X-Idempotency-Key'] = randomUUID();
  }
  const response = await raw(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  if (!response.ok) throw new Error(`${method} ${path}: HTTP ${response.status} ${(await response.text()).slice(0, 350)}`);
  const value = await response.text(); return value ? JSON.parse(value) : null;
}
async function until(path, expected, label) {
  const end = Date.now() + 180000;
  while (Date.now() < end) {
    const value = await api(path);
    if (expected(value)) return value;
    await new Promise(resolve => setTimeout(resolve, 1000));
  }
  throw new Error(`${label} 超时；保留原始运行记录，禁止自动重试`);
}
await login();
const executors = await api('/scheduling/executors?capabilities=true');
const descriptors = JSON.stringify(executors);
for (const target of ['bean:mysqlCheckpointBean', 'http:mysqlCheckpointHttp', 'grpc:mysqlCheckpointGrpc', 'shell:localSshVerification']) {
  if (!descriptors.includes(target)) throw new Error(`当前 Worker 缺少 ${target}，停止创建`);
}
const suffix = database.slice(-12);
const modes = [
  ['BEAN', 'bean:mysqlCheckpointBean', { datasetKey: 'e2e_unload_12345678' }],
  ['SHELL', 'shell:localSshVerification', { batchDate: new Date().toISOString().slice(0, 10) }],
  ['HTTP', 'http:mysqlCheckpointHttp', { datasetKey: 'e2e_unload_12345678' }],
  ['GRPC', 'grpc:mysqlCheckpointGrpc', { datasetKey: 'e2e_unload_12345678' }],
];
const created = [];
try {
  for (const [mode, executor, params] of modes) {
    const code = `PLATFORM_ACCEPT_${mode}_${suffix}`;
    const task = await api('/scheduling/task', 'POST', { code: `platform_accept_task_${mode.toLowerCase()}_${suffix}`,
      name: `${mode} 隔离验收任务`, executor, params: JSON.stringify(params), enabled: true,
      scheduleType: 'NONE', autoScheduleEnabled: false, blockStrategy: 'WAIT', routeStrategy: 'FIRST', timeoutSec: 600, maxRetry: 0 });
    const chain = await api('/scheduling/chain', 'POST', { code, name: `${mode} 模式验收链`,
      description: `隔离示例库 ${database}；手动触发，验收结束禁用临时 Worker 依赖`, enabled: true,
      executionStrategy: 'NEW', parameterStrategy: 'NONE' });
    created.push({ mode, taskId: task.id, chainId: chain.id });
    const nodeCode = `verify_${mode.toLowerCase()}`;
    const definition = JSON.stringify({ controlFlow: { version: 1, start: { x: 120, y: 240 }, end: { x: 680, y: 240 },
      edges: [{ fromNodeCode: '__chain_start__', toNodeCode: nodeCode },
        { fromNodeCode: nodeCode, toNodeCode: '__chain_end__' }] } });
    const version = await api(`/scheduling/chain/${chain.id}/version`, 'POST', { status: 'ACTIVE', definition,
      graphNodes: [{ nodeCode, nodeType: 'TASK', taskId: task.id, name: `${mode} 验证`,
        meta: JSON.stringify({ x: 340, y: 220 }) }], graphEdges: [] });
    const run = await api(`/scheduling/chain/${chain.id}/trigger`, 'POST');
    console.log(`TRIGGER ${mode} chain=${chain.id} task=${task.id} version=${version.id} run=${run.id}`);
    const terminal = await until(`/scheduling/chain/${chain.id}/run/${run.id}`,
      value => ['SUCCESS', 'FAILED', 'CANCELLED', 'UNKNOWN'].includes(value.status), `${mode} 任务链`);
    console.log(`RESULT ${mode} chain=${chain.id} run=${run.id} status=${terminal.status}`);
    if (terminal.status !== 'SUCCESS') throw new Error(`${mode} 实际执行未成功`);
  }
} finally {
  for (const item of created) {
    if (item.mode === 'SHELL') continue;
    await api(`/scheduling/chain/${item.chainId}`, 'PUT', { name: `${item.mode} 模式验收链`, enabled: false });
    await api(`/scheduling/task/${item.taskId}`, 'PUT', { name: `${item.mode} 隔离验收任务`, enabled: false });
    console.log(`DISABLED temporary ${item.mode} chain=${item.chainId} task=${item.taskId}`);
  }
}
