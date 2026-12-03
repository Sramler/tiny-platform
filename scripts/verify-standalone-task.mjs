// Local real-link API smoke. Auth state must come from the real login helper.
// No mocks/Bearer. Creates its own task; finally removes its task/instance/history/audit chain.
import { readFile } from 'node:fs/promises'
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import assert from 'node:assert/strict'

const [statePath] = process.argv.slice(2)
assert.ok(statePath, 'Usage: node scripts/verify-standalone-task.mjs <real-login-state.json>')
const base = process.env.FRONTEND_BASE_URL || 'http://localhost:5173'
const origin = new URL(base)
assert.ok(['localhost', '127.0.0.1'].includes(origin.hostname), 'Local smoke only')
const dbHost = process.env.DB_HOST || process.env.E2E_DB_HOST || '127.0.0.1'
assert.ok(['localhost', '127.0.0.1'].includes(dbHost), 'Cleanup is local DB only')
const password = process.env.DB_PASSWORD || process.env.E2E_DB_PASSWORD
assert.ok(password, 'DB_PASSWORD required for symmetric cleanup')
function sql(statement) {
  return execFileSync(process.env.MYSQL_BIN || 'mysql', ['-h', dbHost,
    '-P', process.env.DB_PORT || process.env.E2E_DB_PORT || '3306',
    '-u', process.env.DB_USER || process.env.E2E_DB_USER || 'root',
    '-D', process.env.DB_NAME || process.env.E2E_DB_NAME || 'tiny_web', '-N', '-B', '-e', statement],
  { env: { ...process.env, MYSQL_PWD: password }, encoding: 'utf8' }).trim()
}
sql('SELECT 1') // Fail before writing if cleanup prerequisites are unavailable.
const state = JSON.parse(await readFile(statePath, 'utf8'))
const cookie = state.cookies.filter(c => c.domain.replace(/^\./, '') === origin.hostname)
  .map(c => `${c.name}=${c.value}`).join('; ')
