import { randomBytes, randomUUID, createHmac } from 'node:crypto'
import { expect, test, request as requests, type APIRequestContext } from '@playwright/test'

const A = process.env.BFF_NODE_A_URL!
const B = process.env.BFF_NODE_B_URL!
const password = process.env.E2E_PASSWORD!
const tenantCode = process.env.E2E_TENANT_CODE!
function totp(secret: string): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'
  const bits = [...secret.replace(/=|\s/g, '').toUpperCase()].map(c => {
    const value = alphabet.indexOf(c)
    if (value < 0) throw new Error('Invalid TOTP encoding')
    return value.toString(2).padStart(5, '0')
  }).join('')
  const bytes = Buffer.from((bits.match(/.{8}/g) ?? []).map(v => parseInt(v, 2)))
  const counter = Buffer.alloc(8)
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)))
  const digest = createHmac('sha1', bytes).update(counter).digest()
  const offset = digest[digest.length - 1]! & 15
  return String((digest.readUInt32BE(offset) & 0x7fffffff) % 1000000).padStart(6, '0')
}
async function write(context: APIRequestContext, origin: string, path: string, data?: unknown, method = 'POST') {
  const csrfResponse = await context.get(origin + '/csrf')
  expect(csrfResponse.status(), '/csrf').toBe(200)
  const csrf = await csrfResponse.json()
  return context.fetch(origin + path, { method, data, maxRedirects: 0, headers: {
    Accept: 'application/json', [csrf.headerName]: csrf.token, 'X-Idempotency-Key': randomUUID(),
  } })
}
async function login(origin: string, username: string, secret?: string, loginPassword = password) {
  const context = await requests.newContext({ extraHTTPHeaders: { Accept: 'application/json' } })
  const csrf = await (await context.get(origin + '/csrf')).json()
  const loginResponse = await context.post(origin + '/auth/login', { maxRedirects: 0, form: {
    username, password: loginPassword, tenantCode, authenticationProvider: 'LOCAL', authenticationType: 'PASSWORD', _csrf: csrf.token,
  } })
  expect(loginResponse.status(), 'real password login').toBe(302)
  expect(loginResponse.headers().location).not.toContain('error=true')
  const passwordState = await context.storageState()
  if (secret) {
    const nextCsrf = await (await context.get(origin + '/csrf')).json()
    const mfa = await context.post(origin + '/self/security/totp/check-form', { maxRedirects: 0,
      form: { totpCode: totp(secret), redirect: '/', _csrf: nextCsrf.token } })
    expect(mfa.status(), 'real MFA check').toBe(302)
    expect(mfa.headers().location).not.toContain('error=')
    expect((await context.storageState()).cookies.find(c => c.name === 'JSESSIONID')?.value)
      .not.toBe(passwordState.cookies.find(c => c.name === 'JSESSIONID')?.value)
    const old = await requests.newContext({ storageState: passwordState })
    try { await denied(old, B) } finally { await old.dispose() }
  }
  const current = await context.get(origin + '/sys/users/current')
  expect(current.status(), 'authenticated current-user').toBe(200)
  expect((await context.storageState()).cookies.find(c => c.name === 'JSESSIONID')?.httpOnly).toBe(true)
  return context
}
async function denied(context: APIRequestContext, origin: string) {
  const response = await context.get(origin + '/sys/users/current', { maxRedirects: 0 })
  expect([401, 403], 'old Session must be rejected, not a server error').toContain(response.status())
}

