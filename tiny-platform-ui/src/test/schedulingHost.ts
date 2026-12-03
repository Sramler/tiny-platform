import { configureSchedulingUi } from '@tiny-platform/scheduling-ui/host'
import { getActiveTenantId, resolveActiveTenantQueryValue, withActiveTenantQuery } from '@tiny-platform/ui-infrastructure/utils/tenant'
import { buildPlatformSchedulingPath, buildPlatformSchedulingQuery, isPlatformRuntimePath } from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { vi } from 'vitest'

export function configureSchedulingTestHost(getUser: () => Record<string, unknown> | null, presentation: (key: string) => boolean = () => true) {
  configureSchedulingUi({
    usePresentation: () => presentation,
    request: { get: vi.fn(), post: vi.fn(), put: vi.fn(), delete: vi.fn() },
    getCurrentUser: getUser,
    getAuthorities: () => runtimeAuthorities(getUser()),
    getActiveTenantId,
    resolveActiveTenantQueryValue,
    withActiveTenantQuery,
    buildPlatformSchedulingPath,
    buildPlatformSchedulingQuery,
    isPlatformRuntimePath,
    activeScopeChangedEvent: 'active-scope-changed',
    extractError: (_error, fallback) => fallback,
  })
}
