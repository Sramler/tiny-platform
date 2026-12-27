import { expect, test, type Page } from '@playwright/test'

const METRICS_READ = 'platform:idempotent:metrics:read'
const TENANT_LIST = 'system:tenant:list'

function buildMenuTreeResponse() {
  return [
    {
      id: 99,
      name: 'dashboard',
      title: '工作台',
      url: '/',
      component: '/views/HomeView.vue',
      enabled: true,
      children: [],
    },
    {
      id: 100,
      name: 'system',
      title: '系统管理',
      url: null,
      component: null,
      hidden: false,
      enabled: true,
      showIcon: true,
      children: [
        {
          id: 101,
          name: 'idempotent-ops',
          title: '幂等治理',
          url: '/ops/idempotent',
          component: '/views/idempotent/Overview.vue',
          hidden: false,
          enabled: true,
          showIcon: false,
          children: [],
        },
      ],
    },
  ]
}

function buildTenantListResponse() {
  return {
    content: [
      { id: 1, code: 'default', name: '平台租户' },
      { id: 7, code: 'demo', name: '演示租户' },
    ],
    totalElements: 2,
  }
}

async function mockAuthenticatedApis(page: Page, permissions: string[]) {
  // The dashboard also subscribes to authorization changes and renders the personal inbox.
  await page.route('**/self/authorization/events', route => route.fulfill({ status: 204 }))
  await page.route('**/sys/navigation/ui-actions?pagePath=%2Fplatform%2Fprocess', route => route.fulfill({
    json: {
      actorId: 1, tenantId: null, policyEpoch: 1, items: [],
      validUntil: new Date(Date.now() + 120_000).toISOString(),
    },
  }))
  await page.route('**/process/tasks?**', route => {
    const params = new URL(route.request().url()).searchParams
    if (route.request().method() !== 'GET' || params.get('view') !== 'mixed'
      || params.has('assignee') || params.has('status')) return route.fallback()
    return route.fulfill({ json: { content: [], totalElements: 0, number: 0, size: 10 } })
  })

  const metricsRequestUrls: string[] = []
  page.on('request', request => {
    if (new URL(request.url()).pathname.startsWith('/metrics/idempotent')) {
      metricsRequestUrls.push(request.url())
    }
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
        activeTenantId: null,
        activeScopeType: 'PLATFORM',
        authorities: permissions,
        authenticationMethods: ['password'],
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

  await page.route('**/sys/tenants**', async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(buildTenantListResponse()),
    })
  })

  await page.route('**/metrics/idempotent**', async (route) => {
    const url = route.request().url()
    if (url.includes('/metrics/idempotent/top-keys')) {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          topKeys: [{ key: 'POST /sys/users', count: 6 }],
        }),
      })
      return
    }

    if (url.includes('/metrics/idempotent/mq')) {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          windowMinutes: 60,
          windowStartEpochMillis: 1741431600000,
          windowEndEpochMillis: 1741435200000,
          successCount: 11,
          failureCount: 1,
          duplicateRate: 0.09,
        }),
      })
      return
    }

    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        windowMinutes: 60,
        windowStartEpochMillis: 1741431600000,
        windowEndEpochMillis: 1741435200000,
        passCount: 18,
        hitCount: 3,
        successCount: 15,
        failureCount: 0,
        storeErrorCount: 0,
        validationRejectCount: 1,
        rejectCount: 4,
        totalCheckCount: 22,
        conflictRate: 0.17,
        storageErrorRate: 0,
      }),
    })
  })
  return metricsRequestUrls
}

