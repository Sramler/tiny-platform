import { expect, test } from '@playwright/test'

function buildCsrfResponse() {
  return {
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify({
      token: 'csrf-token',
      parameterName: '_csrf',
      headerName: 'X-XSRF-TOKEN',
    }),
  }
}

test.describe('auth flow pages', () => {
  test.beforeEach(async ({ page }) => {
    // Mock E2E 不启动后端；每个页面的 Session/CSRF bootstrap 必须有明确响应，
    // 禁止把代理 ECONNREFUSED/502 当成“用例仍通过即可”的控制台噪声。
    await page.route(/\/sys\/users\/current(?:\?.*)?$/, async (route) => {
      await route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
    })
    await page.route('**/csrf', async (route) => {
      await route.fulfill(buildCsrfResponse())
    })
  })

  test('router guard redirects protected route to login with internal redirect only', async ({ page }) => {
    await page.addInitScript(() => {
      window.localStorage.clear()
      window.sessionStorage.clear()
    })

    await page.route(/\/sys\/users\/current(?:\?.*)?$/, async (route) => {
      await route.fulfill({ status: 401, contentType: 'application/json', body: '{}' })
    })

    await page.route('**/csrf', async (route) => {
      await route.fulfill(buildCsrfResponse())
    })

    await page.goto('/system/role')
    await page.waitForURL((url) => url.pathname === '/login', { timeout: 30_000 })
    await expect(page).toHaveURL(/\/login\?redirect=(%2F|\/)system(%2F|\/)role$/)
    await expect(page.getByRole('heading', { name: '欢迎登录' })).toBeVisible()
    await expect(page.locator('input[name="redirect"]')).toHaveValue('/system/role')
  })

  test('login page sanitizes redirect and posts normalized tenant before jumping to totp verify', async ({
    page,
  }) => {
    const submissions: URLSearchParams[] = []

    await page.route(url => url.pathname === '/login', async (route) => {
      if (route.request().method() !== 'POST') return route.fallback()
      expect(route.request().method()).toBe('POST')
      submissions.push(new URLSearchParams(route.request().postData() ?? ''))
      await route.fulfill({
        status: 302,
        headers: {
          location: '/self/security/totp-verify?redirect=%2F',
        },
        body: '',
      })
    })

    await page.goto('/login?redirect=https%3A%2F%2Fevil.com%2Fcallback')
    await expect(page.locator('input[name="_csrf"]')).toHaveValue('csrf-token')
    await page.getByLabel('租户编码').fill('Tiny-Prod')
    await page.getByLabel('用户名').fill('alice')
    const password = page.getByLabel('密码')
    await password.fill('secret')

    // 仅暂停提交时的 CSRF 响应，浏览器继续使用原生表单提交及 302 跳转。
    let releaseCsrf!: () => void
    const pendingCsrf = new Promise<void>((resolve) => {
      releaseCsrf = resolve
    })
    await page.route('**/csrf', async (route) => {
      await pendingCsrf
      await route.fulfill(buildCsrfResponse())
    }, { times: 1 })
    const submitButton = page.locator('button[type="submit"]')
    try {
      await Promise.all([
        page.waitForRequest('**/csrf'),
        submitButton.click(),
      ])
      await expect(submitButton).toHaveText('正在登录…')
      await expect(submitButton).toBeDisabled()
      await submitButton.click({ force: true })
      await password.press('Enter')
      expect(submissions).toHaveLength(0)
    } finally {
      releaseCsrf()
    }

    await page.waitForURL('**/self/security/totp-verify?redirect=%2F')
    await expect(page.getByLabel('动态验证码')).toBeVisible()
    await expect(page.locator('form[action$="/self/security/totp/check-form"]')).toBeVisible()

    expect(submissions).toHaveLength(1)
    const [posted] = submissions
    expect(posted?.get('tenantCode')).toBe('tiny-prod')
    expect(posted?.get('username')).toBe('alice')
    expect(posted?.get('password')).toBe('secret')
    expect(posted?.get('authenticationProvider')).toBe('LOCAL')
    expect(posted?.get('authenticationType')).toBe('PASSWORD')
    expect(posted?.get('redirect')).toBe('/')
    expect(posted?.get('_csrf')).toBe('csrf-token')
  })

  test('login page shows lock message and keeps internal redirect', async ({ page }) => {
    await page.route('**/csrf', async (route) => {
      await route.fulfill(buildCsrfResponse())
    })

    await page.goto(
      '/login?message=%E7%99%BB%E5%BD%95%E5%A4%B1%E8%B4%A5%E6%AC%A1%E6%95%B0%E8%BF%87%E5%A4%9A%EF%BC%8C%E8%AF%B7+15+%E5%88%86%E9%92%9F%E5%90%8E%E9%87%8D%E8%AF%95&redirect=%2Fdashboard%3Ftab%3Dsecurity'
    )

    await expect(page.getByText('登录失败次数过多，请 15 分钟后重试')).toBeVisible()
    await expect(page.locator('input[name="redirect"]')).toHaveValue('/dashboard?tab=security')
  })

  test('optional TOTP setup renders its secret and keeps the redirect on the same origin', async ({ page, baseURL }) => {
    const identity = { subjectId: '1', scopeType: 'TENANT', tenantId: '1', permissionsVersion: 'totp-e2e' }
    const credential = { userId: '1', state: 'ABSENT', generation: '0', realmKey: 'GLOBAL', sharedAcrossScopes: true }
    const enrollment = { state: 'ABSENT', revision: '0', baseCredentialGeneration: '0' }

    await page.route('**/csrf', route => route.fulfill(buildCsrfResponse()))
    await page.route('**/sys/users/current', route => route.fulfill({
      json: {
        id: '1', username: 'alice', activeScopeType: 'TENANT', activeScopeId: '1', activeTenantId: '1',
        permissionsVersion: identity.permissionsVersion, authenticationMethods: ['password'], authorities: [],
      },
    }))
    await page.route('**/self/security/status', route => route.fulfill({
      json: { disableMfa: false, forceMfa: false, totpActivated: false, requireTotp: false },
    }))
    await page.route('**/self/identity/totp', route => route.fulfill({
      json: { ...identity, credential, enrollment },
    }))
    await page.route('**/self/identity/totp/enrollments', route => route.fulfill({
      json: {
        ...identity,
        view: { credential, enrollment: {
          ...enrollment, state: 'PENDING', revision: '1',
          enrollmentId: '605d6b57-a6cf-4303-9b63-28e5fc25bb49',
          expiresAt: new Date(Date.now() + 120_000).toISOString(),
        } },
        otpauthUri: 'otpauth://totp/TinyPlatform:alice?secret=JBSWY3DPEHPK3PXP&issuer=TinyPlatform',
      },
    }))
    await page.route('**/sys/users/current/avatar', route => route.fulfill({
      status: 204,
      headers: {
        'X-Avatar-Scope': 'TENANT:1', 'X-Avatar-User-Id': '1',
        'X-Avatar-Revision': '0', 'X-Avatar-Profile-Revision': '1',
      },
    }))
    await page.route('**/sys/menus/tree**', route => route.fulfill({ json: [] }))
    await page.goto('/self/security/totp-bind?redirect=https%3A%2F%2Fevil.com%2Fnext')
    await page.getByTestId('setup').click()
    await expect(page.getByTestId('setup-secret')).toHaveText('JBSWY3DPEHPK3PXP')
    const target = page.waitForURL(url => url.pathname !== '/self/security/totp-bind')
    await page.getByTestId('skip').click()
    await target
    expect(new URL(page.url()).origin).toBe(new URL(baseURL!).origin)
  })

  test('totp verify page keeps redirect internal when posting code', async ({ page }) => {
    let posted: URLSearchParams | null = null

    await page.route('**/csrf', async (route) => {
      await route.fulfill(buildCsrfResponse())
    })

    await page.route('**/self/security/totp/check-form', async (route) => {
      posted = new URLSearchParams(route.request().postData() ?? '')
      await route.fulfill({
        status: 302,
        headers: {
          location: '/self/security/totp-verify?error=%E9%AA%8C%E8%AF%81%E7%A0%81%E9%94%99%E8%AF%AF&redirect=%2F',
        },
        body: '',
      })
    })

    await page.goto('/self/security/totp-verify?redirect=https%3A%2F%2Fevil.com%2Fnext')
    await page.getByLabel('动态验证码').fill('123456')
    await page.getByRole('button', { name: '确认' }).click()

    await page.waitForURL('**/self/security/totp-verify?error=*')
    await expect(page.getByText('验证码错误')).toBeVisible()

    expect(posted?.get('totpCode')).toBe('123456')
    expect(posted?.get('redirect')).toBe('/')
    expect(posted?.get('_csrf')).toBe('csrf-token')
  })

  test('exception pages render details and can navigate back to safe routes', async ({ page }) => {
    await page.route('**/csrf', async (route) => {
      await route.fulfill(buildCsrfResponse())
    })

    await page.goto('/exception/401?path=%2Fapi%2Fsecure&message=expired&traceId=trace-123')
    await expect(page.getByRole('heading', { name: '登录状态已失效' })).toBeVisible()
    await expect(page.getByText('expired')).toBeVisible()
    await expect(page.getByText('trace-123')).toBeVisible()
    await page.getByRole('button', { name: '立即登录' }).click()
    await page.waitForURL('**/login')

    await page.goto('/unknown-page')
    await expect(page).toHaveURL(/\/login\?redirect=(%2F|\/)unknown-page$/)
    await expect(page.getByRole('heading', { name: '欢迎登录' })).toBeVisible()
    await expect(page.locator('input[name="redirect"]')).toHaveValue('/unknown-page')
  })

  test('400 and 403 exception pages render details and return to safe destinations', async ({ page }) => {
    await page.route('**/csrf', async (route) => {
      await route.fulfill(buildCsrfResponse())
    })

    await page.goto('/exception/400?path=%2Fapi%2Finput&message=bad-request&traceId=trace-400')
    await expect(page.getByRole('heading', { name: '请求错误' })).toBeVisible()
    await expect(page.getByText('bad-request')).toBeVisible()
    await expect(page.getByText('trace-400')).toBeVisible()
    const sessionBootstrap = page.waitForResponse(/\/sys\/users\/current(?:\?.*)?$/)
    await page.getByRole('button', { name: '返回首页' }).click()
    await page.waitForURL('**/')
    await sessionBootstrap

    const csrfBootstrap = page.waitForResponse(/\/csrf(?:\?.*)?$/)
    await page.goto('/login')
    await csrfBootstrap
    await page.goto('/exception/403?path=%2Fapi%2Fadmin&message=forbidden&traceId=trace-403')
    await expect(page.getByRole('heading', { name: '访问被拒绝' })).toBeVisible()
    await expect(page.getByText('forbidden')).toBeVisible()
    await expect(page.getByText('trace-403')).toBeVisible()
    await page.getByRole('button', { name: '返回上一页' }).click()
    await page.waitForURL('**/login')
  })

  test('500 exception page can return to the provided internal previous page', async ({ page }) => {
    await page.route('**/csrf', async (route) => {
      await route.fulfill(buildCsrfResponse())
    })

    await page.goto('/exception/500?from=%2Flogin&path=%2Fapi%2Fserver&message=server-error&traceId=trace-500')
    await expect(page.getByRole('heading', { name: '服务器错误' })).toBeVisible()
    await expect(page.getByText('server-error')).toBeVisible()
    await expect(page.getByText('trace-500')).toBeVisible()
    await page.getByRole('button', { name: '返回上一页' }).click()
    await page.waitForURL('**/login')
  })
})
