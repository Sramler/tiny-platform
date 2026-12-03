/**
 * BFF Session real-link：切换 active scope 后由服务端 Session 直接承接新作用域，
 * 浏览器不得依赖 access token，也不得请求任何 OAuth2/OIDC 授权端点。
 */
import { expect, test, type Page } from '@playwright/test'
import { openSessionApp } from './cross-tenant.helpers'

async function readScope(page: Page) {
  return page.evaluate(async () => {
    const read = async (path: string) => {
      const response = await fetch(path, {
        credentials: 'same-origin',
        cache: 'no-store',
        headers: { Accept: 'application/json' },
      })
      if (!response.ok) throw new Error(`${path}: HTTP ${response.status}`)
      return response.json()
    }
    const identity = await read('/sys/users/current')
    const menu = await read('/sys/menus/tree')
    return {
      userId: String(identity.userId ?? identity.id),
      username: identity.username,
      activeScopeType: identity.activeScopeType,
      activeTenantId: String(identity.activeTenantId),
      permissionsVersion: identity.permissionsVersion,
      authorities: identity.authorities,
      authenticationMethods: identity.authenticationMethods,
      menu,
    }
  })
}

async function switchTenant(page: Page, scopeId: string) {
  return page.evaluate(async (target) => {
    const csrfResponse = await fetch('/csrf', { cache: 'no-store' })
    if (!csrfResponse.ok) throw new Error(`CSRF: HTTP ${csrfResponse.status}`)
    const { headerName, token } = await csrfResponse.json()
    const response = await fetch('/sys/users/current/active-scope', {
      method: 'POST',
      headers: {
        Accept: 'application/json',
        'Content-Type': 'application/json',
        [headerName]: token,
      },
      body: JSON.stringify({ scopeType: 'TENANT', scopeId: target }),
    })
    return { status: response.status, payload: await response.json() }
  }, scopeId)
}

function observeSessionTraffic(page: Page) {
  const unexpected: string[] = []
  page.context().on('request', (request) => {
    const { pathname } = new URL(request.url())
    const oauth = /^\/(?:oauth2|connect|\.well-known)(?:\/|$)/.test(pathname)
    const probe = [
      '/csrf',
      '/sys/users/current',
      '/sys/users/current/active-scope',
      '/sys/menus/tree',
    ].includes(pathname)
    if (oauth || (probe && request.headers().authorization)) {
      unexpected.push(`${request.method()} ${pathname}`)
    }
  })
  return unexpected
}

function menuPaths(menu: unknown): string[] {
  const paths = new Set<string>()
  const visit = (value: unknown) => {
    if (Array.isArray(value)) {
      value.forEach(visit)
    } else if (value && typeof value === 'object') {
      const row = value as Record<string, unknown>
      const route = row.url ?? row.path
      if (typeof route === 'string') paths.add(route)
      Object.values(row).forEach(visit)
    }
  }
  visit(menu)
  return [...paths]
}

