import { expect, test } from '@playwright/test'

test('build-selected module route survives bootstrap and deep-link refresh', async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem('app_tenant_code', 'platform')
    localStorage.removeItem('app_active_tenant_id')
  })
  await page.route(/\/sys\/users\/current(?:\?.*)?$/, (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({
      id: 1,
      username: 'platform_admin',
      activeTenantId: null,
      activeScopeType: 'PLATFORM',
      authorities: ['platform:dict:type:read'],
      permissionsVersion: 'module-route-e2e',
      authenticationMethods: ['password'],
      roles: ['ROLE_PLATFORM_ADMIN'],
    }),
  }))
  await page.route(/\/self\/security\/status(?:\?.*)?$/, (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ totpBound: true, totpActivated: true, requireTotp: false }),
  }))
  await page.route(/\/sys\/menus\/tree(?:\?.*)?$/, (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    headers: { etag: '"module-route-e2e"' },
    body: JSON.stringify([{
      id: 1,
      name: 'dicts',
      title: '字典管理',
      url: '/platform/dicts',
      component: '/views/platform/dicts/index.vue',
      hidden: false,
      enabled: true,
      children: [],
    }]),
  }))
  await page.route('**/sys/users/current/avatar', route => route.fulfill({
    status: 204,
    headers: {
      'X-Avatar-Scope': 'PLATFORM:PLATFORM', 'X-Avatar-User-Id': '1',
      'X-Avatar-Revision': '0', 'X-Avatar-Profile-Revision': '1',
    },
  }))
  await page.route('**/sys/navigation/ui-actions?**', (route) => route.fulfill({
    json: {
      actorId: 1, tenantId: null, policyEpoch: 1,
      validUntil: new Date(Date.now() + 120_000).toISOString(),
      items: [{ id: 1, actionKey: 'type', title: '平台字典类型', conditional: false }],
    },
  }))
  await page.route(/\/csrf(?:\?.*)?$/, (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ token: 'csrf-token', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' }),
  }))
  await page.route(/\/(?:sys\/dict-types|platform\/dict\/types)(?:\?.*)?$/, (route) => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({ content: [], totalElements: 0, totalPages: 0 }),
  }))

  await page.goto('/platform/dicts/type')
  await expect(page).toHaveURL(/\/platform\/dicts\/type$/)
  await expect(page.getByRole('tab', { name: '平台字典类型' })).toBeVisible()

  await page.reload()
  await expect(page).toHaveURL(/\/platform\/dicts\/type$/)
  await expect(page.getByRole('tab', { name: '平台字典类型' })).toBeVisible()
})
