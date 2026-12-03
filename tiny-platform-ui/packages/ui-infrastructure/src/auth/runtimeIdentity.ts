import type { SessionPrincipal } from './auth'

function strings(value: unknown): string[] {
  return Array.isArray(value)
    ? value.filter((item): item is string => typeof item === 'string' && item.length > 0)
    : []
}

function identityRoles(value: unknown): string[] {
  if (!Array.isArray(value)) return []
  const codes = new Set<string>()
  for (const code of value) {
    if (typeof code !== 'string' || code.length === 0 || [...code].length > 50
      || /\p{Cc}|^\p{Z}|\p{Z}$/u.test(code)) return []
    codes.add(code)
  }
  return [...codes].sort()
}

type IdentityFields = {
  authorities?: unknown
  authenticationMethods?: unknown
  permissions?: unknown
  roles?: unknown
  roleCodes?: unknown
}

/** Legacy responses have no authenticationMethods and mix technical markers into authorities. */
export function normalizeIdentityProjection<T extends object>(response: T & IdentityFields) {
  const { permissions, authorities, authenticationMethods, roleCodes, roles, ...identity } = response
  let businessActions: unknown
  if (Array.isArray(authenticationMethods)) {
    businessActions = authorities
  } else if (!('authenticationMethods' in response)) {
    businessActions = permissions
  }
  return {
    ...identity,
    authorities: strings(businessActions).filter(code => !/^(?:ROLE_|FACTOR_|SCOPE_|VERIFIED_CREDENTIAL:)/.test(code)),
    authenticationMethods: strings(authenticationMethods),
    roles: identityRoles(Object.hasOwn(response, 'roles') ? roles : roleCodes),
  }
}

export function runtimeAuthorities(principal?: SessionPrincipal | null): string[] {
  return strings(principal?.authorities)
}

export function runtimeUserId(principal?: SessionPrincipal | null): number | null {
  const raw = principal?.userId ?? principal?.id
  if (typeof raw === 'number' && Number.isFinite(raw) && raw > 0) return raw
  if (typeof raw === 'string' && /^\d+$/.test(raw)) {
    const value = Number(raw)
    return value > 0 ? value : null
  }
  return null
}

export function isPlatformPrincipal(principal?: SessionPrincipal | null): boolean {
  return principal?.activeScopeType === 'PLATFORM'
}
