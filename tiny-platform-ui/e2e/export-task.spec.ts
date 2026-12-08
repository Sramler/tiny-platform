import { expect, test, type Page } from '@playwright/test'
import type { ExportTask } from '@tiny-platform/export-ui/api/export'

const TENANT_CODE = 'tiny'
const firstTask = '2e321243-0ce2-4cf1-a45e-4ef213280922'
const secondTask = '503a6df4-a3db-457a-8ce3-7bf3615f8f13'
const submittedTask = '6ed799ae-cc7d-45cd-b787-21cdb7fa4d93'

function buildMenuTreeResponse() {
  return [
    {
      id: 100,
      name: 'export-task',
      title: '导出任务',
      url: '/export/task',
      component: '/views/export/ExportTask.vue',
      hidden: false,
      enabled: true,
      showIcon: false,
      children: [],
    },
  ]
}

async function seedAuthenticatedSession(page: Page) {
  await page.addInitScript(
    ({ tenantCode }) => {
      window.localStorage.setItem('app_tenant_code', tenantCode)
      window.localStorage.setItem('app_active_tenant_id', '1')
      window.localStorage.setItem('sider-collapsed', 'false')
    },
    {
      tenantCode: TENANT_CODE,
    },
  )
}

async function mockAuthenticatedApis(page: Page, tasks: ExportTask[]) {
  await page.route(/\/csrf(?:\?.*)?$/, async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        token: 'csrf-token',
        parameterName: '_csrf',
        headerName: 'X-CSRF-TOKEN',
      }),
    })
  })

  await page.route(/\/sys\/menus\/tree(?:\?.*)?$/, async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(buildMenuTreeResponse()),
    })
  })

  await page.route(/\/sys\/users\/current(?:\?.*)?$/, async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 1,
        username: 'alice',
        nickname: 'Alice',
        activeTenantId: 1,
        activeScopeType: 'TENANT',
        activeScopeId: 1,
        permissionsVersion: 'export-pbac-test-v1',
        authenticationMethods: ['password'],
        authorities: ['export:task:list', 'export:task:read', 'tenant:export:submit', 'tenant:export:download'],
      }),
    })
  })

  await page.route(/\/self\/security\/status(?:\?.*)?$/, async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ totpBound: true, totpActivated: true, requireTotp: false }),
    })
  })

  await page.route('**/sys/users/current/avatar', route => route.fulfill({
    status: 204,
    headers: {
      'X-Avatar-Scope': 'TENANT:1', 'X-Avatar-User-Id': '1',
      'X-Avatar-Revision': '0', 'X-Avatar-Profile-Revision': '1',
    },
  }))
  await page.route('**/self/authorization/events', route => route.fulfill({ status: 204 }))

  await page.route('**/sys/export/tasks', async (route) => {
    if (route.request().resourceType() === 'document') {
      await route.continue()
      return
    }
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(tasks),
    })
  })
  await page.route('**/sys/export/tasks/*', async route => {
    const taskId = new URL(route.request().url()).pathname.split('/').pop()
    const task = tasks.find(item => item.taskId === taskId)
    await route.fulfill({ status: task ? 200 : 404, contentType: 'application/json', body: JSON.stringify(task ?? {}) })
  })

}

async function openExportTaskPage(page: Page) {
  await page.goto('/export/task', { waitUntil: 'domcontentloaded' })
  await expect(page).toHaveURL(/\/export\/task$/)
  await expect(page.getByPlaceholder('请输入任务ID')).toBeVisible()
}

