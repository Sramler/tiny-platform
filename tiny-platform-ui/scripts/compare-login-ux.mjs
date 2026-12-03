// Compare two production builds against the same local, synthetic Session service.
// node scripts/compare-login-ux.mjs <before-dist> <after-dist> [repetitions]
import { readFile, stat } from 'node:fs/promises'
import { createServer } from 'node:http'
import path from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { chromium } from 'playwright'

const [beforeDir, afterDir, samples = '3'] = process.argv.slice(2)
const repetitions = Number(samples)
if (!beforeDir || !afterDir || !Number.isSafeInteger(repetitions) || repetitions < 1) {
  throw new Error('Usage: node scripts/compare-login-ux.mjs <before-dist> <after-dist> [repetitions]')
}
const dirs = { before: path.resolve(beforeDir), after: path.resolve(afterDir) }
await Promise.all(Object.values(dirs).map(dir => stat(path.join(dir, 'index.html'))))
const mime = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.woff2': 'font/woff2' }
const csrf = { token: 'synthetic-token', parameterName: '_csrf', headerName: 'X-XSRF-TOKEN' }
// Both builds receive the historical Session response so pre-migration builds can exercise the same workbench actions.
const principal = { id: 1, userId: '1', username: 'operator', activeScopeType: 'PLATFORM', activeTenantId: null, permissionsVersion: 'fixture-v1', permissions: ['platform:idempotent:metrics:read'] }
const security = { disableMfa: false, forceMfa: false, totpBound: false, totpActivated: false, requireTotp: false }
const totp = {
  subjectId: '1', scopeType: 'PLATFORM', tenantId: null, permissionsVersion: 'fixture-v1',
  credential: { userId: '1', state: 'ABSENT', realmKey: 'GLOBAL', sharedAcrossScopes: true, generation: '0' },
  enrollment: { state: 'ABSENT', revision: '0', baseCredentialGeneration: '0' },
}
const menu = [
  { id: 99, name: 'dashboard', title: '工作台', url: '/', component: '/views/HomeView.vue', enabled: true, children: [] },
  { id: 100, name: 'system', title: '系统管理', url: null, component: null, enabled: true, children: [
    { id: 101, name: 'idempotent-ops', title: '幂等治理', url: '/ops/idempotent', component: '/views/idempotent/Overview.vue', enabled: true, children: [] },
  ] },
]
const snapshot = { windowMinutes: 60, windowStartEpochMillis: 0, windowEndEpochMillis: 3600000,
  passCount: 18, hitCount: 3, successCount: 15, failureCount: 0, storeErrorCount: 0,
  validationRejectCount: 1, rejectCount: 4, totalCheckCount: 22, conflictRate: 0.14, storageErrorRate: 0 }
const latencyMs = { submitCsrf: 800, postLogin: 100, identity: 80, security: 70, menu: 300, summary: 160, hotspots: 120, slowSummary: 6000 }

// A fresh browser context and Session are used for each trial. The server only serves fixture data and the chosen build.
async function startFixture(directory, scenario) {
  const counts = { login: 0, csrf: 0, summary: 0, hotspots: 0 }
  const server = createServer(async (req, res) => {
    const pathname = new URL(req.url, 'http://localhost').pathname
    const json = (data, status = 200) => res.writeHead(status, { 'content-type': 'application/json', 'cache-control': 'no-store' }).end(JSON.stringify(data))
    try {
      if (pathname === '/csrf') {
        if (++counts.csrf === 2) await delay(latencyMs.submitCsrf)
        return json(csrf)
      }
      if (pathname === '/auth/login' && req.method === 'POST') {
        counts.login++
        await delay(latencyMs.postLogin)
        return res.writeHead(303, { location: '/bootstrap?redirect=%2F' }).end()
      }
      if (req.method !== 'GET') return json({}, 405)
      if (pathname === '/sys/users/current') {
        await delay(latencyMs.identity)
        return counts.login ? json(principal) : json({}, 401)
      }
      if (pathname === '/self/security/status') { await delay(latencyMs.security); return json(security) }
      if (pathname === '/self/identity/totp') return json(totp)
      if (pathname === '/sys/menus/tree') { await delay(latencyMs.menu); return json(menu) }
      if (pathname === '/metrics/idempotent') {
        const first = ++counts.summary === 1
        await delay(scenario === 'slow-summary' && first ? latencyMs.slowSummary : latencyMs.summary)
        return scenario === 'summary-503' && first ? json({ message: '统计暂不可用' }, 503) : json(snapshot)
      }
      if (pathname === '/metrics/idempotent/top-keys') {
        counts.hotspots++
        await delay(latencyMs.hotspots)
        return json({ topKeys: [{ key: 'fixture-hotspot', count: 6 }] })
      }
      if (pathname === '/metrics/idempotent/mq') return json({ successCount: 3, failureCount: 0, duplicateRate: 0 })
      if (pathname === '/self/authorization/events') return res.writeHead(204).end()
      let filename
      if (req.headers['sec-fetch-mode'] === 'navigate') filename = path.join(directory, 'index.html')
      else {
        filename = path.resolve(directory, '.' + decodeURIComponent(pathname))
        if (!filename.startsWith(directory + path.sep) || !path.extname(filename)) return json({}, 404)
      }
      const body = await readFile(filename)
      res.writeHead(200, { 'content-type': mime[path.extname(filename)] || 'application/octet-stream', 'cache-control': 'no-store' }).end(body)
    } catch { if (!res.headersSent) json({}, 404) }
  })
  await new Promise((resolve, reject) => server.once('error', reject).listen(0, '127.0.0.1', resolve))
  return { server, counts, origin: `http://127.0.0.1:${server.address().port}` }
}

