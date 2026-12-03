import { normalizeIdentityProjection } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import request from '@tiny-platform/ui-infrastructure/utils/request'

export interface TokenDebugDecodeResponse {
  authorities: string[]
  authenticationMethods: string[]
  roles: string[]
  permissionsVersion: string | null
  activeScopeType: string | null
  activeTenantId: number | null
  /** Allowlisted issued-token diagnostics; never current authorization or arbitrary raw claims. */
  claims: Record<string, unknown>
}

export function decodePlatformToken(token: string) {
  return request.post<TokenDebugDecodeResponse>('/sys/platform/token-debug/decode', { token })
    .then(response => normalizeIdentityProjection(response))
}
