// Real API verification after creating a task through the UI. Uses a Session storageState,
// never bypasses authentication/CSRF, and retains one manual-only DAG as inspectable evidence.
import { readFile } from 'node:fs/promises'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

const [statePath, taskCode, expectedResult] = process.argv.slice(2)
if (!statePath || !taskCode || !expectedResult) {
  throw new Error('Usage: node scripts/verify-task-management-merge.mjs <session-state.json> <task-code> <expected-result>')
}
const base = process.env.FRONTEND_BASE_URL || 'http://localhost:5173'
const origin = new URL(base)
assert.ok(['localhost', '127.0.0.1'].includes(origin.hostname), 'Local verification only')
const state = JSON.parse(await readFile(statePath, 'utf8'))
const cookies = state.cookies.filter(c => c.domain.replace(/^\./, '') === origin.hostname)
const cookie = cookies.map(c => `${c.name}=${c.value}`).join('; ')
let activeTenantId
async function api(path, method = 'GET', body) {
  const headers = { Accept: 'application/json', Cookie: cookie }
  if (activeTenantId != null) headers['X-Active-Tenant-Id'] = String(activeTenantId)
  if (method !== 'GET') {
    const csrf = await api('/csrf')
    headers[csrf.headerName] = csrf.token
    headers['Content-Type'] = 'application/json'
    headers['X-Idempotency-Key'] = randomUUID()
  }
  const response = await fetch(new URL(path, base), {
    method, headers, redirect: 'error', body: body == null ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  assert.ok(response.ok, `${method} ${path}: HTTP ${response.status}: ${text.slice(0, 400)}`)
  return response.headers.get('content-type')?.includes('application/json') && text ? JSON.parse(text) : text
}
const identity = await api('/sys/users/current')
activeTenantId = identity.activeTenantId
const taskBase=identity.activeScopeType==='PLATFORM'?'/platform/scheduling/tasks':'/sys/scheduling/tasks'
const tasks = await api(`${taskBase}?code=${encodeURIComponent(taskCode)}&size=100`)
const task = tasks.content.find(t => t.code === taskCode)
assert.ok(task, 'Create the verification task in the UI first')
assert.ok(task.typeId == null, 'New task must not depend on a task type')
assert.equal(task.executor, 'upperCaseExecutor')
const dag = await api('/scheduling/dag', 'POST', {
  code: `merge-verification-${randomUUID()}`, name: `任务合并验证 ${taskCode}`,
  description: 'Manual-only verification: task -> DAG -> worker -> execution result/log',
  enabled: true, cronEnabled: false,
})
const version = await api(`/scheduling/dag/${dag.id}/version`, 'POST', { status: 'DRAFT', definition: '{}' })
await api(`/scheduling/dag/${dag.id}/version/${version.id}/node`, 'POST', {
  taskId: task.id, nodeCode: 'uppercase', name: '直接任务执行', overrideParams: '{}',
})
await api(`/scheduling/dag/${dag.id}/version/${version.id}`, 'PUT', { status: 'ACTIVE', definition: '{}' })
await api(`/scheduling/dag/${dag.id}/trigger`, 'POST')
let completed
for (let attempt = 0; attempt < 60; attempt++) {
  const runs = await api(`/scheduling/dag/${dag.id}/runs?size=10`)
  completed = runs.content[0]
  if (['SUCCESS', 'FAILED', 'STOPPED'].includes(completed?.status)) break
  await new Promise(resolve => setTimeout(resolve, 1000))
}
assert.equal(completed?.status, 'SUCCESS', `DAG ${dag.id} did not succeed`)
const nodes = await api(`/scheduling/dag/${dag.id}/run/${completed.id}/nodes`)
assert.equal(nodes.length, 1)
assert.equal(nodes[0].status, 'SUCCESS')
const log = await api(`/scheduling/task-instance/${nodes[0].id}/log`)
assert.ok(JSON.stringify(log).includes(expectedResult), 'Expected executor output absent from execution log')
console.log(JSON.stringify({ taskId: task.id, taskCode, executor: task.executor, typeId: task.typeId ?? null,
  dagId: dag.id, runId: completed.id, instanceId: nodes[0].id, status: completed.status, log }, null, 2))