function observeInteraction() {
  const mark = name => {
    if (sessionStorage.getItem('ux:' + name) === null) sessionStorage.setItem('ux:' + name, String(performance.timeOrigin + performance.now()))
  }
  document.addEventListener('click', event => {
    if (event.target.closest?.('form.login-form button[type=submit]')) mark('click')
    if (event.target.closest?.('[data-testid=skip]')) mark('skipClick')
  }, true)
  const inspect = () => {
    const submit = document.querySelector('form.login-form button[type=submit]')
    if (submit?.disabled && /登录中|正在登录/.test(submit.textContent)) mark('feedback')
    if (document.querySelector('[data-testid=skip]:not(:disabled)')) mark('skipReady')
    if (document.querySelector('.workbench-shell') && document.querySelector('.sider')?.getBoundingClientRect().width > 0) mark('workbench')
    if (document.querySelector('.workbench-shell .ant-statistic-content')?.textContent.trim() === '18'
        && document.querySelector('.workbench-shell')?.textContent.includes('fixture-hotspot')) mark('metrics')
  }
  new MutationObserver(inspect).observe(document, { childList: true, subtree: true, attributes: true, characterData: true })
}

async function run(browser, version, scenario, trial) {
  const fixture = await startFixture(dirs[version], scenario)
  const context = await browser.newContext({ serviceWorkers: 'block', viewport: { width: 1440, height: 960 }, locale: 'zh-CN' })
  let page
  try {
    await context.route('**/*', route => new URL(route.request().url()).origin === fixture.origin ? route.continue() : route.abort())
    await context.addInitScript(observeInteraction)
    page = await context.newPage()
    page.setDefaultTimeout(12000)
    await page.goto(fixture.origin + '/login?redirect=%2F')
    await page.getByRole('button', {name: '平台登录', exact: true}).click()
    await page.getByLabel('用户名').fill('operator')
    await page.getByLabel('密码').fill('synthetic-session-only')
    await page.waitForFunction(() => !!document.querySelector('input[name="_csrf"]')?.value)
    await page.getByRole('button', {name: '登录平台', exact: true}).click()
    await page.getByRole('button', {name: '暂不设置，继续访问'}).click()
    await page.waitForFunction(() => sessionStorage.getItem('ux:workbench') !== null)
    await page.waitForFunction(() => sessionStorage.getItem('ux:metrics') !== null || location.pathname.startsWith('/exception/')
      || document.querySelector('.workbench-shell [role=alert]'))
    const outcome = { path: new URL(page.url()).pathname, showsHotspot: await page.getByText('fixture-hotspot', {exact:true}).isVisible() }
    outcome.sidebarVisible = await page.locator('.sider').isVisible()
    outcome.localRetry = await page.getByRole('button', {name:'重试指标汇总'}).isVisible()
    if (scenario === 'summary-503' && outcome.localRetry) {
      await page.getByRole('button', {name:'重试指标汇总'}).click()
      await page.waitForFunction(() => sessionStorage.getItem('ux:metrics') !== null)
      outcome.recovered = true
    }
    outcome.summaryReads = fixture.counts.summary
    outcome.hotspotReads = fixture.counts.hotspots
    if (scenario === 'summary-503' && outcome.sidebarVisible) {
      await page.locator('.sider').getByText('系统管理', {exact:true}).click()
      await page.getByRole('heading', {name:'幂等治理页'}).waitFor()
      outcome.sidebarNavigated = true
    }
    const timings = await page.evaluate(() => {
      const at = name => sessionStorage.getItem('ux:' + name)
      const since = name => at(name) === null ? null : Math.round(Number(at(name)) - Number(at('click')))
      return { feedbackMs: since('feedback'), optionalReadyMs: since('skipReady'), optionalClickMs: since('skipClick'), workbenchMs: since('workbench'), metricsMs: since('metrics') }
    })
    if (timings.optionalClickMs === null || fixture.counts.login !== 1) throw new Error('Invalid optional-MFA or login sample')
    return {version, scenario, trial, ...timings, ...outcome}
  } catch (e) {
    throw new Error(`${version}/${scenario}/${trial} failed on ${page && new URL(page.url()).pathname}: ${e.message}; requests ${JSON.stringify(fixture.counts)}`, {cause: e})
  } finally {
    await context.close()
    fixture.server.closeAllConnections()
    await new Promise(resolve => fixture.server.close(resolve))
  }
}

const browser = await chromium.launch()
try {
  console.log(JSON.stringify({chromium: browser.version(), latencyMs, repetitions}))
  for (const version of ['before', 'after']) await run(browser, version, 'healthy', 'warmup')
  for (const scenario of ['healthy', 'summary-503', 'slow-summary']) {
    const n = scenario === 'slow-summary' ? 1 : repetitions
    for (let i = 0; i < n; i++) {
      for (const version of i % 2 ? ['after', 'before'] : ['before', 'after']) console.log(JSON.stringify(await run(browser, version, scenario, i + 1)))
    }
  }
} finally { await browser.close() }
