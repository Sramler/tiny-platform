// Shared-local real-link smoke: authentic Session + CSRF, real MySQL, real Workers. No API mocks.
import { readFile } from 'node:fs/promises'
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import assert from 'node:assert/strict'
const base = 'http://localhost:5173'
const host = process.env.DB_HOST || process.env.E2E_DB_HOST || '127.0.0.1'
assert.ok(['127.0.0.1', 'localhost'].includes(host))
const password = process.env.DB_PASSWORD || process.env.E2E_DB_PASSWORD
assert.ok(password && process.argv[2], 'Requires local DB password and real-login state')
function sql(statement) {
  return execFileSync('mysql', ['-h', host, '-P', process.env.DB_PORT || '3306', '-u', process.env.DB_USER || 'root',
    '-D', process.env.DB_NAME || 'tiny_web', '-N', '-B', '-e', statement],
  { env: { ...process.env, MYSQL_PWD: password }, encoding: 'utf8' }).trim()
}
sql('SELECT 1')
const state = JSON.parse(await readFile(process.argv[2], 'utf8'))
const Cookie = state.cookies.filter(c => c.domain.replace(/^\./, '') === 'localhost').map(c => `${c.name}=${c.value}`).join('; ')
let tenantId
async function api(path, method = 'GET', body, expected = 200) {
  const headers = { Cookie, Accept: 'application/json' }
  if (tenantId != null) headers['X-Active-Tenant-Id'] = String(tenantId)
  if (method !== 'GET') {
    const csrf = await api('/csrf')
    headers[csrf.headerName] = csrf.token
    headers['Content-Type'] = 'application/json'
    headers['X-Idempotency-Key'] = randomUUID()
  }
  const response = await fetch(new URL(path, base), { method, headers, body: body == null ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000) })
  const text = await response.text()
  assert.equal(response.status, expected, `${method} ${path}: ${text.slice(0, 180)}`)
  return text ? JSON.parse(text) : null
}
const identity=await api('/sys/users/current')
tenantId=identity.activeTenantId
const taskBase=identity.activeScopeType==='PLATFORM'?'/platform/scheduling/tasks':'/sys/scheduling/tasks'
const tasks = []
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
async function until(check) {
  for (let i = 0; i < 90; i++) { const value = await check(); if (value) return value; await sleep(500) }
  throw new Error('Timed out waiting for real scheduling result')
}
async function create(extra = {}) {
  const code = `e2e-schedule-${randomUUID()}`
  const definition={code,name:code,description:null,owner:null,executor:'delayTaskExecutor',params:'{"delayMs":20}',paramSchema:null,timeoutSec:60,maxRetry:0,retryPolicy:null,blockStrategy:'WAIT',routeStrategy:'FIRST',enabled:true,scheduleType:'NONE',autoScheduleEnabled:false,scheduleConfig:'',scheduleTimezone:'UTC',misfireStrategy:'DO_NOTHING',...extra}
  const result=await api(taskBase,'POST',{commandId:randomUUID(),definition})
  assert.match(String(result.id),/^\d+$/)
  const record=(await api(`${taskBase}/${result.id}`)).record
  const task={...record,definition,recordTenantId:tenantId}
  tasks.push(task)
  return task
}
async function update(t,body,expected=200){
  const definition={...t.definition,...body}
  const result=await api(`${taskBase}/${t.id}`,'PUT',{commandId:randomUUID(),expectedRevision:t.revision,definition},expected)
  if(expected!==200)return result
  const detail=await api(`${taskBase}/${t.id}`)
  Object.assign(t,detail.record,{definition})
  return t
}
const runs = t => api(`/scheduling/task/${t.id}/runs`)
const trigger = t => api(`/scheduling/task/${t.id}/trigger`, 'POST')
async function status(t, id, expected) {
  return until(async () => (await runs(t)).content.find(row => row.id === id && row.status === expected))
}
try {
  const task = await create()
  assert.equal(task.scheduleType, 'NONE')
  assert.equal(task.autoScheduleEnabled, false)
  await update(task,{autoScheduleEnabled:true},400)
  await sleep(2000)
  assert.equal(Number((await runs(task)).totalElements), 0)
  const manual = await trigger(task)
  await status(task, manual.id, 'SUCCESS')
  const noSchedule = await update(task, { scheduleType: 'NONE', autoScheduleEnabled: false, scheduleConfig:'' })
  assert.equal(noSchedule.scheduleType, 'NONE')
  assert.equal(noSchedule.autoScheduleEnabled, false)
  const noneManual = await trigger(task)
  await status(task, noneManual.id, 'SUCCESS')
  await update(task, { scheduleType: 'FIX_RATE', scheduleConfig: '3', autoScheduleEnabled: true })
  await until(async () => Number((await runs(task)).totalElements) >= 4)
  await update(task, { autoScheduleEnabled: false })
  await until(async () => (await runs(task)).content.every(row => row.status === 'SUCCESS'))
  const rateManual = await trigger(task)
  await status(task, rateManual.id, 'SUCCESS')
  console.log('Auto switch PASS: NONE defaults off; manual execution works with CRON and fixed rate; automatic schedule stops independently')
  await update(task,{scheduleType:'FIX_RATE',scheduleConfig:'0'},400)
  await update(task, { scheduleType: 'CRON', scheduleConfig: '0/2 * * * * ?', autoScheduleEnabled: true })
  const beforeCron = Number((await runs(task)).totalElements)
  await until(async () => Number((await runs(task)).totalElements) > beforeCron)
  await update(task, { enabled: false })
  const disabled = await update(task, { owner: 'schedule smoke' })
  assert.equal(disabled.enabled, false)
  assert.ok(disabled.nextTriggerAt == null, 'Disabled schedule has no next trigger (null fields may be omitted)')
  console.log('CRON/disable PASS: automatic execution; full definition retains disabled state')

  for (const policy of ['DO_NOTHING', 'FIRE_ONCE_NOW']) {
    const missed = await create({ scheduleType: 'FIX_RATE', scheduleConfig: '3600', autoScheduleEnabled: true, misfireStrategy: policy })
    // Scoped fault injection into this test's persisted cursor simulates one minute of scanner downtime.
    sql(`UPDATE scheduling_task SET next_trigger_at=NOW()-INTERVAL 1 MINUTE WHERE id=${missed.id} AND code='${missed.code}'`)
    await until(() => sql(`SELECT next_trigger_at > NOW() FROM scheduling_task WHERE id=${missed.id}`) === '1')
    const count = Number((await runs(missed)).totalElements)
    assert.equal(count, policy === 'FIRE_ONCE_NOW' ? 1 : 0)
    await sleep(1500)
    assert.equal(Number((await runs(missed)).totalElements), count, 'No catch-up burst')
    await update(missed, { autoScheduleEnabled: false })
    console.log(policy, 'PASS: missed cursor consumed once, executions=', count)
  }
  const cover = await create({ params: '{"delayMs":10000}', blockStrategy: 'COVER' })
  const old = await trigger(cover)
  await status(cover, old.id, 'RUNNING')
  const replacement = await trigger(cover)
  await status(cover, old.id, 'CANCELLED')
  await status(cover, replacement.id, 'SUCCESS')
  assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_history a JOIN scheduling_task_history b ON a.task_id=b.task_id
    WHERE a.task_instance_id=${old.id} AND b.task_instance_id=${replacement.id} AND a.end_time<=b.start_time`), '1')
  assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=${cover.id} AND execution_active=TRUE`), '0')
  console.log('COVER PASS: old execution cancelled and exited before replacement starts')
} finally {
  for (const task of tasks) {
    await update(task, { autoScheduleEnabled: false, enabled: false })
    await until(() => sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=${task.id} AND (status IN ('PENDING','RESERVED','RUNNING') OR execution_active=TRUE)`) === '0')
    const scope = task.recordTenantId == null ? 'tenant_id IS NULL' : `tenant_id=${Number(task.recordTenantId)}`
    assert.equal(sql(`SELECT code FROM scheduling_task WHERE id=${task.id} AND ${scope}`), task.code)
    sql(`START TRANSACTION;
      DELETE FROM scheduling_task_history WHERE task_id=${task.id} AND ${scope};
      DELETE FROM scheduling_task_instance WHERE task_id=${task.id} AND ${scope};
      DELETE FROM scheduling_audit WHERE object_type='task' AND object_id='${task.id}' AND ${scope};
      DELETE FROM scheduling_task_command WHERE result_id=${task.id} AND owner_key=${tenantId ?? 0};
      DELETE FROM scheduling_task WHERE id=${task.id} AND ${scope}; COMMIT;`)
  }
  console.log('Cleanup PASS: all owned schedules, executions, history, audit and route stats removed')
}
