// Real local dual-worker smoke. Requires real-login storage state and two live Workers.
import { readFile } from 'node:fs/promises'
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import assert from 'node:assert/strict'

const base = process.env.FRONTEND_BASE_URL || 'http://localhost:5173'
const host = process.env.DB_HOST || process.env.E2E_DB_HOST || '127.0.0.1'
assert.ok(['localhost', '127.0.0.1'].includes(new URL(base).hostname))
assert.ok(['localhost', '127.0.0.1'].includes(host))
const password = process.env.DB_PASSWORD || process.env.E2E_DB_PASSWORD
assert.ok(password && process.argv[2], 'Requires DB_PASSWORD and real-login state path')
function sql(statement) {
  return execFileSync('mysql', ['-h', host, '-P', process.env.DB_PORT || '3306',
    '-u', process.env.DB_USER || 'root', '-D', process.env.DB_NAME || 'tiny_web', '-N', '-B', '-e', statement],
  { encoding: 'utf8', env: { ...process.env, MYSQL_PWD: password } }).trim()
}
const nodes = sql("SELECT worker_id FROM scheduling_worker_node WHERE heartbeat_at > NOW() - INTERVAL 20 SECOND ORDER BY node_name, worker_id").split('\n')
assert.equal(nodes.length, 2, 'Exactly two live Workers required')
const state = JSON.parse(await readFile(process.argv[2], 'utf8'))
const cookie = state.cookies.filter(c => c.domain.replace(/^\./, '') === new URL(base).hostname)
  .map(c => `${c.name}=${c.value}`).join('; ')
let tenantId
async function api(path, method = 'GET', body) {
  const headers = { Cookie: cookie, Accept: 'application/json' }
  if (tenantId != null) headers['X-Active-Tenant-Id'] = String(tenantId)
  if (method !== 'GET') {
    const csrf = await api('/csrf')
    headers[csrf.headerName] = csrf.token
    headers['Content-Type'] = 'application/json'
    headers['X-Idempotency-Key'] = randomUUID()
  }
  const response = await fetch(new URL(path, base), { method, headers,
    body: body == null ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000) })
  const text = await response.text()
  assert.equal(response.status, 200, `${method} ${path}: ${text.slice(0, 150)}`)
  return text ? JSON.parse(text) : null
}
const identity=await api('/sys/users/current')
tenantId=identity.activeTenantId
const taskBase=identity.activeScopeType==='PLATFORM'?'/platform/scheduling/tasks':'/sys/scheduling/tasks'
const created = []
async function create(strategy, params = '{"delayMs":1}') {
  const code = `e2e-routing-${randomUUID()}`
  const definition={code,name:code,description:null,owner:null,executor:'delayTaskExecutor',params,paramSchema:null,timeoutSec:60,maxRetry:0,retryPolicy:null,blockStrategy:'WAIT',routeStrategy:strategy,enabled:true,scheduleType:'NONE',autoScheduleEnabled:false,scheduleConfig:'',scheduleTimezone:'UTC',misfireStrategy:'DO_NOTHING'}
  const result=await api(taskBase,'POST',{commandId:randomUUID(),definition})
  const task={...(await api(`${taskBase}/${result.id}`)).record,recordTenantId:tenantId}
  assert.equal(task.routeStrategy, strategy)
  created.push({ ...task, code })
  return task
}
async function wait(task, instance, status = 'SUCCESS') {
  for (let n = 0; n < 90; n++) {
    const runs = await api(`/scheduling/task/${task.id}/runs`)
    const row = runs.content.find(r => r.id === instance.id)
    if (row?.status === status) return row
    assert.notEqual(row?.status, 'FAILED', row?.errorMessage)
    await new Promise(resolve => setTimeout(resolve, 500))
  }
  throw new Error(`Task ${task.id} instance ${instance.id} did not reach ${status}`)
}
async function run(task) {
  return wait(task, await api(`/scheduling/task/${task.id}/trigger`, 'POST'))
}
try {
  for (const strategy of ['FIRST', 'LAST', 'ROUND', 'RANDOM', 'CONSISTENT_HASH',
    'LEAST_FREQUENTLY_USED', 'LEAST_RECENTLY_USED', 'FAILOVER']) {
    const task = await create(strategy)
    const selected = []
    for (let n = 0; n < 3; n++) selected.push((await run(task)).routedWorkerId)
    assert.ok(selected.every(id => nodes.includes(id)))
    if (['FIRST', 'FAILOVER'].includes(strategy)) assert.deepEqual(selected, [nodes[0], nodes[0], nodes[0]])
    if (strategy === 'LAST') assert.deepEqual(selected, [nodes[1], nodes[1], nodes[1]])
    if (['ROUND', 'LEAST_FREQUENTLY_USED', 'LEAST_RECENTLY_USED'].includes(strategy))
      assert.deepEqual(selected, [nodes[0], nodes[1], nodes[0]])
    if (strategy === 'CONSISTENT_HASH') assert.equal(new Set(selected).size, 1)
    console.log(strategy, 'PASS', selected.join(','))
  }
  const busy = await create('BUSYOVER', '{"delayMs":8000}')
  const first = await api(`/scheduling/task/${busy.id}/trigger`, 'POST')
  assert.equal((await wait(busy, first, 'RUNNING')).routedWorkerId, nodes[0])
  const second = await api(`/scheduling/task/${busy.id}/trigger`, 'POST')
  await wait(busy, first)
  assert.equal((await wait(busy, second)).routedWorkerId, nodes[0])
  console.log('BUSYOVER PASS: routing does not bypass task-wide serial execution')
} finally {
  for (const task of created) {
    assert.match(String(task.id), /^\d+$/)
    const scope = task.recordTenantId == null ? 'tenant_id IS NULL' : `tenant_id=${Number(task.recordTenantId)}`
    assert.equal(sql(`SELECT code FROM scheduling_task WHERE id=${task.id} AND ${scope}`), task.code)
    assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=${task.id} AND status IN ('PENDING','RESERVED','RUNNING')`), '0',
      `Active task ${task.id} retained; do not delete running work`)
    sql(`START TRANSACTION;
      DELETE FROM scheduling_task_history WHERE task_id=${task.id} AND ${scope};
      DELETE FROM scheduling_task_instance WHERE task_id=${task.id} AND ${scope};
      DELETE FROM scheduling_audit WHERE object_type='task' AND object_id='${task.id}' AND ${scope};
      DELETE FROM scheduling_task_command WHERE result_id=${task.id} AND owner_key=${tenantId ?? 0};
      DELETE FROM scheduling_task WHERE id=${task.id} AND ${scope}; COMMIT;`)
  }
  console.log('Cleanup PASS: owned tasks, executions, history, audits and cascading route stats removed')
}