test('two real nodes: shared Session, CSRF, revocation, security changes, TTL and node loss', async ({ page, context }) => {
  // Explicit tenant fixture in the disposable DB; no shared-global-setup tenant derivation.
  await page.goto('/login')
  await page.getByRole('button', { name: '租户登录' }).click()
  await page.getByLabel('租户编码').fill(tenantCode)
  await page.getByLabel('用户名').fill(process.env.E2E_USERNAME!)
  await page.getByLabel('密码').fill(password)
  await page.getByRole('button', { name: '登录租户' }).click()
  await page.waitForURL('**/self/security/totp-verify**')
  await page.getByLabel('动态验证码').fill(totp(process.env.E2E_TOTP_SECRET!))
  await page.getByRole('button', { name: '确认' }).click()
  await page.waitForURL(url => !url.pathname.includes('/self/security/totp-verify'))
  await expect.poll(async () => (await context.request.get(A + '/sys/users/current')).status()).toBe(200)
  const admin = context.request
  const currentA = await admin.get(A + '/sys/users/current')
  const currentB = await admin.get(B + '/sys/users/current')
  expect(currentA.status()).toBe(200); expect(currentB.status()).toBe(200)
  expect((await currentA.json()).userId).toBe((await currentB.json()).userId)
  expect((await admin.get(B + '/sys/menus/tree')).status()).toBe(200)
  const username = 'e2e_bff_' + randomBytes(4).toString('hex')
  const userData = { username, nickname: 'BFF isolated acceptance', password, confirmPassword: password,
    enabled: true, accountNonExpired: true, accountNonLocked: true, credentialsNonExpired: true, roleIds: [] }
  const created = await write(admin, A, '/sys/users', userData)
  expect(created.status(), 'create isolated test identity').toBe(200)
  const userId = (await created.json()).id
  expect(userId).toBeTruthy()
  const sessions: APIRequestContext[] = []
  const session = async (origin = A, secret?: string, pw = password) => {
    const value = await login(origin, username, secret, pw); sessions.push(value); return value
  }
  const replay = async (source: APIRequestContext) => {
    // Keep the PRE-mutation cookie: deletion in the caller's cookie jar alone proves no server revocation.
    const value = await requests.newContext({ storageState: await source.storageState() })
    sessions.push(value); return value
  }
  try {
    const first = await session()
    expect((await first.get(B + '/sys/users/current')).status()).toBe(200)
    expect((await first.post(B + '/auth/logout', { maxRedirects: 0 })).status()).toBe(403)
    const loggedOutReplay = await replay(first)
    const logout = await write(first, B, '/auth/logout')
    expect([200, 302]).toContain(logout.status())
    await denied(loggedOutReplay, A)

    const other = await session()
    const owner = await session(B)
    const revoked = await write(owner, A, '/self/security/sessions/revoke-others')
    expect(revoked.status()).toBe(200)
    expect((await revoked.json()).revokedCount).toBeGreaterThan(0)
    await denied(other, B)

    expect((await write(admin, A, '/sys/users/batch/disable', [userId])).status()).toBe(200)
    await denied(owner, B)
    expect((await write(admin, A, '/sys/users/batch/enable', [userId])).status()).toBe(200)
    const beforePassword = await session()
    const newPassword = password + 'B9'
    expect((await write(admin, A, `/sys/users/${userId}`, { ...userData, password: newPassword,
      confirmPassword: newPassword }, 'PUT')).status()).toBe(200)
    await denied(beforePassword, B)
    const beforeBind = await session(A, undefined, newPassword)
    const prebind = await beforeBind.get(A + '/self/security/totp/pre-bind')
    expect(prebind.status()).toBe(200)
    const secret = (await prebind.json()).secretKey
    expect(typeof secret).toBe('string')
    const beforeBindReplay = await replay(beforeBind)
    expect((await write(beforeBind, A, '/self/security/totp/bind', { totpCode: totp(secret) })).status()).toBe(200)
    await denied(beforeBindReplay, B)
    const mfa = await session(A, secret, newPassword)
    expect((await mfa.get(B + '/self/security/status')).status()).toBe(200)
    const beforeUnbindReplay = await replay(mfa)
    expect((await write(mfa, A, '/self/security/totp/unbind', { totpCode: totp(secret), password: newPassword })).status()).toBe(200)
    await denied(beforeUnbindReplay, B)
    console.log('PASS shared Session/CSRF/logout/revoke-others/disable/password/TOTP/MFA fixation')

    const expiring = await session(A, undefined, newPassword)
    await page.goto('about:blank') // stop SPA polling; expiry must be genuine inactivity
    await new Promise(resolve => setTimeout(resolve, 50000))
    await denied(expiring, B)
    console.log('PASS non-default 45s shared-store idle timeout')

    const surviving = await session(A, undefined, newPassword)
    process.kill(Number(process.env.BFF_OWNED_NODE_A_PID), 'SIGTERM')
    await expect.poll(async () => {
      try { await fetch(A + '/csrf', { signal: AbortSignal.timeout(1000) }); return false } catch { return true }
    }, { timeout: 15000 }).toBe(true)
    expect((await surviving.get(B + '/sys/users/current')).status()).toBe(200)
    console.log('PASS node A stopped; previously authenticated Session survives on B')
  } finally {
    for (const value of sessions) await value.dispose()
    // The harness owns and drops the entire disposable DB, including auth/audit/session side effects.
  }
})
