import { expect, test, type Page } from '@playwright/test'

// Local mock-assisted resource recovery tests. Only startup JS is intercepted;
// these tests make no authenticated business requests or backend mutations.
async function expectMounted(page: Page) {
  await expect.poll(() => page.evaluate(() =>
    (window as Window & { __TINY_APP_MOUNTED__?: boolean }).__TINY_APP_MOUNTED__,
  )).toBe(true)
  await expect(page.locator('#app-preboot-text')).toHaveCount(0)
}
async function retry(page: Page, pattern: string) {
  await page.unroute(pattern)
  await page.getByRole('button', { name: '重新加载', exact: true }).click()
  await expectMounted(page)
}

test('normal startup and repeated reloads mount without dependency failures', async ({ page }) => {
  const failures: string[] = []
  page.on('response', response => {
    if (response.status() >= 400 && /(?:\.js|\.ts)(?:\?|$)/.test(response.url())) {
      failures.push(`${response.status()} ${response.url()}`)
    }
  })
  page.on('pageerror', error => failures.push(error.message))
  for (let i = 0; i < 3; i++) {
    await page.goto('/')
    await expectMounted(page)
  }
  expect(failures).toEqual([])
})

test('real Vite outdated dependency 504 becomes a recoverable failure', async ({ page }) => {
  await page.clock.install()
  await page.route('**/src/main.ts', route => route.fulfill({
    contentType: 'text/javascript',
    body: 'import "/node_modules/.vite/deps/vue.js?v=00000000"',
  }))
  const response = page.waitForResponse(r => r.url().includes('vue.js?v=00000000'))
  await page.goto('/')
  expect((await response).status()).toBe(504)
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
  await page.clock.fastForward(20_000)
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
  await retry(page, '**/src/main.ts')
})

for (const resource of ['startup', 'main']) {
  test(`${resource} network failure offers recovery`, async ({ page }) => {
    const pattern = `**/src/${resource}.ts`
    await page.route(pattern, route => route.abort('failed'))
    await page.goto('/')
    await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
    await retry(page, pattern)
  })
}

test('entry evaluation exception offers recovery', async ({ page }) => {
  await page.route('**/src/main.ts', route => route.fulfill({
    contentType: 'text/javascript', body: 'throw new Error("startup regression fixture")',
  }))
  await page.goto('/')
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动失败')
  await retry(page, '**/src/main.ts')
})

test('pending entry times out without an automatic reload loop and can be retried', async ({ page }) => {
  await page.clock.install()
  let navigations = 0
  page.on('request', request => { if (request.isNavigationRequest()) navigations++ })
  // A never-settled top-level await models an entry graph that cannot finish.
  await page.route('**/src/main.ts', route => route.fulfill({
    contentType: 'text/javascript', body: 'await new Promise(() => {})',
  }))
  await page.goto('/')
  await expect(page.locator('#app-preboot-text')).toBeVisible()
  await page.clock.fastForward(15_000)
  await expect(page.locator('#app-preboot-text')).toContainText('应用启动超时')
  await page.clock.fastForward(60_000)
  expect(navigations).toBe(1)
  await retry(page, '**/src/main.ts')
})

test('a stalled resource shows timeout and still mounts when the response arrives', async ({ page }) => {
  await page.clock.install()
  let release!: () => void
  const gate = new Promise<void>(resolve => { release = resolve })
  let intercepted!: () => void
  const started = new Promise<void>(resolve => { intercepted = resolve })
  await page.route('**/src/main.ts', async route => {
    intercepted()
    await gate
    await route.continue()
  })
  try {
    await page.goto('/')
    await started
    await page.clock.fastForward(16_000)
    await expect(page.locator('#app-preboot-text')).toContainText('应用启动超时')
    release()
    await expectMounted(page)
  } finally {
    release()
  }
})
