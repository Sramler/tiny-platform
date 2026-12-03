// Shared-env real-link: real Session login state, UI create/trigger/logs, real local HTTP/gRPC/processes.
// No route mocks, fake tokens or internal Vue calls. Default symmetric cleanup; explicit demo retention is optional.
import { chromium, expect } from '../tiny-platform-ui/node_modules/@playwright/test/index.mjs'
import { execFileSync } from 'node:child_process'
import { mkdir, writeFile } from 'node:fs/promises'
import { randomUUID } from 'node:crypto'
import assert from 'node:assert/strict'

const state = process.argv[2]
assert.ok(state, 'Usage: node scripts/verify-job-handler-demo.mjs <real-auth-state> [--keep-examples]')
const keep = process.argv.includes('--keep-examples')
const base = process.env.FRONTEND_BASE_URL || 'http://localhost:5173'
assert.ok(['localhost', '127.0.0.1'].includes(new URL(base).hostname))
const host = process.env.E2E_DB_HOST || '127.0.0.1'
assert.ok(['localhost', '127.0.0.1'].includes(host))
assert.ok(process.env.E2E_DB_PASSWORD, 'Cleanup DB credentials required before creating fixtures')
function sql(statement) {
  return execFileSync(process.env.MYSQL_BIN || 'mysql', ['-h', host, '-P', process.env.E2E_DB_PORT || '3306',
    '-u', process.env.E2E_DB_USER || 'root', '-D', process.env.E2E_DB_NAME || 'tiny_web', '-N', '-B', '-e', statement],
    { env: { ...process.env, MYSQL_PWD: process.env.E2E_DB_PASSWORD }, encoding: 'utf8' }).trim()
}
sql('SELECT 1')
const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ storageState: state, viewport: { width: 1500, height: 1050 } })
const page = await context.newPage()
page.setDefaultTimeout(15000)
const tasks = [], evidence = [], errors = []
page.on('pageerror', error => errors.push(error.message))
const prefix = `${keep ? 'demo_handler' : 'e2e_handler_demo'}_${randomUUID().slice(0, 8)}`
await mkdir('output/playwright/job-handler-demo', { recursive: true })
let passed = false
async function select(label, option) {
  const select = page.locator(`.ant-select[aria-label="${label}"]`)
  await select.click()
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option').filter({ hasText: option }).first().click()
}
async function closeDialog(dialog) {
  await dialog.getByRole('button', { name: 'Close', exact: true }).click()
  await expect(dialog).toBeHidden()
}
async function updateTask(task, body) {
  const identity = await (await context.request.get(`${base}/sys/users/current`)).json()
  const csrf = await (await context.request.get(`${base}/csrf`)).json()
  const headers={ [csrf.headerName]: csrf.token, ...(identity.activeTenantId == null ? {} : { 'X-Active-Tenant-Id': String(identity.activeTenantId) }) }
  const taskBase=identity.activeScopeType==='PLATFORM'?'/platform/scheduling/tasks':'/sys/scheduling/tasks'
  const current=await context.request.get(`${base}${taskBase}/${task.id}`,{headers})
  assert.equal(current.status(),200)
  const detail=await current.json()
  const fields=['code','name','executor','owner','timeoutSec','maxRetry','blockStrategy','routeStrategy','enabled','scheduleType','autoScheduleEnabled','scheduleConfig','scheduleTimezone','misfireStrategy']
  const definition={...Object.fromEntries(fields.map(key=>[key,detail.record[key]])),description:detail.description,params:detail.params,paramSchema:detail.paramSchema,retryPolicy:detail.retryPolicy,...body}
  const response = await context.request.put(`${base}${taskBase}/${task.id}`, {headers,data:{commandId:randomUUID(),expectedRevision:detail.record.revision,definition}})
  assert.equal(response.status(), 200)
}
async function runTask(task, expected = 'SUCCESS', async = false) {
  const row = page.getByRole('row').filter({ hasText: task.code })
  await row.getByRole('button', { name: '执行一次', exact: true }).click()
  const triggered = page.waitForResponse(r => r.url().endsWith(`/scheduling/task/${task.id}/trigger`) && r.request().method() === 'POST')
  await page.locator('.ant-popover:visible').getByRole('button', { name: /确.*定/ }).click()
  const response = await triggered
  assert.equal(response.status(), 200)
  const instance = await response.json()
  const dialog = page.getByRole('dialog', { name: `独立执行记录：${task.name}` })
  await expect(dialog).toBeVisible()
  let sawRunning = false, finalRow
  for (let n = 0; n < 90; n++) {
    await dialog.getByRole('button', { name: '刷新状态' }).click()
    const row = dialog.getByRole('row').filter({ has: page.getByRole('cell', { name: String(instance.id), exact: true }) })
    if (await row.count()) {
      if (await row.getByRole('cell', { name: 'RUNNING', exact: true }).count()) sawRunning = true
      if (await row.getByRole('cell', { name: expected, exact: true }).count()) { finalRow = row; break }
    }
    await page.waitForTimeout(500)
  }
  assert.ok(finalRow, `Instance ${instance.id} did not reach ${expected}`)
  if (async) assert.ok(sawRunning, 'Async acceptance must be visible as RUNNING before terminal result')
  await finalRow.getByRole('button', { name: '执行日志' }).click()
  const log = page.getByRole('dialog', { name: '执行日志', exact: true })
  await expect(log).toBeVisible()
  if (expected === 'SUCCESS') await expect(log).toContainText(/"sum"\s*:\s*42/)
  else await expect(log).toContainText('DEMO_REQUESTED_FAILURE')
  // Wait for the modal entrance transform to finish before retaining visual evidence.
  await expect.poll(async () => (await log.locator('.ant-modal').boundingBox())?.width ?? 0).toBeGreaterThanOrEqual(799)
  await page.screenshot({ path: `output/playwright/job-handler-demo/${task.code}-${expected}.png`, fullPage: true })
  const persisted = sql(`SELECT CONCAT(status,':',attempt_no,':',execution_active) FROM scheduling_task_instance WHERE id=${Number(instance.id)} AND tenant_id IS NULL`)
  assert.equal(persisted, `${expected}:${expected === 'FAILED' ? 2 : 1}:0`)
  const ledger = sql(`SELECT CONCAT(phase,':',local_exited,':',consumed) FROM scheduling_handler_execution WHERE instance_id=${Number(instance.id)} AND tenant_id IS NULL ORDER BY attempt_no DESC LIMIT 1`)
  assert.equal(ledger, `${expected}:1:1`)
  const listResponse = await context.request.get(`${base}/scheduling/execution-log?taskId=${task.id}&size=20`)
  assert.equal(listResponse.status(), 200)
  assert.ok((await listResponse.json()).content.some(row => String(row.id) === String(instance.id)))
  const detailResponse = await context.request.get(`${base}/scheduling/execution-log/${instance.id}`)
  assert.equal(detailResponse.status(), 200)
  const detail = await detailResponse.json()
  assert.equal(detail.instance.dispatchStatus, 'DISPATCHED')
  assert.ok(detail.events.some(event => event.event === 'OUTPUT'), 'business output persisted')
  assert.ok(detail.events.some(event => event.event === 'SUBMITTING'), 'submission timeline persisted')
  assert.ok(detail.attempts.some(attempt => attempt.status === expected))
  if (expected === 'FAILED') {
    const first = await (await context.request.get(`${base}/scheduling/execution-log/${instance.id}?attempt=1`)).json()
    assert.ok(first.events.every(event => Number(event.attempt) === 1))
    assert.equal(first.attempts.length, 2)
  }
  evidence.push({ handler: task.executor, taskId: task.id, instanceId: instance.id, expected, sawRunning, persisted, ledger })
  await closeDialog(log); await closeDialog(dialog)
}
try {
  await page.goto(`${base}/platform/scheduling/task`)
  await expect(page.getByRole('button', { name: 'plus 新建', exact: true })).toBeVisible({ timeout: 30000 })
  for (const mode of ['BEAN', 'SHELL', 'HTTP', 'GRPC']) {
    for (const async of [false, true]) {
      const handler = `${mode.toLowerCase()}:demo${{ BEAN: 'Bean', SHELL: 'Shell', HTTP: 'Http', GRPC: 'Grpc' }[mode]}${async ? 'Async' : 'Sync'}`
      const code = `${prefix}_${mode}_${async ? 'async' : 'sync'}`
      await page.getByRole('button', { name: 'plus 新建', exact: true }).click()
      const form = page.getByRole('dialog', { name: '新建任务', exact: true })
      await form.getByPlaceholder('请输入任务编码').fill(code)
      await form.getByPlaceholder('请输入名称', { exact: true }).fill(`示例 ${mode} ${async ? '异步回调' : '同步返回'}`)
      await form.getByPlaceholder('请输入描述').fill('本地隔离演示：17 + 25 = 42；异步先受理后回调，禁止用于真实业务。')
      await select('调度类型', '无（仅手动或任务链触发）')
      await select('运行模式', { BEAN: 'BEAN', SHELL: 'Shell', HTTP: 'HTTP', GRPC: 'gRPC' }[mode])
      const handlerSelect = page.locator('.ant-select[aria-label="JobHandler"]')
      await handlerSelect.click()
      await handlerSelect.getByRole('combobox').fill(handler)
      await page.locator('.ant-select-dropdown:visible .ant-select-item-option').filter({ hasText: handler }).click()
      await expect(form).toContainText(async ? '异步回调' : '同步返回')
      await form.getByLabel('JSON 参数源码').fill(JSON.stringify({ left: 17, right: 25, delayMs: async ? 4000 : 100 }))
      const created = page.waitForResponse(r => new URL(r.url()).pathname === '/platform/scheduling/tasks' && r.request().method() === 'POST')
      await form.getByRole('button', { name: /保\s*存/ }).click()
      const response = await created
      assert.equal(response.status(), 200)
      const task = {...await response.json(),code,name:`示例 ${mode} ${async ? '异步回调' : '同步返回'}`,executor:handler}; tasks.push(task)
      await expect(form).toBeHidden()
      await runTask(task, 'SUCCESS', async)
      console.log(`PASS ${handler}: task ${task.id}`)
    }
  }
  // Real business failure must retry only after confirmed FAILED, then show the final error in the UI.
  const retryTask = tasks.at(-1)
  await updateTask(retryTask, { params: JSON.stringify({ fail: true, delayMs: 100 }), maxRetry: 1, retryPolicy: '{"delaySec":1}' })
  await runTask(retryTask, 'FAILED')
  await updateTask(retryTask, { params: JSON.stringify({ left: 17, right: 25, delayMs: 4000 }), maxRetry: 0 })
  await runTask(retryTask, 'SUCCESS', true)
  assert.deepEqual(errors, [])
  passed = true
  console.log(`PASS: ${evidence.length} UI create -> trigger -> result -> log -> database checks`)
} catch (error) {
  console.error('Real-link failure:', error)
  await page.screenshot({ path: 'output/playwright/job-handler-demo/failure.png', fullPage: true }).catch(() => {})
  throw error
} finally {
  await writeFile('output/playwright/job-handler-demo/results.json', JSON.stringify({ passed, tasks: tasks.map(({ id, code, executor }) => ({ id, code, executor })), evidence, errors, retained: passed && keep }, null, 2))
  await browser.close()
  if (!(passed && keep)) {
    for (const task of tasks) {
      const id = Number(task.id)
      assert.ok(Number.isSafeInteger(id))
      assert.equal(sql(`SELECT code FROM scheduling_task WHERE id=${id} AND tenant_id IS NULL`), task.code)
      // Await finite fixture completion before cleanup, including test assertion failures.
      for (let n = 0; n < 60; n++) {
        if (sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=${id} AND (execution_active=1 OR status IN ('PENDING','RUNNING','RESERVED'))`) === '0') break
        await new Promise(resolve => setTimeout(resolve, 500))
      }
      assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE task_id=${id} AND (execution_active=1 OR status IN ('PENDING','RUNNING','RESERVED'))`), '0', `Retained active fixture ${id} for safety`)
      sql(`START TRANSACTION;
        DELETE l FROM scheduling_execution_log l JOIN scheduling_task_instance i ON i.id=l.instance_id WHERE i.task_id=${id} AND i.tenant_id IS NULL AND l.tenant_id IS NULL;
        DELETE h FROM scheduling_handler_execution h JOIN scheduling_task_instance i ON i.id=h.instance_id WHERE i.task_id=${id} AND i.tenant_id IS NULL AND h.tenant_id IS NULL;
        DELETE FROM scheduling_task_history WHERE task_id=${id} AND tenant_id IS NULL;
        DELETE FROM scheduling_task_instance WHERE task_id=${id} AND tenant_id IS NULL;
        DELETE FROM scheduling_audit WHERE object_type='task' AND object_id='${id}' AND tenant_id IS NULL;
        DELETE FROM scheduling_task_command WHERE result_id=${id} AND owner_key=0;
        DELETE FROM scheduling_task WHERE id=${id} AND tenant_id IS NULL;
        COMMIT;`)
      assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task WHERE id=${id}`), '0')
    }
    console.log('Cleanup PASS: exact task IDs, ledger, instances, history and task audit removed')
  } else console.log(`Retained ${tasks.length} explicitly requested demo tasks; automatic scheduling is OFF`)
}
