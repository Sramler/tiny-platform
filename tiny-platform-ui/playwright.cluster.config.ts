import { defineConfig, devices } from '@playwright/test'

for (const key of ['BFF_NODE_A_URL', 'BFF_NODE_B_URL', 'BFF_OWNED_NODE_A_PID', 'E2E_FRONTEND_BASE_URL']) {
  if (!process.env[key]) throw new Error(`Run verify-bff-cluster.mjs; missing ${key}`)
}
if (!/^e2e_bff_[a-f0-9]+$/.test(process.env.E2E_DB_NAME ?? '')) {
  throw new Error('Cluster destructive tests require an owned disposable database')
}
export default defineConfig({
  testDir: './e2e/cluster', workers: 1, retries: 0, timeout: 240_000,
  outputDir: 'test-results/bff-cluster',
  use: { ...devices['Desktop Chrome'], baseURL: process.env.E2E_FRONTEND_BASE_URL,
    actionTimeout: 15000, navigationTimeout: 30000,
    trace: 'off', video: 'off', screenshot: 'only-on-failure' },
})
