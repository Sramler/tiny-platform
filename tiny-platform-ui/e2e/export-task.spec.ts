import { expect, test, type Page } from '@playwright/test'

const TENANT_CODE = 'tiny'

import type { ExportTask } from '@tiny-platform/export-ui/api/export'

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
      ;(
        window as Window & {
          __openedUrls__?: Array<{ url: string; target: string | null }>
          __anchorDownloads__?: Array<{ href: string; download: string }>
        }
      ).__openedUrls__ = []
      ;(
        window as Window & {
          __openedUrls__?: Array<{ url: string; target: string | null }>
          __anchorDownloads__?: Array<{ href: string; download: string }>
        }
      ).__anchorDownloads__ = []
      window.open = ((url?: string | URL, target?: string) => {
        ;(
          window as Window & {
            __openedUrls__?: Array<{ url: string; target: string | null }>
            __anchorDownloads__?: Array<{ href: string; download: string }>
          }
        )
          .__openedUrls__?.push({
            url: String(url ?? ''),
            target: target ?? null,
          })
        return null
      }) as typeof window.open

      const createObjectURL = URL.createObjectURL.bind(URL)
      URL.createObjectURL = ((object: Blob | MediaSource) => {
        const href = createObjectURL(object)
        ;(
          window as Window & {
            __openedUrls__?: Array<{ url: string; target: string | null }>
            __anchorDownloads__?: Array<{ href: string; download: string }>
          }
        ).__anchorDownloads__?.push({
          href,
          download: '',
        })
        return href
      }) as typeof URL.createObjectURL

      const originalAnchorClick = HTMLAnchorElement.prototype.click
      HTMLAnchorElement.prototype.click = function patchedAnchorClick() {
        ;(
          window as Window & {
            __openedUrls__?: Array<{ url: string; target: string | null }>
            __anchorDownloads__?: Array<{ href: string; download: string }>
          }
        ).__anchorDownloads__?.push({
          href: this.href,
          download: this.download,
        })
        return originalAnchorClick.call(this)
      }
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
        authorities: ['export:task:list', 'export:task:read', 'system:export:view'],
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
  const taskIdInput = page.getByPlaceholder('请输入任务ID')
  const waitForMenuReady = async () => {
    await page.goto('/')
    await page
      .getByText('菜单路由加载中...')
      .waitFor({ state: 'detached', timeout: 15_000 })
      .catch(() => {})

    const exportMenu = page
      .locator('.menu-item, .submenu-item')
      .filter({ hasText: '导出任务' })
      .first()

    await exportMenu.waitFor({ state: 'visible', timeout: 20_000 })
    return exportMenu
  }
  const waitForTaskPage = async (timeout: number) =>
    taskIdInput
      .waitFor({ state: 'visible', timeout })
      .then(() => true)
      .catch(() => false)

  for (let attempt = 0; attempt < 2; attempt += 1) {
    const exportMenu = await waitForMenuReady()
    await exportMenu.click()
    const rendered = await waitForTaskPage(20_000)
    if (rendered && !page.url().includes('/exception/404')) {
      return
    }
  }

  throw new Error(`导出任务页面未完成渲染，当前 URL=${page.url()}`)
}

test.describe('export task page', () => {
  test('search filters tasks and keeps unfinished download disabled', async ({
    page,
  }) => {
    await seedAuthenticatedSession(page)
    await mockAuthenticatedApis(page, [
      {
        taskId: 'task-1',
        id: '26',
        tenantId: '1',
        recordedRequester: 'u-1',
        status: 'SUCCESS',
        progress: 100,
      },
      {
        taskId: 'task-2',
        id: '26',
        tenantId: '1',
        recordedRequester: 'u-2',
        status: 'RUNNING',
        progress: 67,
      },
    ])

    await openExportTaskPage(page)
    await page.getByPlaceholder('请输入任务ID').fill('task-2')

    await expect(page.getByText('task-2')).toBeVisible()
    await expect(page.getByText('task-1')).toHaveCount(0)
    await expect(page.getByRole('button', { name: '下载' })).toBeDisabled()
  })

  test('successful task can open detail drawer and trigger browser download url', async ({
    page,
  }) => {
    await seedAuthenticatedSession(page)
    await mockAuthenticatedApis(page, [
      {
        taskId: 'task-1',
        id: '26',
        tenantId: '1',
        recordedRequester: 'u-1',
        status: 'SUCCESS',
        progress: 100,
        totalRows: '1000',
        processedRows: '1000',
        sheetCount: 2,
        createdAt: '2026-03-06T10:00:00',
        updatedAt: '2026-03-06T10:01:00',
        expireAt: '2026-03-13T10:00:00',
      },
    ])

    await openExportTaskPage(page)

    const row = page.locator('tbody tr').filter({ hasText: 'task-1' })
    await expect(row).toHaveCount(1)

    await row.getByRole('button', { name: '详情' }).click()
    const drawer = page.locator('.ant-drawer').filter({ hasText: '任务详情' })
    await expect(drawer.getByText('u-1').first()).toBeVisible()
    await expect(drawer.getByText('worker-a')).toHaveCount(0)
    await expect(drawer.getByText('/export/task/task-1/download')).toHaveCount(0)
    await drawer.getByRole('button', { name: 'Close' }).click()

    await row.getByRole('button', { name: '下载' }).click()

    const openedUrls = await page.evaluate(
      () =>
        (
          window as Window & {
            __openedUrls__?: Array<{ url: string; target: string | null }>
          }
        ).__openedUrls__ ?? [],
    )

    expect(openedUrls).toEqual([
      expect.objectContaining({
        url: expect.stringMatching(/\/export\/task\/task-1\/download$/),
        target: '_blank',
      }),
    ])
  })

  test('example drawer can trigger sync blob download and async task creation', async ({
    page,
  }) => {
    await seedAuthenticatedSession(page)
    await mockAuthenticatedApis(page, [])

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
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ taskId: 'task-example-1' }),
      })
    })

    await openExportTaskPage(page)

    await page.getByRole('button', { name: /示例/ }).click()
    const drawer = page.locator('.ant-drawer').filter({ hasText: '导出任务示例' })
    await expect(drawer.getByText('同步导出（小数据量）')).toBeVisible()
    await expect(drawer.getByText('异步导出（大数据量）')).toBeVisible()

    await drawer.getByRole('button', { name: /发起同步导出/ }).click()
    await expect(page.getByText('已发起同步导出（demo_export_usage），请查看下载的文件')).toBeVisible()

    const anchorDownloads = await page.evaluate(
      () =>
        (
          window as Window & {
            __anchorDownloads__?: Array<{ href: string; download: string }>
          }
        ).__anchorDownloads__ ?? [],
    )

    expect(anchorDownloads).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          href: expect.stringMatching(/^blob:/),
          download: 'demo_export_usage.xlsx',
        }),
      ]),
    )

    await drawer.getByRole('button', { name: /发起异步导出任务/ }).click()
    await expect(
      page.getByText('异步导出任务已创建，taskId=task-example-1，可在列表中刷新查看'),
    ).toBeVisible()
  })
})