test.describe('idempotent ops access', () => {
  test('platform metrics operator can open governance page from home', async ({ page }) => {
    await mockAuthenticatedApis(page, [METRICS_READ])

    await page.goto('/')
    await expect(page.getByRole('button', { name: '进入治理页' })).toBeVisible()
    await expect(page.getByText('通过请求')).toBeVisible()

    await page.getByRole('button', { name: '进入治理页' }).click()
    await page.waitForURL(/\/ops\/idempotent(?:\?activeTenantId=\d+)?$/)

    await expect(page.getByRole('heading', { name: '幂等治理页' })).toBeVisible()
    await expect(page).toHaveURL(/\/ops\/idempotent(?:\?activeTenantId=\d+)?$/)
    await expect(page.getByText('POST /sys/users')).toBeVisible()
    await expect(page.getByText('消费成功')).toBeVisible()
  })

  test('summary 503 keeps hotspots visible and retries only the summary', async ({ page }) => {
    const requests = await mockAuthenticatedApis(page, [METRICS_READ])
    await page.route(/\/metrics\/idempotent(?:\?.*)?$/, route => route.fulfill({
      status: 503,
      json: { message: '指标汇总暂不可用' },
    }), { times: 1 })

    const [inbox] = await Promise.all([page.waitForResponse('**/process/tasks?**'), page.goto('/')])
    expect(inbox.status()).toBe(200)
    await expect(page.getByRole('alert')).toHaveText('指标汇总暂时无法加载。')
    await expect(page).toHaveURL(/\/$/)
    await expect(page.getByText('POST /sys/users', { exact: true })).toBeVisible()
    await expect(page.getByText('通过请求', { exact: true })).toHaveCount(0)

    await page.getByRole('button', { name: '重试指标汇总' }).click()
    await expect(page.locator('.ant-statistic').filter({ hasText: '通过请求' })).toContainText('18')
    await expect(page.getByText('POST /sys/users', { exact: true })).toBeVisible()
    await expect(page.getByRole('button', { name: '重试指标汇总' })).toHaveCount(0)
    const paths = requests.map(url => new URL(url).pathname)
    expect(paths.filter(path => path === '/metrics/idempotent')).toHaveLength(2)
    expect(paths.filter(path => path === '/metrics/idempotent/top-keys')).toHaveLength(1)
    await expect(page).toHaveURL(/\/$/)
  })

  test('a hotspot network failure leaves the summary and sidebar navigation usable', async ({ page }) => {
    await mockAuthenticatedApis(page, [METRICS_READ])
    await page.route(/\/metrics\/idempotent\/top-keys(?:\?.*)?$/, route => route.abort('failed'), { times: 1 })

    await page.goto('/')
    await expect(page.getByRole('alert')).toHaveText('热点排行暂时无法加载。')
    await expect(page).toHaveURL(/\/$/)
    await expect(page.locator('.ant-statistic').filter({ hasText: '通过请求' })).toContainText('18')
    await expect(page.getByRole('button', { name: '重试热点排行' })).toBeVisible()

    await page.locator('.sider').getByText('系统管理', { exact: true }).click()
    await expect(page).toHaveURL(/\/ops\/idempotent$/)
    await expect(page.getByRole('heading', { name: '幂等治理页' })).toBeVisible()
    await expect(page.getByText('POST /sys/users', { exact: true })).toBeVisible()
  })

  test('users without the metrics permission do not fetch or see the governance entry', async ({
    page,
  }) => {
    const metricsRequestUrls = await mockAuthenticatedApis(page, [])

    await page.goto('/')

    await expect(page.getByText('幂等治理指标仅对平台作用域下具备平台级幂等治理权限的用户开放')).toBeVisible()
    await expect(page.getByRole('button', { name: '进入治理页' })).toHaveCount(0)
    expect(metricsRequestUrls).toHaveLength(0)
  })

  test('platform metrics operator can switch governance metrics to a tenant scope', async ({
    page,
  }) => {
    const metricsRequestUrls = await mockAuthenticatedApis(page, [METRICS_READ, TENANT_LIST])

    await page.goto('/ops/idempotent')
    await expect(page.getByRole('heading', { name: '幂等治理页' })).toBeVisible()

    await page.locator('[data-testid="idempotent-tenant-filter"]').click()
    await page.getByText('演示租户 (demo)', { exact: true }).click()

    await expect(page).toHaveURL(/activeTenantId=7/)
    await expect
      .poll(() => metricsRequestUrls.filter((url) => url.includes('activeTenantId=7')).length)
      .toBeGreaterThanOrEqual(3)
  })

  test('platform metrics operator can open governance page from a tenant-scoped URL', async ({
    page,
  }) => {
    const metricsRequestUrls = await mockAuthenticatedApis(page, [METRICS_READ, TENANT_LIST])

    await page.goto('/ops/idempotent?activeTenantId=7')
    await expect(page.getByRole('heading', { name: '幂等治理页' })).toBeVisible()
    await expect(page).toHaveURL(/activeTenantId=7/)
    await expect(page.locator('.ops-filter-copy strong')).toHaveText('演示租户 (demo)')

    await expect
      .poll(() => metricsRequestUrls.filter((url) => url.includes('activeTenantId=7')).length)
      .toBeGreaterThanOrEqual(3)
  })
})
