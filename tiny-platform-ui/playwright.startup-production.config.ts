import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  testMatch: 'startup-production.spec.ts',
  workers: 1,
  timeout: 30_000,
  expect: { timeout: 10_000 },
  use: {
    ...devices['Desktop Chrome'],
    channel: 'chrome',
    baseURL: 'http://127.0.0.1:4187',
    trace: 'retain-on-failure',
  },
  webServer: {
    command: 'npm run build:prod -- --outDir output/startup-production --manifest && node e2e/fixtures/production-startup-server.mjs',
    url: 'http://127.0.0.1:4187',
    reuseExistingServer: false,
    timeout: 180_000,
  },
})