test.describe('real-link: active scope + HttpOnly Session', () => {
  test('reads current identity, menu and permissions and restores the original tenant', async ({
    page,
  }) => {
    await openSessionApp(page, 'primary')
    const before = await readScope(page)
    expect(before.activeScopeType).toBe('TENANT')
    expect(Number(before.activeTenantId)).toBeGreaterThan(0)
    expect(before.authorities).toEqual(expect.any(Array))

    const configuredTarget = process.env.E2E_SESSION_SWITCH_TENANT_ID
    const target = configuredTarget ?? before.activeTenantId
    const sentinels = {
      sourceMenu: process.env.E2E_SESSION_SOURCE_MENU,
      targetMenu: process.env.E2E_SESSION_TARGET_MENU,
      sourcePermission: process.env.E2E_SESSION_SOURCE_PERMISSION,
      targetPermission: process.env.E2E_SESSION_TARGET_PERMISSION,
    }
    if (configuredTarget) {
      expect(target).not.toBe(before.activeTenantId)
      expect(
        Object.values(sentinels).every(Boolean),
        'Cross-tenant verification requires independent menu and permission sentinels',
      ).toBe(true)
      expect(sentinels.sourceMenu).not.toBe(sentinels.targetMenu)
      expect(sentinels.sourcePermission).not.toBe(sentinels.targetPermission)
      expect(menuPaths(before.menu)).toContain(sentinels.sourceMenu)
      expect(menuPaths(before.menu)).not.toContain(sentinels.targetMenu)
      expect(before.authorities).toContain(sentinels.sourcePermission)
      expect(before.authorities).not.toContain(sentinels.targetPermission)
    }
    const unexpected = observeSessionTraffic(page)
    const result = await switchTenant(page, target)
    expect(result.status, JSON.stringify(result.payload)).toBe(200)

    try {
      expect(result.payload).toMatchObject({
        success: true,
        bearerAuthorizationRequired: false,
        newActiveScopeType: 'TENANT',
      })
      expect(String(result.payload.newActiveScopeId)).toBe(target)
      expect(result.payload).not.toHaveProperty('tokenRefreshRequired')
      const after = await readScope(page)
      expect(after).toMatchObject({
        userId: before.userId,
        username: before.username,
        activeScopeType: 'TENANT',
        activeTenantId: target,
        authorities: expect.any(Array),
        authenticationMethods: expect.any(Array),
      })
      if (configuredTarget) {
        expect(menuPaths(after.menu)).toContain(sentinels.targetMenu)
        expect(menuPaths(after.menu)).not.toContain(sentinels.sourceMenu)
        expect(after.authorities).toContain(sentinels.targetPermission)
        expect(after.authorities).not.toContain(sentinels.sourcePermission)
      }
    } finally {
      if (target !== before.activeTenantId) {
        const restored = await switchTenant(page, before.activeTenantId)
        expect(restored.status).toBe(200)
        expect(restored.payload.bearerAuthorizationRequired).toBe(false)
        expect(await readScope(page)).toEqual(before)
      }
    }
    expect(unexpected).toEqual([])
  })

  test('invalidates the existing target Session after platform membership removal', async ({
    page,
    browser,
    baseURL,
  }) => {
    const tenantId = process.env.E2E_SESSION_SWITCH_TENANT_ID
    const accountId = process.env.E2E_SESSION_DISPOSABLE_USER_ID
    const platformState = process.env.E2E_SESSION_MEMBERSHIP_REMOVER_STATE
    const membershipId = process.env.E2E_SESSION_DISPOSABLE_MEMBERSHIP_ID
    const membershipRevision = process.env.E2E_SESSION_DISPOSABLE_MEMBERSHIP_REVISION
    test.skip(
      !tenantId || !accountId || !platformState || !membershipId || !membershipRevision,
      'Requires the dedicated member join receipt and an authorized platform Session',
    )
    if (!tenantId || !accountId || !platformState || !membershipId || !membershipRevision) return
    for (const id of [tenantId, accountId, membershipId]) expect(id).toMatch(/^[1-9][0-9]{0,18}$/)
    expect(membershipRevision).toMatch(/^(0|[1-9][0-9]{0,18})$/)

    await openSessionApp(page, 'primary')
    const home = await readScope(page)
    expect(home.userId).toBe(accountId)
    expect(home.activeTenantId).not.toBe(tenantId)
    const unexpected = observeSessionTraffic(page)
    const intoTarget = await switchTenant(page, tenantId)
    expect(intoTarget.status).toBe(200)
    expect(intoTarget.payload.bearerAuthorizationRequired).toBe(false)
    expect(await readScope(page)).toMatchObject({ userId: accountId, activeTenantId: tenantId })

    const platform = await browser.newContext({ baseURL, storageState: platformState })
    try {
      const response = await platform.request.get('/sys/users/current')
      expect(response.status()).toBe(200)
      const operator = await response.json()
      expect(operator.activeScopeType).toBe('PLATFORM')
      expect(String(operator.userId ?? operator.id)).not.toBe(accountId)
      const csrfResponse = await platform.request.get('/csrf')
      expect(csrfResponse.status()).toBe(200)
      const { headerName, token } = await csrfResponse.json()
      const removal = await platform.request.post(
        `/platform/tenants/${tenantId}/memberships/${membershipId}/remove`,
        {
          headers: { [headerName]: token },
          data: { expectedRevision: membershipRevision },
        },
      )
      expect(removal.status()).toBe(200)
      expect(await removal.json()).toMatchObject({
        membershipId,
        userId: accountId,
        tenantId,
        status: 'LEFT',
      })

      const outcome = await page.evaluate(async () => {
        const request = (path: string) =>
          fetch(path, {
            credentials: 'same-origin',
            cache: 'no-store',
            headers: { Accept: 'application/json' },
          })
        const identity = await request('/sys/users/current')
        const menu = await request('/sys/menus/tree')
        return { identityStatus: identity.status, menuStatus: menu.status }
      })
      expect([401, 403]).toContain(outcome.identityStatus)
      expect([401, 403]).toContain(outcome.menuStatus)
      expect(unexpected).toEqual([])
    } finally {
      await platform.close()
    }
  })

  test('rejects switching to an existing tenant without membership and preserves the session', async ({
    page,
  }) => {
    const target = process.env.E2E_SESSION_FORBIDDEN_TENANT_ID
    test.skip(!target, 'Requires a known existing tenant outside the test identity membership')
    await openSessionApp(page, 'primary')
    const before = await readScope(page)
    expect(target).not.toBe(before.activeTenantId)
    const unexpected = observeSessionTraffic(page)
    const originalUrl = page.url()
    await page.locator('.header-bar .user-info').hover()
    await page.getByRole('menuitem', { name: '切换作用域' }).click()
    const dialog = page.getByRole('dialog', { name: '切换作用域' })
    await dialog.getByPlaceholder('目标租户 ID').fill(target!)
    const [response] = await Promise.all([
      page.waitForResponse(r => new URL(r.url()).pathname === '/sys/users/current/active-scope' && r.request().method() === 'POST'),
      dialog.getByRole('button', { name: /^切\s*换$/ }).click(),
    ])
    expect(response.status()).toBe(403)
    expect(await response.json()).toEqual({ code: 'TARGET_SCOPE_UNAVAILABLE' })
    await expect(dialog.getByText('无法进入目标租户，当前作用域仍可使用。')).toBeVisible()
    await dialog.getByRole('button', { name: /^取\s*消$/ }).click()
    await expect(dialog).not.toBeVisible()
    await expect(page).toHaveURL(originalUrl)
    expect(await readScope(page)).toEqual(before)
    expect(unexpected).toEqual([])
  })
})
