import { expect, test } from '@playwright/test'
import {
  fetchSchedulingApi,
  isReadonlyIdentityConfigured,
  openSessionApp,
} from './cross-tenant.helpers'

test.describe('real-link: scheduling readonly RBAC', () => {
  test('old readonly authority does not imply PBAC queries, mutations or operations', async ({
    page,
  }) => {
    expect(
      isReadonlyIdentityConfigured(),
      '完整 real-link 套件必须配置 E2E_USERNAME_READONLY / E2E_PASSWORD_READONLY / E2E_TOTP_SECRET_READONLY，禁止静默跳过只读 RBAC 回归',
    ).toBe(true)

    await openSessionApp(page, 'readonly')

    const listTaskTypes = await fetchSchedulingApi<Record<string, unknown>>(
      page,
      '/sys/scheduling/task-types?page=0&size=5',
    )
    // The old console view permission does not imply the new independent PBAC list action.
    expect(listTaskTypes.status).toBe(403)

    const createTaskType = await fetchSchedulingApi<Record<string, unknown>>(page, '/sys/scheduling/task-types', {
      method: 'POST',
      body: {
        commandId: await page.evaluate(() => crypto.randomUUID()),
        paramSchema: null,
        code: `readonly-blocked-${Date.now()}`,
        name: 'readonly blocked',
        description: 'readonly identity should be denied by RBAC',
        executor: 'loggingTaskExecutor',
        enabled: true,
        defaultTimeoutSec: 0,
        defaultMaxRetry: 0,
      },
      idempotencyKey: `readonly-create-${Date.now()}`,
    })
    expect(createTaskType.status).toBe(403)

    const triggerChain = await fetchSchedulingApi<Record<string, unknown>>(page, '/scheduling/chain/999999/trigger', {
      method: 'POST',
      idempotencyKey: `readonly-trigger-${Date.now()}`,
    })
    expect(triggerChain.status).toBe(403)

    const listAudits = await fetchSchedulingApi<Record<string, unknown>>(
      page,
      '/sys/scheduling/audits?page=0&size=5',
    )
    expect(listAudits.status).toBe(403)

    const clusterStatus = await fetchSchedulingApi<Record<string, unknown>>(
      page,
      '/platform/scheduling/cluster',
    )
    expect(clusterStatus.status).toBe(403)
  })
})
