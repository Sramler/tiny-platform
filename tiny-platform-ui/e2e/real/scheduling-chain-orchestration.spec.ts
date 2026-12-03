import { expect, test, type Locator, type Page } from '@playwright/test'
import { fetchSchedulingApi, openSessionApp } from './cross-tenant.helpers'

const parallelChainBaseCode = process.env.E2E_PARALLEL_CHAIN_CODE_BASE ?? 'sales-report-pipeline'
const serialChainBaseCode = process.env.E2E_SERIAL_CHAIN_CODE_BASE ?? 'serial-sales-pipeline'
const retryableFailureChainBaseCode =
  process.env.E2E_RETRYABLE_FAILURE_CHAIN_CODE_BASE ?? 'retryable-failure-pipeline'
const cancellableChainBaseCode =
  process.env.E2E_CANCELLABLE_CHAIN_CODE_BASE ?? 'cancellable-pipeline'
const pauseResumeChainBaseCode =
  process.env.E2E_PAUSE_RESUME_CHAIN_CODE_BASE ?? 'pause-resume-pipeline'
const triggerNodeChainBaseCode =
  process.env.E2E_TRIGGER_NODE_CHAIN_CODE_BASE ?? 'trigger-node-pipeline'

type NodeSnapshot = Record<string, string>
type NodeRecord = {
  instanceId: string
  nodeCode: string
  attemptNo: number
  status: string
}
type CreatedChain = {
  chainId: string
  versionId: string
  chainCode: string
}

type RetryableFailureChain = CreatedChain & {
  unstableTaskId: number
  unstableTaskUpdate: {
    executor: string
    code: string
    name: string
    description: string
    params: string
    timeoutSec: number
    maxRetry: number
    enabled: boolean
  }
}

function chainTableRow(page: Page, chainCode: string): Locator {
  return page.locator('.ant-table-tbody > tr').filter({ hasText: chainCode }).first()
}

function historyTableRows(page: Page): Locator {
  return page.locator('.ant-table-tbody > tr.ant-table-row')
}

function nodeDialog(page: Page): Locator {
  return page.locator('.ant-modal-root .ant-modal').filter({ hasText: '节点执行记录' }).last()
}

async function openAuthenticatedShell(page: Page) {
  await openSessionApp(page, 'primary')
}

async function openChainList(page: Page) {
  await openAuthenticatedShell(page)
  await page.goto('/scheduling/chain')
  if (await page.getByText('CHAIN 列表').first().isVisible().catch(() => false)) {
    return
  }
  await openAuthenticatedShell(page)

  let schedulingMenu = page.getByText(/调度(中心|管理)/).first()
  if (!(await schedulingMenu.isVisible().catch(() => false))) {
    const advancedMenu = page.getByText('高级工具').first()
    if (await advancedMenu.isVisible().catch(() => false)) {
      await advancedMenu.click()
    }
    schedulingMenu = page.getByText(/调度(中心|管理)/).first()
  }

  if (await schedulingMenu.isVisible().catch(() => false)) {
    await schedulingMenu.click()
  }

  const chainMenu = page.getByText(/chain管理/i).first()
  await expect(chainMenu).toBeVisible({ timeout: 30_000 })
  await chainMenu.click()
  await expect(page.getByText('CHAIN 列表').first()).toBeVisible({ timeout: 90_000 })
}

async function filterChainByCode(page: Page, chainCode: string) {
  await page.getByPlaceholder('请输入编码').fill(chainCode)
  await page.getByRole('button', { name: /搜\s*索/ }).click()
  await expect(chainTableRow(page, chainCode)).toBeVisible()
}

async function triggerChainFromList(page: Page, chainCode: string) {
  const row = chainTableRow(page, chainCode)
  await row.getByRole('button', { name: '触发' }).click()
  await page.getByRole('button', { name: '确认触发' }).click()
  await expect(page.getByText('已创建新的手动运行')).toBeVisible()
}

async function callSchedulingApi<T>(
  page: Page,
  method: 'GET' | 'POST' | 'PUT' | 'DELETE',
  path: string,
  body?: unknown
): Promise<T> {
  const response = await fetchSchedulingApi<T>(page, path, { method, body })
  if (response.status < 200 || response.status >= 300) {
    throw new Error(`${method} ${path} failed: ${response.status} ${JSON.stringify(response.payload)}`)
  }
  return response.payload as T
}

type TaskDefinition = import('@tiny-platform/scheduling-ui/api').SchedulingTaskPayload
async function createFixtureTask(page: Page, fixture: Pick<TaskDefinition,'code'|'name'|'executor'> & Partial<TaskDefinition>) {
  const definition: TaskDefinition = {description:null,owner:null,params:'{}',paramSchema:null,timeoutSec:60,maxRetry:0,retryPolicy:null,blockStrategy:'WAIT',routeStrategy:'FIRST',enabled:true,scheduleType:'NONE',autoScheduleEnabled:false,scheduleConfig:'',scheduleTimezone:'UTC',misfireStrategy:'DO_NOTHING',...fixture}
  const commandId = await page.evaluate(() => crypto.randomUUID())
  const result = await callSchedulingApi<{id:string;revision:string}>(page,'POST','/sys/scheduling/tasks',{commandId,definition})
  const id=Number(result.id)
  if(!Number.isSafeInteger(id)) throw new Error('Fixture ID outside safe numeric range')
  return {id}
}
async function updateFixtureTask(page: Page, id: number, patch: Partial<TaskDefinition>) {
  const detail=await callSchedulingApi<{record:Record<string,unknown>;description:string|null;params:string;paramSchema:string|null;retryPolicy:string|null}>(page,'GET',`/sys/scheduling/tasks/${id}`)
  const fields=['code','name','executor','owner','timeoutSec','maxRetry','blockStrategy','routeStrategy','enabled','scheduleType','autoScheduleEnabled','scheduleConfig','scheduleTimezone','misfireStrategy'] as const
  const definition={...Object.fromEntries(fields.map(key=>[key,detail.record[key]])),description:detail.description,params:detail.params,paramSchema:detail.paramSchema,retryPolicy:detail.retryPolicy,...patch}
  const commandId=await page.evaluate(()=>crypto.randomUUID())
  return callSchedulingApi(page,'PUT',`/sys/scheduling/tasks/${id}`,{commandId,expectedRevision:String(detail.record.revision),definition})
}

