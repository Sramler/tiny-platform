import { expect, test, type Locator } from '@playwright/test'

// This application uses light surfaces, including overlays attached directly to body.
async function textContrast(text: Locator, surface: Locator) {
  const background = await surface.evaluate(el => getComputedStyle(el).backgroundColor)
  return text.evaluate((el, background) => {
    const canvas = document.createElement('canvas')
    canvas.width = canvas.height = 1
    const context = canvas.getContext('2d')!
    function paint(color: string) {
      context.fillStyle = color
      context.fillRect(0, 0, 1, 1)
      const [r, g, b] = Array.from(context.getImageData(0, 0, 1, 1).data, value => {
        const channel = value / 255
        return channel <= 0.04045 ? channel / 12.92 : ((channel + 0.055) / 1.055) ** 2.4
      })
      return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
    paint('white')
    const surfaceLuminance = paint(background)
    const textLuminance = paint(getComputedStyle(el).color)
    return (Math.max(surfaceLuminance, textLuminance) + 0.05) / (Math.min(surfaceLuminance, textLuminance) + 0.05)
  }, background)
}

for (const appearance of ['light', 'dark'] as const) {
  test(`app text, primary button and tooltip stay readable with ${appearance} OS appearance`, async ({ page }) => {
    await page.emulateMedia({ colorScheme: appearance, reducedMotion: 'reduce' })
    // The public error view needs no authenticated session or business fixtures.
    await page.route('**/sys/users/current', route => route.fulfill({ status: 401, json: {} }))
    await page.route('**/csrf', route => route.fulfill({
      json: { token: 'test', parameterName: '_csrf', headerName: 'X-CSRF-TOKEN' },
    }))
    await page.goto('/exception/403?traceId=theme-check')
    await expect(page.getByRole('heading', { name: '访问被拒绝' })).toBeVisible()
    await expect(page.locator('html')).toHaveCSS('color-scheme', 'light')

    const card = page.locator('.ant-card')
    expect(await textContrast(page.locator('body'), card), 'inherited body text on the application card').toBeGreaterThanOrEqual(4.5)
    const homeButton = page.getByRole('button', { name: '返回首页' })
    expect(await textContrast(homeButton, homeButton), 'primary button label').toBeGreaterThanOrEqual(4.5)

    await card.locator('.anticon-info-circle').hover()
    const tooltip = page.getByRole('tooltip')
    await expect(tooltip).toContainText('用于追踪本次请求')
    expect(await textContrast(tooltip, tooltip), 'tooltip text on its own surface').toBeGreaterThanOrEqual(4.5)
  })
}
