import { defineConfig, devices } from '@playwright/test'

// Browser-only fault injection against the existing local dev frontend.
// No backend mocks, login, database writes, or replacement application server.
export default defineConfig({
  testDir: './e2e',
  testMatch: 'startup-recovery.spec.ts',
  workers: 1,
  timeout: 30_000,
  expect: { timeout: 10_000 },
  use: {
    ...devices['Desktop Chrome'],
    channel: 'chrome',
    baseURL: 'http://localhost:5173',
    trace: 'retain-on-failure',
  },
})
