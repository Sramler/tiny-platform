import { expect, test } from '@playwright/test'
import {
  createTaskType,
  expectTenantMismatchPayload,
  fetchSchedulingApi,
  isCrossTenantIdentityConfigured,
  openSessionApp,
  openSecondaryAuthenticatedPage,
  primaryAuthStatePath,
} from './cross-tenant.helpers'

/**
 * real-link：B 租户身份访问 A 租户资源应被隔离
 *
 * 目标：
 * - 使用第二租户身份（tenant B）作为当前浏览器 storageState。
 * - 使用主自动化身份（tenant A）创建真实资源，再验证 tenant B 无法读取。
 * - 额外验证 tenant B 若伪造 `X-Active-Tenant-Id = tenant A`，后端会返回 tenant_mismatch。
 */

test.describe('real-link: tenant B is isolated from tenant A resources', () => {
  test('tenant B cannot read tenant A task type and spoofing tenant A header is rejected', async ({
    browser,
    page,
    baseURL,
  }) => {
    test.skip(
      !isCrossTenantIdentityConfigured(),
      '缺少 E2E_TENANT_CODE_B / E2E_USERNAME_B / E2E_PASSWORD_B / E2E_TOTP_SECRET_B，跳过双身份跨租户回归',
    )

    await openSessionApp(page, 'secondary')
    const tenantA = await openSecondaryAuthenticatedPage(
      browser,
      primaryAuthStatePath,
      'primary',
      baseURL,
    )

    try {
      const ownedByTenantA = await createTaskType(tenantA.page, 'tenant-a-owned')
      expect(ownedByTenantA.ownerTenantId).toBeTruthy()

      const ownerRead = await fetchSchedulingApi<{ record?: { id?: string } }>(
        tenantA.page,
        `/sys/scheduling/task-types/${ownedByTenantA.id}`,
      )
      expect(ownerRead.status).toBe(200)
      expect(String(ownerRead.payload?.record?.id)).toBe(ownedByTenantA.id)

      const directCrossTenantRead = await fetchSchedulingApi<Record<string, unknown>>(
        page,
        `/sys/scheduling/task-types/${ownedByTenantA.id}`,
      )
      expect([404, 403]).toContain(directCrossTenantRead.status)

      const spoofedTenantHeaderRead = await fetchSchedulingApi<Record<string, unknown>>(
        page,
        `/sys/scheduling/task-types/${ownedByTenantA.id}`,
        {
          overrideTenantId: ownedByTenantA.ownerTenantId ?? undefined,
        },
      )
      expect(spoofedTenantHeaderRead.status).toBe(403)
      expectTenantMismatchPayload(spoofedTenantHeaderRead.payload)
    } finally {
      await tenantA.context.close().catch(() => {})
    }
  })
})