function buildUniqueCode(base: string) {
  const suffix = `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
  return `${base}-${suffix}`.toLowerCase()
}

async function provisionParallelChain(page: Page): Promise<CreatedChain> {
  const chainCode = buildUniqueCode(parallelChainBaseCode)
  const reportStatType = { executor: 'delayTaskExecutor' }
  const reportSummaryType = { executor: 'loggingTaskExecutor' }

  const userTask = await createFixtureTask(page, {
    executor: reportStatType.executor,
    code: buildUniqueCode('e2e-report-user'),
    name: 'E2E-用户统计',
    description: '并行统计分支：用户',
    params: JSON.stringify({ delayMs: 4000, message: '用户统计' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const orderTask = await createFixtureTask(page, {
    executor: reportStatType.executor,
    code: buildUniqueCode('e2e-report-order'),
    name: 'E2E-订单统计',
    description: '并行统计分支：订单',
    params: JSON.stringify({ delayMs: 3500, message: '订单统计' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const summaryTask = await createFixtureTask(page, {
    executor: reportSummaryType.executor,
    code: buildUniqueCode('e2e-report-summary-task'),
    name: 'E2E-汇总输出',
    description: '并行统计后的归并节点',
    params: JSON.stringify({ message: '日报汇总完成', step: 'summary' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })

  const chain = await callSchedulingApi<{ id: string; revision:string }>(page, 'POST', '/sys/scheduling/chains', {
    commandId: crypto.randomUUID(),
    definition: {
    code: chainCode,
    name: `E2E 销售报表流水线 ${chainCode}`,
    description: '并行子统计 -> 归并汇总',
    enabled: true,
      cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'CONTINUE',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,
    },
  })
  const version = await createPublishedGraph(page,chain,[
{
    nodeCode: 'user_stat',
    taskId: userTask.id,
    name: '用户统计',
    parallelGroup: 'report-root',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'order_stat',
    taskId: orderTask.id,
    name: '订单统计',
    parallelGroup: 'report-root',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'merge_report',
    taskId: summaryTask.id,
    name: '汇总输出',
    meta: JSON.stringify({ e2e: true }),
  }
  ],[
{
    fromNodeCode: 'user_stat',
    toNodeCode: 'merge_report',
  },
{
    fromNodeCode: 'order_stat',
    toNodeCode: 'merge_report',
  }
  ])

  return { chainId: chain.id, versionId: version.id, chainCode }
}

// Owned fixture construction uses complete native commands; there are no partial graph endpoints.
async function createPublishedGraph(page:Page,chain:{id:string;revision:string},nodeDefinitions:Array<{nodeCode:string;taskId:string|number;name:string;parallelGroup?:string;meta?:string}>,dependencies:Array<{fromNodeCode:string;toNodeCode:string}>){
  const nodes=nodeDefinitions.map(node=>({nodeCode:node.nodeCode,nodeType:'TASK',taskId:String(node.taskId),childVersionId:null,name:node.name,overrideParams:null,timeoutSec:null,maxRetry:null,parallelGroup:node.parallelGroup??null,meta:node.meta?JSON.parse(node.meta):null,controlConfig:null}));
  const edges=dependencies.map(edge=>({...edge,condition:null}));
  const flowEdges=[...dependencies,...nodes.filter(node=>!dependencies.some(edge=>edge.toNodeCode===node.nodeCode)).map(node=>({fromNodeCode:'__chain_start__',toNodeCode:node.nodeCode})),...nodes.filter(node=>!dependencies.some(edge=>edge.fromNodeCode===node.nodeCode)).map(node=>({fromNodeCode:node.nodeCode,toNodeCode:'__chain_end__'}))];
  const graph={definition:{editor:'diagram-js',controlFlow:{version:1,start:{x:0,y:0},end:{x:1000,y:0},edges:flowEdges}},nodes,edges};
  const version=await callSchedulingApi<{id:string;revision:string;chainRevision:string}>(page,'POST',`/sys/scheduling/chains/${chain.id}/versions`,{commandId:crypto.randomUUID(),expectedChainRevision:chain.revision,graph});
  await callSchedulingApi(page,'POST',`/sys/scheduling/chains/${chain.id}/versions/${version.id}/publish`,{commandId:crypto.randomUUID(),expectedChainRevision:version.chainRevision,expectedRevision:version.revision,graph});
  return version;
}

async function provisionSerialChain(page: Page): Promise<CreatedChain> {
  const chainCode = buildUniqueCode(serialChainBaseCode)
  const serialType = { executor: 'delayTaskExecutor' }

  const extractTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-serial-extract'),
    name: 'E2E-提取',
    description: '串行阶段 1',
    params: JSON.stringify({ delayMs: 2500, message: 'extract' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const normalizeTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-serial-normalize'),
    name: 'E2E-标准化',
    description: '串行阶段 2',
    params: JSON.stringify({ delayMs: 2000, message: 'normalize' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const aggregateTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-serial-aggregate'),
    name: 'E2E-聚合',
    description: '串行阶段 3',
    params: JSON.stringify({ delayMs: 1500, message: 'aggregate' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const finalizeTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-serial-finalize'),
    name: 'E2E-收尾',
    description: '串行阶段 4',
    params: JSON.stringify({ delayMs: 1000, message: 'finalize' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })

  const chain = await callSchedulingApi<{ id: string; revision:string }>(page, 'POST', '/sys/scheduling/chains', {
    commandId: crypto.randomUUID(),
    definition: {
    code: chainCode,
    name: `E2E 串行流水线 ${chainCode}`,
    description: '串行阶段推进',
    enabled: true,
      cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'CONTINUE',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,
    },
  })
  const version = await createPublishedGraph(page,chain,[
{
    nodeCode: 'extract',
    taskId: extractTask.id,
    name: '提取',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'normalize',
    taskId: normalizeTask.id,
    name: '标准化',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'aggregate',
    taskId: aggregateTask.id,
    name: '聚合',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'finalize',
    taskId: finalizeTask.id,
    name: '收尾',
    meta: JSON.stringify({ e2e: true }),
  }
  ],[
{
    fromNodeCode: 'extract',
    toNodeCode: 'normalize',
  },
{
    fromNodeCode: 'normalize',
    toNodeCode: 'aggregate',
  },
{
    fromNodeCode: 'aggregate',
    toNodeCode: 'finalize',
  }
  ])

  return { chainId: chain.id, versionId: version.id, chainCode }
}

async function provisionRetryableFailureChain(page: Page): Promise<RetryableFailureChain> {
  const chainCode = buildUniqueCode(retryableFailureChainBaseCode)
  const serialType = { executor: 'delayTaskExecutor' }

  const prepareTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-retryable-prepare'),
    name: 'E2E-准备阶段',
    description: '失败前的串行准备节点',
    params: JSON.stringify({ delayMs: 1000, message: 'prepare' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const unstableTaskCode = buildUniqueCode('e2e-retryable-unstable')
  const unstableTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: unstableTaskCode,
    name: 'E2E-不稳定阶段',
    description: '首次执行确定失败，修复后可重试',
    params: JSON.stringify({ delayMs: 800, message: 'unstable', fail: true }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const finalizeTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-retryable-finalize'),
    name: 'E2E-收尾阶段',
    description: '失败节点后的收尾节点',
    params: JSON.stringify({ delayMs: 500, message: 'finalize' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })

  const chain = await callSchedulingApi<{ id: string; revision:string }>(page, 'POST', '/sys/scheduling/chains', {
    commandId: crypto.randomUUID(),
    definition: {
    code: chainCode,
    name: `E2E 可恢复失败流水线 ${chainCode}`,
    description: '串行阶段失败后通过 run 级重试恢复',
    enabled: true,
      cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'CONTINUE',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,
    },
  })
  const version = await createPublishedGraph(page,chain,[
{
    nodeCode: 'prepare',
    taskId: prepareTask.id,
    name: '准备',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'unstable_stage',
    taskId: unstableTask.id,
    name: '不稳定阶段',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'finalize',
    taskId: finalizeTask.id,
    name: '收尾',
    meta: JSON.stringify({ e2e: true }),
  }
  ],[
{
    fromNodeCode: 'prepare',
    toNodeCode: 'unstable_stage',
  },
{
    fromNodeCode: 'unstable_stage',
    toNodeCode: 'finalize',
  }
  ])

  return {
    chainId: chain.id,
    versionId: version.id,
    chainCode,
    unstableTaskId: unstableTask.id,
    unstableTaskUpdate: {
      executor: serialType.executor,
      code: unstableTaskCode,
      name: 'E2E-不稳定阶段',
      description: '首次执行确定失败，修复后可重试',
      params: JSON.stringify({ delayMs: 800, message: 'unstable-recovered', fail: false }),
      timeoutSec: 60,
      maxRetry: 0,
      enabled: true,
    },
  }
}

async function provisionCancellableChain(page: Page): Promise<CreatedChain> {
  const chainCode = buildUniqueCode(cancellableChainBaseCode)
  const serialType = { executor: 'delayTaskExecutor' }

  const longTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-cancel-long'),
    name: 'E2E-长耗时阶段',
    description: '运行中停止时应被取消',
    params: JSON.stringify({ delayMs: 6000, message: 'long-stage' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const downstreamTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-cancel-downstream'),
    name: 'E2E-后继阶段',
    description: '停止后不应执行成功',
    params: JSON.stringify({ delayMs: 500, message: 'downstream' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })

  const chain = await callSchedulingApi<{ id: string; revision:string }>(page, 'POST', '/sys/scheduling/chains', {
    commandId: crypto.randomUUID(),
    definition: {
    code: chainCode,
    name: `E2E 可取消流水线 ${chainCode}`,
    description: '运行中 stop 当前 run',
    enabled: true,
      cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'CONTINUE',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,
    },
  })
  const version = await createPublishedGraph(page,chain,[
{
    nodeCode: 'long_stage',
    taskId: longTask.id,
    name: '长耗时阶段',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'downstream_stage',
    taskId: downstreamTask.id,
    name: '后继阶段',
    meta: JSON.stringify({ e2e: true }),
  }
  ],[
{
    fromNodeCode: 'long_stage',
    toNodeCode: 'downstream_stage',
  }
  ])

  return { chainId: chain.id, versionId: version.id, chainCode }
}

async function provisionPauseResumeChain(page: Page): Promise<CreatedChain> {
  const chainCode = buildUniqueCode(pauseResumeChainBaseCode)
  const serialType = { executor: 'delayTaskExecutor' }

  const prepareTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-pause-prepare'),
    name: 'E2E-长耗时准备',
    description: '给下游节点提供稳定的暂停窗口',
    params: JSON.stringify({ delayMs: 6000, message: 'prepare-for-pause' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const pausedTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-pause-gate'),
    name: 'E2E-待暂停节点',
    description: '在当前 run 里暂停并恢复',
    params: JSON.stringify({ delayMs: 1200, message: 'approval-gate' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const finalizeTask = await createFixtureTask(page, {
    executor: serialType.executor,
    code: buildUniqueCode('e2e-pause-finalize'),
    name: 'E2E-恢复后收尾',
    description: '节点恢复后应继续执行成功',
    params: JSON.stringify({ delayMs: 600, message: 'finalize-after-resume' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })

  const chain = await callSchedulingApi<{ id: string; revision:string }>(page, 'POST', '/sys/scheduling/chains', {
    commandId: crypto.randomUUID(),
    definition: {
    code: chainCode,
    name: `E2E 节点暂停恢复流水线 ${chainCode}`,
    description: '节点暂停后等待恢复再继续执行',
    enabled: true,
      cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'CONTINUE',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,
    },
  })
  const version = await createPublishedGraph(page,chain,[
{
    nodeCode: 'prepare',
    taskId: prepareTask.id,
    name: '准备',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'approval_gate',
    taskId: pausedTask.id,
    name: '待暂停节点',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'finalize',
    taskId: finalizeTask.id,
    name: '收尾',
    meta: JSON.stringify({ e2e: true }),
  }
  ],[
{
    fromNodeCode: 'prepare',
    toNodeCode: 'approval_gate',
  },
{
    fromNodeCode: 'approval_gate',
    toNodeCode: 'finalize',
  }
  ])

  return { chainId: chain.id, versionId: version.id, chainCode }
}

async function provisionTriggerNodeChain(page: Page): Promise<CreatedChain> {
  const chainCode = buildUniqueCode(triggerNodeChainBaseCode)
  const parallelType = { executor: 'delayTaskExecutor' }

  const unstableTask = await createFixtureTask(page, {
    executor: parallelType.executor,
    code: buildUniqueCode('e2e-trigger-node-unstable'),
    name: 'E2E-失败后可手动触发节点',
    description: '先失败，再在同一 run 内手动重新触发',
    params: JSON.stringify({ delayMs: 4000, message: 'unstable-branch', fail: true }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })
  const guardTask = await createFixtureTask(page, {
    executor: parallelType.executor,
    code: buildUniqueCode('e2e-trigger-node-guard'),
    name: 'E2E-长运行保护分支',
    description: '让 run 在失败节点重触发期间保持 RUNNING',
    params: JSON.stringify({ delayMs: 12000, message: 'guard-branch' }),
    timeoutSec: 60,
    maxRetry: 0,
    enabled: true,
  })

  const chain = await callSchedulingApi<{ id: string; revision:string }>(page, 'POST', '/sys/scheduling/chains', {
    commandId: crypto.randomUUID(),
    definition: {
    code: chainCode,
    name: `E2E 节点触发流水线 ${chainCode}`,
    description: '并行分支里失败节点在 RUNNING run 内被重新触发',
    enabled: true,
      cronExpression:null,cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'CONTINUE',chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,
    },
  })
  const version = await createPublishedGraph(page,chain,[
{
    nodeCode: 'unstable_stage',
    taskId: unstableTask.id,
    name: '失败后可重触发节点',
    parallelGroup: 'trigger-root',
    meta: JSON.stringify({ e2e: true }),
  },
{
    nodeCode: 'guard_stage',
    taskId: guardTask.id,
    name: '长运行保护分支',
    parallelGroup: 'trigger-root',
    meta: JSON.stringify({ e2e: true }),
  }
  ],[

  ])

  return { chainId: chain.id, versionId: version.id, chainCode }
}

async function openChainHistoryFromList(page: Page, chainCode: string) {
  const row = chainTableRow(page, chainCode)
  await row.getByRole('button', { name: '历史' }).click()
  await page.waitForURL(/\/scheduling\/chain\/history\?chainId=\d+/)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
}

async function triggerChainViaApi(page: Page, chainId: string | number) {
  await callSchedulingApi(page, 'POST', `/scheduling/chain/${chainId}/trigger`)
}

async function openChainHistory(page: Page, chainId: string | number) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
}

async function readLatestRunSummary(page: Page, chainId: string | number) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  await expect(historyTableRows(page).first()).toBeVisible()
  const row = historyTableRows(page).first()
  return {
    runId: (await row.locator('td').nth(0).innerText()).trim(),
    runNo: (await row.locator('td').nth(1).innerText()).trim(),
    status: (await row.locator('td').nth(3).innerText()).trim(),
    triggerType: (await row.locator('td').nth(5).innerText()).trim(),
  }
}

async function waitForLatestRun(
  page: Page,
  chainId: string | number,
  predicate: (summary: Awaited<ReturnType<typeof readLatestRunSummary>>) => boolean,
  timeoutMs = 60_000
) {
  const deadline = Date.now() + timeoutMs
  let lastSummary: Awaited<ReturnType<typeof readLatestRunSummary>> | null = null

  while (Date.now() < deadline) {
    lastSummary = await readLatestRunSummary(page, chainId)
    if (predicate(lastSummary)) {
      return lastSummary
    }
    await page.waitForTimeout(1_000)
  }

  throw new Error(`运行摘要在 ${timeoutMs}ms 内未满足预期，最后结果: ${JSON.stringify(lastSummary)}`)
}

async function retryLatestRunFromHistory(page: Page, chainId: string | number) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  const row = historyTableRows(page).first()
  const runNo = (await row.locator('td').nth(1).innerText()).trim()
  await row.getByRole('button', { name: '重试本次' }).click()
  await page.getByRole('button', { name: '确认重试' }).click()
  await expect(page.getByText(`已提交运行重试: ${runNo}`)).toBeVisible()
}

async function stopLatestRunFromHistory(page: Page, chainId: string | number) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  const row = historyTableRows(page).first()
  const runNo = (await row.locator('td').nth(1).innerText()).trim()
  await row.getByRole('button', { name: '停止本次' }).click()
  await page.getByRole('button', { name: '确认停止' }).click()
  await expect(page.getByText(`已停止运行: ${runNo}`)).toBeVisible()
}

function extractChainIdFromHistoryUrl(page: Page): number {
  const chainId = Number(new URL(page.url()).searchParams.get('chainId'))
  if (!chainId || Number.isNaN(chainId)) {
    throw new Error(`无法从历史页 URL 解析 chainId: ${page.url()}`)
  }
  return chainId
}

async function openLatestRunNodes(page: Page) {
  await expect(historyTableRows(page).first()).toBeVisible()
  await historyTableRows(page).first().getByRole('button', { name: '节点记录' }).click()
  await expect(nodeDialog(page)).toBeVisible()
}

async function readNodeSnapshot(page: Page): Promise<NodeSnapshot> {
  const dialog = nodeDialog(page)
  const rows = dialog.locator('.ant-table-tbody > tr.ant-table-row')
  const count = await rows.count()
  const snapshot: NodeSnapshot = {}
  for (let index = 0; index < count; index += 1) {
    const row = rows.nth(index)
    const nodeCode = (await row.locator('td').nth(1).innerText()).trim()
    const status = (await row.locator('td').nth(4).innerText()).trim()
    if (nodeCode) {
      snapshot[nodeCode] = status
    }
  }
  return snapshot
}

async function readNodeRecords(page: Page): Promise<NodeRecord[]> {
  const dialog = nodeDialog(page)
  const rows = dialog.locator('.ant-table-tbody > tr.ant-table-row')
  const count = await rows.count()
  const records: NodeRecord[] = []
  for (let index = 0; index < count; index += 1) {
    const row = rows.nth(index)
    const instanceId = (await row.locator('td').nth(0).innerText()).trim()
    const nodeCode = (await row.locator('td').nth(1).innerText()).trim()
    const attemptText = (await row.locator('td').nth(3).innerText()).trim()
    const status = (await row.locator('td').nth(4).innerText()).trim()
    records.push({
      instanceId,
      nodeCode,
      attemptNo: Number(attemptText),
      status,
    })
  }
  return records
}

async function closeNodeDialog(page: Page) {
  const closeButton = nodeDialog(page).locator('.ant-modal-close')
  if (await closeButton.isVisible().catch(() => false)) {
    await closeButton.click()
  }
}

async function reloadHistoryAndOpenNodes(page: Page, chainId: string | number) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  await openLatestRunNodes(page)
}

async function waitForNodeSnapshot(
  page: Page,
  chainId: string | number,
  predicate: (snapshot: NodeSnapshot) => boolean,
  timeoutMs = 60_000
): Promise<NodeSnapshot> {
  const deadline = Date.now() + timeoutMs
  let lastSnapshot: NodeSnapshot = {}

  while (Date.now() < deadline) {
    await reloadHistoryAndOpenNodes(page, chainId)
    lastSnapshot = await readNodeSnapshot(page)
    if (predicate(lastSnapshot)) {
      return lastSnapshot
    }
    await closeNodeDialog(page)
    await page.waitForTimeout(1_000)
  }

  throw new Error(`节点状态在 ${timeoutMs}ms 内未满足预期，最后快照: ${JSON.stringify(lastSnapshot)}`)
}

async function waitForNodeRecords(
  page: Page,
  chainId: string | number,
  predicate: (records: NodeRecord[]) => boolean,
  timeoutMs = 60_000
): Promise<NodeRecord[]> {
  const deadline = Date.now() + timeoutMs
  let lastRecords: NodeRecord[] = []

  while (Date.now() < deadline) {
    await reloadHistoryAndOpenNodes(page, chainId)
    lastRecords = await readNodeRecords(page)
    if (predicate(lastRecords)) {
      return lastRecords
    }
    await closeNodeDialog(page)
    await page.waitForTimeout(1_000)
  }

  throw new Error(`节点明细在 ${timeoutMs}ms 内未满足预期，最后明细: ${JSON.stringify(lastRecords)}`)
}

async function retryNodeFromLatestRun(page: Page, chainId: string | number, nodeCode: string) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  await openLatestRunNodes(page)
  const dialog = nodeDialog(page)
  const failedRow = dialog
    .locator('.ant-table-tbody > tr')
    .filter({ hasText: nodeCode })
    .filter({ hasText: 'FAILED' })
    .first()
  await expect(failedRow).toBeVisible()
  await failedRow.getByRole('button', { name: '重试本节点' }).click()
  await page.getByRole('button', { name: '确认重试' }).click()
  await expect(page.getByText(`已提交节点重试: ${nodeCode}`)).toBeVisible()
}

async function pauseNodeFromLatestRun(page: Page, chainId: string | number, nodeCode: string) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  await openLatestRunNodes(page)
  const dialog = nodeDialog(page)
  const row = dialog.locator('.ant-table-tbody > tr').filter({ hasText: nodeCode }).first()
  await expect(row).toBeVisible()
  await row.getByRole('button', { name: '暂停本节点' }).click()
  await page.getByRole('button', { name: '确认暂停' }).click()
  await expect(page.getByText(`已暂停节点: ${nodeCode}`)).toBeVisible()
}

async function resumeNodeFromLatestRun(page: Page, chainId: string | number, nodeCode: string) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  await openLatestRunNodes(page)
  const dialog = nodeDialog(page)
  const row = dialog.locator('.ant-table-tbody > tr').filter({ hasText: nodeCode }).first()
  await expect(row).toBeVisible()
  await row.getByRole('button', { name: '恢复本节点' }).click()
  await page.getByRole('button', { name: '确认恢复' }).click()
  await expect(page.getByText(`已恢复节点: ${nodeCode}`)).toBeVisible()
}

async function triggerNodeFromLatestRun(page: Page, chainId: string | number, nodeCode: string) {
  await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
  await expect(page.getByText('运行历史列表').first()).toBeVisible()
  await openLatestRunNodes(page)
  const dialog = nodeDialog(page)
  const row = dialog.locator('.ant-table-tbody > tr').filter({ hasText: nodeCode }).first()
  await expect(row).toBeVisible()
  await row.getByRole('button', { name: '触发本节点' }).click()
  await page.getByRole('button', { name: '确认触发' }).click()
  await expect(page.getByText(`已触发节点: ${nodeCode}`)).toBeVisible()
}

async function waitForRunStatus(page: Page, chainId: string | number, expectedStatus: string, timeoutMs = 60_000) {
  const deadline = Date.now() + timeoutMs
  let lastStatus = ''

  while (Date.now() < deadline) {
    await page.goto(`/scheduling/chain/history?chainId=${chainId}`)
    await expect(page.getByText('运行历史列表').first()).toBeVisible()
    await expect(historyTableRows(page).first()).toBeVisible()
    lastStatus = (await historyTableRows(page).first().locator('td').nth(3).innerText()).trim()
    if (lastStatus === expectedStatus) {
      return
    }
    await page.waitForTimeout(1_000)
  }

  throw new Error(`运行状态在 ${timeoutMs}ms 内未收敛到 ${expectedStatus}，最后状态: ${lastStatus}`)
}

test.describe.serial('real scheduling orchestration e2e', () => {
  test('parallel fan-out nodes should merge only after both statistics complete', async ({ page }) => {
    await openAuthenticatedShell(page)
    const { chainId } = await provisionParallelChain(page)
    await triggerChainViaApi(page, chainId)
    await openChainHistory(page, chainId)

    const initialSnapshot = await waitForNodeSnapshot(
      page,
      chainId,
      (snapshot) => ['user_stat', 'order_stat'].every((nodeCode) => nodeCode in snapshot),
      30_000
    )
    expect(initialSnapshot).toMatchObject({
      user_stat: expect.any(String),
      order_stat: expect.any(String),
    })
    expect(initialSnapshot.merge_report).not.toBe('RUNNING')
    expect(initialSnapshot.merge_report).not.toBe('SUCCESS')

    const mergeReleasedSnapshot = await waitForNodeSnapshot(
      page,
      chainId,
      (snapshot) =>
        snapshot.user_stat === 'SUCCESS' &&
        snapshot.order_stat === 'SUCCESS' &&
        (snapshot.merge_report === 'RUNNING' || snapshot.merge_report === 'SUCCESS'),
      60_000
    )
    expect(mergeReleasedSnapshot.user_stat).toBe('SUCCESS')
    expect(mergeReleasedSnapshot.order_stat).toBe('SUCCESS')
    expect(['RUNNING', 'SUCCESS']).toContain(mergeReleasedSnapshot.merge_report)

    const finalSnapshot = await waitForNodeSnapshot(
      page,
      chainId,
      (snapshot) =>
        snapshot.user_stat === 'SUCCESS' &&
        snapshot.order_stat === 'SUCCESS' &&
        snapshot.merge_report === 'SUCCESS',
      60_000
    )
    expect(finalSnapshot).toEqual({
      user_stat: 'SUCCESS',
      order_stat: 'SUCCESS',
      merge_report: 'SUCCESS',
    })

    await waitForRunStatus(page, chainId, 'SUCCESS', 60_000)
    await expect(page.getByText('运行统计')).toBeVisible()
    await expect(page.getByText('总运行次数')).toBeVisible()
    await expect(page.getByText('成功')).toBeVisible()
  })

  test('serial pipeline should release each stage strictly in order', async ({ page }) => {
    await openAuthenticatedShell(page)
    const { chainId } = await provisionSerialChain(page)
    await triggerChainViaApi(page, chainId)
    await openChainHistory(page, chainId)

    const firstStageSnapshot = await waitForNodeSnapshot(
      page,
      chainId,
      (snapshot) => 'extract' in snapshot,
      30_000
    )
    expect(firstStageSnapshot.extract).toBeTruthy()
    expect(firstStageSnapshot.normalize).not.toBe('RUNNING')
    expect(firstStageSnapshot.normalize).not.toBe('SUCCESS')

    const secondStageSnapshot = await waitForNodeSnapshot(
      page,
      chainId,
      (snapshot) =>
        snapshot.extract === 'SUCCESS' &&
        (snapshot.normalize === 'RUNNING' || snapshot.normalize === 'SUCCESS'),
      60_000
    )
    expect(secondStageSnapshot.aggregate).not.toBe('RUNNING')
    expect(secondStageSnapshot.aggregate).not.toBe('SUCCESS')

    const thirdStageSnapshot = await waitForNodeSnapshot(
      page,
      chainId,
      (snapshot) =>
        snapshot.normalize === 'SUCCESS' &&
        (snapshot.aggregate === 'RUNNING' || snapshot.aggregate === 'SUCCESS'),
      60_000
    )
    expect(thirdStageSnapshot.finalize).not.toBe('RUNNING')
    expect(thirdStageSnapshot.finalize).not.toBe('SUCCESS')

    const finalSnapshot = await waitForNodeSnapshot(
      page,
      chainId,
      (snapshot) =>
        snapshot.extract === 'SUCCESS' &&
        snapshot.normalize === 'SUCCESS' &&
        snapshot.aggregate === 'SUCCESS' &&
        snapshot.finalize === 'SUCCESS',
      60_000
    )
    expect(finalSnapshot).toEqual({
      extract: 'SUCCESS',
      normalize: 'SUCCESS',
      aggregate: 'SUCCESS',
      finalize: 'SUCCESS',
    })

    await waitForRunStatus(page, chainId, 'SUCCESS', 60_000)
  })

  test('failed run should be retryable from history after fixing task config', async ({ page }) => {
    await openAuthenticatedShell(page)
    const failureChain = await provisionRetryableFailureChain(page)
    await triggerChainViaApi(page, failureChain.chainId)
    await openChainHistory(page, failureChain.chainId)

    const failedRunSummary = await waitForLatestRun(
      page,
      failureChain.chainId,
      (summary) => ['FAILED', 'PARTIAL_FAILED'].includes(summary.status),
      60_000
    )
    expect(['FAILED', 'PARTIAL_FAILED']).toContain(failedRunSummary.status)
    expect(failedRunSummary.triggerType).toBe('MANUAL')

    const failedSnapshot = await waitForNodeSnapshot(
      page,
      failureChain.chainId,
      (snapshot) =>
        snapshot.prepare === 'SUCCESS' &&
        snapshot.unstable_stage === 'FAILED' &&
        snapshot.finalize !== 'RUNNING' &&
        snapshot.finalize !== 'SUCCESS',
      60_000
    )
    expect(failedSnapshot.prepare).toBe('SUCCESS')
    expect(failedSnapshot.unstable_stage).toBe('FAILED')
    expect(failedSnapshot.finalize).not.toBe('RUNNING')
    expect(failedSnapshot.finalize).not.toBe('SUCCESS')

    await updateFixtureTask(page, failureChain.unstableTaskId, failureChain.unstableTaskUpdate)

    await retryLatestRunFromHistory(page, failureChain.chainId)

    const retryRunSummary = await waitForLatestRun(
      page,
      failureChain.chainId,
      (summary) => summary.triggerType === 'RETRY' && summary.status === 'SUCCESS',
      90_000
    )
    expect(retryRunSummary.triggerType).toBe('RETRY')
    expect(retryRunSummary.status).toBe('SUCCESS')

    const recoveredSnapshot = await waitForNodeSnapshot(
      page,
      failureChain.chainId,
      (snapshot) =>
        snapshot.prepare === 'SUCCESS' &&
        snapshot.unstable_stage === 'SUCCESS' &&
        snapshot.finalize === 'SUCCESS',
      90_000
    )
    expect(recoveredSnapshot).toEqual({
      prepare: 'SUCCESS',
      unstable_stage: 'SUCCESS',
      finalize: 'SUCCESS',
    })
  })

  test('failed node retry should stay within the same run and keep frozen snapshot semantics', async ({ page }) => {
    await openAuthenticatedShell(page)
    const failureChain = await provisionRetryableFailureChain(page)
    await triggerChainViaApi(page, failureChain.chainId)
    await openChainHistory(page, failureChain.chainId)

    const failedRunSummary = await waitForLatestRun(
      page,
      failureChain.chainId,
      (summary) => ['FAILED', 'PARTIAL_FAILED'].includes(summary.status),
      60_000
    )
    const failedRunId = failedRunSummary.runId

    const failedRecords = await waitForNodeRecords(
      page,
      failureChain.chainId,
      (records) =>
        records.some(
          (record) =>
            record.nodeCode === 'unstable_stage' &&
            record.status === 'FAILED' &&
            record.attemptNo === 1
        ),
      60_000
    )
    expect(
      failedRecords.some(
        (record) =>
          record.nodeCode === 'unstable_stage' &&
          record.status === 'FAILED' &&
          record.attemptNo === 1
      )
    ).toBeTruthy()

    await updateFixtureTask(page, failureChain.unstableTaskId, failureChain.unstableTaskUpdate)

    await retryNodeFromLatestRun(page, failureChain.chainId, 'unstable_stage')

    const reopenedSummary = await waitForLatestRun(
      page,
      failureChain.chainId,
      (summary) => summary.runId === failedRunId && summary.status === 'RUNNING',
      30_000
    )
    expect(reopenedSummary.runId).toBe(failedRunId)
    expect(reopenedSummary.status).toBe('RUNNING')

    const retriedRecords = await waitForNodeRecords(
      page,
      failureChain.chainId,
      (records) => {
        const unstableAttempts = records.filter((record) => record.nodeCode === 'unstable_stage')
        return (
          unstableAttempts.some((record) => record.status === 'FAILED' && record.attemptNo === 1) &&
          unstableAttempts.some((record) => record.status === 'FAILED' && record.attemptNo === 2) &&
          records.some((record) => record.nodeCode === 'finalize' && record.status === 'SKIPPED')
        )
      },
      90_000
    )
    const unstableAttempts = retriedRecords.filter((record) => record.nodeCode === 'unstable_stage')
    expect(unstableAttempts).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ status: 'FAILED', attemptNo: 1 }),
        expect.objectContaining({ status: 'FAILED', attemptNo: 2 }),
      ])
    )
    expect(
      retriedRecords.some((record) => record.nodeCode === 'finalize' && record.status === 'SKIPPED')
    ).toBeTruthy()

    const failedAgainSummary = await waitForLatestRun(
      page,
      failureChain.chainId,
      (summary) =>
        summary.runId === failedRunId &&
        ['FAILED', 'PARTIAL_FAILED'].includes(summary.status),
      90_000
    )
    expect(failedAgainSummary.runId).toBe(failedRunId)
    expect(['FAILED', 'PARTIAL_FAILED']).toContain(failedAgainSummary.status)
  })

  test('failed node should be triggerable within a running run and rerun the same instance', async ({ page }) => {
    await openAuthenticatedShell(page)
    const chain = await provisionTriggerNodeChain(page)
    await triggerChainViaApi(page, chain.chainId)
    await openChainHistory(page, chain.chainId)

    const runningSummary = await waitForLatestRun(
      page,
      chain.chainId,
      (summary) => summary.status === 'RUNNING',
      30_000
    )
    const runId = runningSummary.runId

    const failedWhileRunningRecords = await waitForNodeRecords(
      page,
      chain.chainId,
      (records) =>
        records.some((record) => record.nodeCode === 'unstable_stage' && record.status === 'FAILED')
        && records.some((record) => record.nodeCode === 'guard_stage' && record.status === 'RUNNING'),
      60_000
    )
    const unstableBeforeTrigger = failedWhileRunningRecords.find((record) => record.nodeCode === 'unstable_stage')
    expect(unstableBeforeTrigger).toBeDefined()
    expect(unstableBeforeTrigger?.status).toBe('FAILED')
    expect(unstableBeforeTrigger?.attemptNo).toBe(1)

    await triggerNodeFromLatestRun(page, chain.chainId, 'unstable_stage')

    const rerunningRecords = await waitForNodeRecords(
      page,
      chain.chainId,
      (records) =>
        records.some(
          (record) =>
            record.nodeCode === 'unstable_stage'
            && record.instanceId === unstableBeforeTrigger?.instanceId
            && ['PENDING', 'RUNNING'].includes(record.status),
        ),
      30_000
    )
    const unstableDuringTrigger = rerunningRecords.find((record) => record.nodeCode === 'unstable_stage')
    expect(unstableDuringTrigger?.instanceId).toBe(unstableBeforeTrigger?.instanceId)
    expect(unstableDuringTrigger?.attemptNo).toBe(1)
    expect(['PENDING', 'RUNNING']).toContain(unstableDuringTrigger?.status ?? '')

    const failedAgainRecords = await waitForNodeRecords(
      page,
      chain.chainId,
      (records) =>
        records.some(
          (record) =>
            record.nodeCode === 'unstable_stage'
            && record.instanceId === unstableBeforeTrigger?.instanceId
            && record.status === 'FAILED',
        ),
      60_000
    )
    const unstableAfterTrigger = failedAgainRecords.find((record) => record.nodeCode === 'unstable_stage')
    expect(unstableAfterTrigger?.instanceId).toBe(unstableBeforeTrigger?.instanceId)
    expect(unstableAfterTrigger?.attemptNo).toBe(1)
    expect(unstableAfterTrigger?.status).toBe('FAILED')

    const finalSummary = await waitForLatestRun(
      page,
      chain.chainId,
      (summary) => summary.runId === runId && summary.status === 'PARTIAL_FAILED',
      90_000
    )
    expect(finalSummary.runId).toBe(runId)
    expect(finalSummary.status).toBe('PARTIAL_FAILED')
  })

  test('running run should be stoppable from history and converge to cancelled', async ({ page }) => {
    await openAuthenticatedShell(page)
    const chain = await provisionCancellableChain(page)
    await triggerChainViaApi(page, chain.chainId)
    await openChainHistory(page, chain.chainId)

    const runningSummary = await waitForLatestRun(
      page,
      chain.chainId,
      (summary) => summary.status === 'RUNNING',
      30_000
    )
    expect(runningSummary.status).toBe('RUNNING')
    expect(runningSummary.triggerType).toBe('MANUAL')

    await stopLatestRunFromHistory(page, chain.chainId)

    const cancelledSummary = await waitForLatestRun(
      page,
      chain.chainId,
      (summary) => summary.status === 'CANCELLED',
      60_000
    )
    expect(cancelledSummary.status).toBe('CANCELLED')

    const cancelledSnapshot = await waitForNodeSnapshot(
      page,
      chain.chainId,
      (snapshot) => snapshot.long_stage === 'CANCELLED' && snapshot.downstream_stage === 'CANCELLED',
      60_000
    )
    expect(cancelledSnapshot).toEqual({
      long_stage: 'CANCELLED',
      downstream_stage: 'CANCELLED',
    })
  })

  test('pending node should be pausable from node history and resume within the same run', async ({ page }) => {
    await openAuthenticatedShell(page)
    const chain = await provisionPauseResumeChain(page)
    await triggerChainViaApi(page, chain.chainId)
    await openChainHistory(page, chain.chainId)

    const runningSummary = await waitForLatestRun(
      page,
      chain.chainId,
      (summary) => summary.status === 'RUNNING',
      30_000
    )
    const runId = runningSummary.runId

    const initialSnapshot = await waitForNodeSnapshot(
      page,
      chain.chainId,
      (snapshot) => snapshot.prepare != null && snapshot.approval_gate === 'PENDING',
      30_000
    )
    expect(initialSnapshot.approval_gate).toBe('PENDING')
    expect(initialSnapshot.finalize).toBe('PENDING')

    await pauseNodeFromLatestRun(page, chain.chainId, 'approval_gate')

    const pausedSnapshot = await waitForNodeSnapshot(
      page,
      chain.chainId,
      (snapshot) => snapshot.approval_gate === 'PAUSED',
      30_000
    )
    expect(pausedSnapshot.approval_gate).toBe('PAUSED')

    const blockedSnapshot = await waitForNodeSnapshot(
      page,
      chain.chainId,
      (snapshot) =>
        snapshot.prepare === 'SUCCESS' &&
        snapshot.approval_gate === 'PAUSED' &&
        snapshot.finalize === 'PENDING',
      60_000
    )
    expect(blockedSnapshot.prepare).toBe('SUCCESS')
    expect(blockedSnapshot.approval_gate).toBe('PAUSED')
    expect(blockedSnapshot.finalize).toBe('PENDING')

    await resumeNodeFromLatestRun(page, chain.chainId, 'approval_gate')

    const resumedSnapshot = await waitForNodeSnapshot(
      page,
      chain.chainId,
      (snapshot) =>
        snapshot.prepare === 'SUCCESS' &&
        ['RUNNING', 'SUCCESS'].includes(snapshot.approval_gate ?? ''),
      60_000
    )
    expect(['RUNNING', 'SUCCESS']).toContain(resumedSnapshot.approval_gate)

    const finalSnapshot = await waitForNodeSnapshot(
      page,
      chain.chainId,
      (snapshot) =>
        snapshot.prepare === 'SUCCESS' &&
        snapshot.approval_gate === 'SUCCESS' &&
        snapshot.finalize === 'SUCCESS',
      90_000
    )
    expect(finalSnapshot).toEqual({
      prepare: 'SUCCESS',
      approval_gate: 'SUCCESS',
      finalize: 'SUCCESS',
    })

    const successSummary = await waitForLatestRun(
      page,
      chain.chainId,
      (summary) => summary.runId === runId && summary.status === 'SUCCESS',
      90_000
    )
    expect(successSummary.runId).toBe(runId)
    expect(successSummary.status).toBe('SUCCESS')
  })
})
