import { readFileSync } from 'node:fs'
import { expect, test, type Page } from '@playwright/test'

type Asset = { file: string; imports?: string[]; css?: string[] }
let manifest: Record<string, Asset>
let entry: string
let main: string
test.beforeAll(() => {
  manifest = JSON.parse(readFileSync(new URL('../output/startup-production/.vite/manifest.json', import.meta.url), 'utf8'))
  entry = '/' + manifest['index.html']!.file
  main = '/' + manifest['src/main.ts']!.file
})
async function mounted(page: Page) {
  await expect.poll(() => page.evaluate(() =>
    (window as Window & { __TINY_APP_MOUNTED__?: boolean }).__TINY_APP_MOUNTED__,
  )).toBe(true)
  await expect(page.locator('#app-preboot-text')).toHaveCount(0)
}
async function recover(page: Page, path: string) {
  await page.unroute(`**${path}`)
  await page.getByRole('button', { name: '重新加载', exact: true }).click()
  await mounted(page)
}

test('production assets mount under deployment CSP with no dev URLs or script errors', async ({ page }) => {
  const failures: string[] = []
  const scripts: string[] = []
  page.on('pageerror', error => failures.push(error.message))
  page.on('response', response => {
    if (response.request().resourceType() === 'script') {
      scripts.push(response.url())
      if (response.status() >= 400) failures.push(response.url())
    }
  })
  for (const path of ['/', '/login', '/']) {
    const response = await page.goto(path)
    expect(response!.headers()['content-security-policy']).toContain("script-src 'self'")
    await mounted(page)
  }
  expect(scripts.some(url => url.includes('/assets/'))).toBe(true)
  expect(scripts.some(url => /\/(?:src|@vite|node_modules)\//.test(url))).toBe(false)
  expect(failures).toEqual([])
})

for (const resource of ['entry', 'main', 'vendor', 'css'] as const) {
  test(`missing production ${resource} displays failure and recovers`, async ({ page }) => {
    const dependency = manifest['src/main.ts']!.imports!.find(key => key.includes('vendor-antd'))!
    const path = resource === 'entry' ? entry : resource === 'main' ? main
      : resource === 'vendor' ? '/' + manifest[dependency]!.file
      : '/' + manifest['src/main.ts']!.css![0]
    await page.route(`**${path}`, route => route.fulfill({ status: 404, body: 'Not found' }))
    const failed = page.waitForResponse(r => new URL(r.url()).pathname === path && r.status() === 404)
    await page.goto('/')
    await failed
    await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
    await recover(page, path)
  })
}

test('production chunk 504 offers recovery instead of indefinite waiting', async ({ page }) => {
  await page.clock.install()
  await page.route(`**${main}`, route => route.fulfill({ status: 504, body: 'Gateway Timeout' }))
  await page.goto('/')
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
  await page.clock.fastForward(20_000)
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
  await recover(page, main)
})

test('production script evaluation error offers recovery', async ({ page }) => {
  await page.route(`**${main}`, route => route.fulfill({ contentType: 'text/javascript', body: 'throw new Error("production startup fixture")' }))
  await page.goto('/')
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
  await recover(page, main)
})

test('stalled production chunk times out without reload loops and mounts after arrival', async ({ page }) => {
  await page.clock.install()
  let release!: () => void
  const gate = new Promise<void>(resolve => { release = resolve })
  let intercepted!: () => void
  const requested = new Promise<void>(resolve => { intercepted = resolve })
  let navigations = 0
  page.on('request', request => { if (request.isNavigationRequest()) navigations++ })
  await page.route(`**${main}`, async route => { intercepted(); await gate; await route.continue() })
  try {
    await page.goto('/')
    await requested
    await page.clock.fastForward(16_000)
    await expect(page.locator('#app-preboot-text')).toContainText('应用启动超时')
    await page.clock.fastForward(60_000)
    expect(navigations).toBe(1)
    release()
    await mounted(page)
  } finally { release() }
})

test('production initialization that never settles can be retried after timeout', async ({ page }) => {
  await page.clock.install()
  await page.route(`**${main}`, route => route.fulfill({
    contentType: 'text/javascript', body: 'await new Promise(() => {})',
  }))
  await page.goto('/')
  await page.clock.fastForward(16_000)
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动超时')
  await recover(page, main)
})