let tenantId
async function api(path, method = 'GET', body, key = randomUUID(), expected = 200) {
  const headers = { Accept: 'application/json', Cookie: cookie }
  if (tenantId != null) headers['X-Active-Tenant-Id'] = String(tenantId)
  if (method !== 'GET') {
    const csrf = await api('/csrf')
    headers[csrf.headerName] = csrf.token
    headers['Content-Type'] = 'application/json'
    headers['X-Idempotency-Key'] = key
  }
  const response = await fetch(new URL(path, base), { method, headers, redirect: 'error',
    body: body === undefined ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000) })
  const text = await response.text()
  assert.equal(response.status, expected, `${method} ${path}: ${text.slice(0, 200)}`)
  // Log endpoint returns a string body (including plain failure text); don't parse by content type alone.
  if (path.endsWith('/log')) return text
  return text && response.headers.get('content-type')?.includes('application/json') ? JSON.parse(text) : text
}
const identity = await api('/sys/users/current')
tenantId = identity.activeTenantId
const code = `e2e-standalone-${randomUUID()}`
let task
let definition={code,name:code,description:null,owner:null,executor:'upperCaseExecutor',params:'{"message":"standalone verified"}',paramSchema:null,timeoutSec:60,maxRetry:0,retryPolicy:null,blockStrategy:'WAIT',routeStrategy:'FIRST',enabled:true,scheduleType:'NONE',autoScheduleEnabled:false,scheduleConfig:'',scheduleTimezone:'UTC',misfireStrategy:'DO_NOTHING'}
const taskBase=identity.activeScopeType==='PLATFORM'?'/platform/scheduling/tasks':'/sys/scheduling/tasks'
async function updateDefinition(patch,expected=200){
  const proposed={...definition,...patch}
  const result=await api(`${taskBase}/${task.id}`,'PUT',{commandId:randomUUID(),expectedRevision:task.revision,definition:proposed},randomUUID(),expected)
  if(expected===200){definition=proposed;task={...task,...result}}
  return result
}
try {
  task = {...await api(taskBase,'POST',{commandId:randomUUID(),definition}),recordTenantId:tenantId}
  const detail=await api(`${taskBase}/${task.id}`)
  assert.equal(detail.record.typeId,null)
  assert.equal(detail.record.concurrencyPolicy,'SINGLETON')
  await updateDefinition({concurrencyPolicy:'PARALLEL'},400)
  await updateDefinition({blockStrategy:'UNSUPPORTED'},400)
  const key = randomUUID()
  const instance = await api(`/scheduling/task/${task.id}/trigger`, 'POST', undefined, key)
  await api(`/scheduling/task/${task.id}/trigger`, 'POST', undefined, key, 409)
  assert.ok(instance.dagRunId == null && instance.dagId == null && instance.dagVersionId == null)
  await updateDefinition({ name: code, params: '{"message":"edited afterwards"}' })
  let runs
  for (let n = 0; n < 45; n++) {
    runs = await api(`/scheduling/task/${task.id}/runs`)
    if (['SUCCESS', 'FAILED'].includes(runs.content[0]?.status)) break
    await new Promise(resolve => setTimeout(resolve, 1000))
  }
  assert.equal(Number(runs.totalElements), 1)
  assert.equal(runs.content[0].status, 'SUCCESS')
  const log = await api(`/scheduling/task-instance/${instance.id}/log`)
  assert.ok(JSON.stringify(log).includes('STANDALONE VERIFIED'))
  // Failure/retry uses the same native Worker pipeline, not a UI-only simulation.
  await updateDefinition({ name: code, executor: 'delayTaskExecutor',
    params: '{"delayMs":1,"fail":true}', maxRetry: 1, retryPolicy: '{"delaySec":1}' })
  const failedInstance = await api(`/scheduling/task/${task.id}/trigger`, 'POST')
  let failed
  for (let n = 0; n < 45; n++) {
    const result = await api(`/scheduling/task/${task.id}/runs`)
    failed = result.content.find(row => row.id === failedInstance.id)
    if (failed?.status === 'FAILED') break
    await new Promise(resolve => setTimeout(resolve, 1000))
  }
  assert.equal(failed?.status, 'FAILED')
  assert.equal(Number(failed.attemptNo), 2)
  const failureLog = await api(`/scheduling/task-instance/${failedInstance.id}/log`)
  assert.ok(JSON.stringify(failureLog).includes('模拟执行失败'))
  // Real Worker blocking strategy: an overlapping dispatch is discarded, not executed/retried.
  await updateDefinition({ name: code, executor: 'delayTaskExecutor',
    params: '{"delayMs":8000}', blockStrategy: 'DISCARD', maxRetry: 3 })
  const blocker = await api(`/scheduling/task/${task.id}/trigger`, 'POST')
  async function waitForRun(id, statuses) {
    for (let n = 0; n < 45; n++) {
      const page = await api(`/scheduling/task/${task.id}/runs`)
      const row = page.content.find(value => value.id === id)
      if (row && statuses.includes(row.status)) return row
      await new Promise(resolve => setTimeout(resolve, 500))
    }
    throw new Error(`Run ${id} did not reach ${statuses}`)
  }
  await waitForRun(blocker.id, ['RUNNING'])
  const discarded = await api(`/scheduling/task/${task.id}/trigger`, 'POST')
  const discardedResult = await waitForRun(discarded.id, ['FAILED'])
  assert.equal(Number(discardedResult.attemptNo), 1)
  assert.ok(discardedResult.errorMessage.includes('BLOCK_DISCARDED'))
  assert.ok((await api(`/scheduling/task-instance/${discarded.id}/log`)).includes('BLOCK_DISCARDED'))
  await waitForRun(blocker.id, ['SUCCESS'])
  // Update without concurrencyPolicy must preserve SINGLETON, and queued snapshots keep WAIT.
  await updateDefinition({ name: code, blockStrategy: 'WAIT', params: '{"delayMs":3000}' })
  const waitingFirst = await api(`/scheduling/task/${task.id}/trigger`, 'POST')
  await waitForRun(waitingFirst.id, ['RUNNING'])
  const waitingSecond = await api(`/scheduling/task/${task.id}/trigger`, 'POST')
  await updateDefinition({ name: code, blockStrategy: 'DISCARD' })
  await waitForRun(waitingFirst.id, ['SUCCESS'])
  await waitForRun(waitingSecond.id, ['SUCCESS'])
  console.log('Blocking PASS: DISCARD fails once with log; WAIT completes; queued policy snapshot isolated')
  await updateDefinition({ name: code, enabled: false })
  await api(`/scheduling/task/${task.id}/trigger`, 'POST', undefined, randomUUID(), 403)
  console.log(JSON.stringify({ taskId: task.id, instanceId: instance.id, status: 'SUCCESS',
    idempotency: 'PASS', disabledRejection: 'PASS', snapshotIsolation: 'PASS',
    retry: { status: failed.status, attemptNo: failed.attemptNo }, log }))
} finally {
  if (task) {
    assert.match(String(task.id), /^\d+$/)
    const scope = task.recordTenantId == null ? 'tenant_id IS NULL' : `tenant_id = ${Number(task.recordTenantId)}`
    assert.equal(sql(`SELECT code FROM scheduling_task WHERE id=${task.id} AND ${scope}`), code)
    // Avoid deleting a task that is still executing on a failed smoke run.
    const active = sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=${task.id} AND status IN ('PENDING','RUNNING','RESERVED')`)
    assert.equal(active, '0', `Task ${task.id} still queued/running; cleanup retained for safety`)
    sql(`START TRANSACTION;
      DELETE FROM scheduling_task_history WHERE task_id=${task.id} AND ${scope};
      DELETE FROM scheduling_task_instance WHERE task_id=${task.id} AND ${scope};
      DELETE FROM scheduling_audit WHERE object_type='task' AND object_id='${task.id}' AND ${scope};
      DELETE FROM scheduling_task_command WHERE result_id=${task.id} AND owner_key=${tenantId ?? 0};
      DELETE FROM scheduling_task WHERE id=${task.id} AND ${scope}; COMMIT;`)
    assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task WHERE id=${task.id}`), '0')
    console.log('Cleanup PASS: smoke task, instances, execution history and scheduling audit removed')
  }
}