test.describe('export task page', () => {
  test('search filters tasks and keeps unfinished download disabled', async ({
    page,
  }) => {
    await seedAuthenticatedSession(page)
    await mockAuthenticatedApis(page, [
      {
        taskId: firstTask,
        id: '26',
        tenantId: '1',
        recordedRequester: 'u-1',
        status: 'PUBLISHED',
        progress: 100,
      },
      {
        taskId: secondTask,
        id: '26',
        tenantId: '1',
        recordedRequester: 'u-2',
        status: 'RUNNING',
        progress: 67,
      },
    ])

    await openExportTaskPage(page)
    await page.getByPlaceholder('请输入任务ID').fill(secondTask)
    await page.getByRole('button', { name: /搜\s*索/ }).click()

    await expect(page.getByText(secondTask)).toBeVisible()
    await expect(page.getByText(firstTask)).toHaveCount(0)
    await expect(page.getByRole('button', { name: '下载' })).toBeDisabled()
  })

  test('published task opens its detail and downloads the authorized file', async ({
    page,
  }) => {
    await seedAuthenticatedSession(page)
    await mockAuthenticatedApis(page, [
      {
        taskId: firstTask,
        id: '26',
        tenantId: '1',
        recordedRequester: 'u-1',
        status: 'PUBLISHED',
        progress: 100,
        totalRows: '1000',
        processedRows: '1000',
        sheetCount: 2,
        createdAt: '2026-03-06T10:00:00',
        updatedAt: '2026-03-06T10:01:00',
        expireAt: '2026-03-13T10:00:00',
      },
    ])

    await page.route(`**/export/task/${firstTask}/download`, route => route.fulfill({
      contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
      body: 'published-xlsx',
    }))
    await openExportTaskPage(page)

    const row = page.locator('tbody tr').filter({ hasText: firstTask })
    await expect(row).toHaveCount(1)

    await row.getByRole('button', { name: '详情' }).click()
    const drawer = page.locator('.ant-drawer').filter({ hasText: '任务详情' })
    await expect(drawer.getByText('u-1').first()).toBeVisible()
    await expect(drawer.getByText('worker-a')).toHaveCount(0)
    await expect(drawer.getByText(`/export/task/${firstTask}/download`)).toHaveCount(0)
    await drawer.getByRole('button', { name: 'Close' }).click()

    const download = page.waitForEvent('download')
    await row.getByRole('button', { name: '下载' }).click()
    expect((await download).suggestedFilename()).toBe(`export-${firstTask}.xlsx`)
  })

  test('one export button handles both server-selected outcomes', async ({
    page,
  }) => {
    await seedAuthenticatedSession(page)
    await mockAuthenticatedApis(page, [])

    let delivery: 'SYNC' | 'ASYNC' = 'SYNC'
    await page.route('**/export/prepare/async', async route => {
      const intent = route.request().postDataJSON()
      expect(intent.delivery).toBe('AUTO')
      await route.fulfill({
        json: {
          previewId: '71b70bb1-1ad2-4cdd-af12-4f5adedce903',
          commandId: intent.commandId, mode: delivery,
          inputHash: 'a'.repeat(64), sourceHash: 'b'.repeat(64), releaseEpoch: '1',
          expiresAt: new Date(Date.now() + 120_000).toISOString(),
        },
      })
    })
    await page.route('**/export/sync', async (route) => {
      await route.fulfill({
        status: 200,
        contentType:
          'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        body: 'demo-xlsx',
      })
    })

    await page.route('**/export/async', async (route) => {
      await route.fulfill({
        status: 202,
        contentType: 'application/json',
        body: JSON.stringify({
          taskId: submittedTask, subjectId: '1', scopeType: 'TENANT', scopeId: '1',
          status: 'QUEUED', authorityUntil: new Date(Date.now() + 120_000).toISOString(),
        }),
      })
    })

    await openExportTaskPage(page)

    await page.getByRole('button', { name: /示例/ }).click()
    const drawer = page.locator('.ant-drawer').filter({ hasText: '导出任务示例' })
    const submit = drawer.getByRole('button', { name: '导出示例数据' })
    await expect(submit).toBeVisible()
    await expect(drawer.getByRole('button', { name: /同步|异步/ })).toHaveCount(0)

    const download = page.waitForEvent('download')
    await submit.click()
    expect((await download).suggestedFilename()).toBe('demo_export_usage.xlsx')

    delivery = 'ASYNC'
    await submit.click()
    await expect(page.getByText(`导出任务已创建，任务编号 ${submittedTask}，可在列表中查看进度。`)).toBeVisible()

    const detail = '本次导出最多支持 1,000,000 行、25,000,000 个数据单元格，请缩小导出范围后重试。'
    await page.route('**/export/prepare/async', route => route.fulfill({
      status: 422,
      contentType: 'application/problem+json',
      body: JSON.stringify({ status: 422, error: 'export_capacity_exceeded', detail, maxTotalRows: 1_000_000, maxValueCells: 25_000_000 }),
    }))
    await submit.click()
    await expect(page.getByText(detail, { exact: true })).toBeVisible()
    await expect(page).toHaveURL(/\/export\/task$/)
    await expect(submit).toBeEnabled()
  })
})
