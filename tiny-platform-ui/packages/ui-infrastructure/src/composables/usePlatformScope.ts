import { computed } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { isPlatformPrincipal } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'

export function usePlatformScope() {
  const { user } = useAuth()
  const isPlatformScope = computed(() => isPlatformPrincipal(user.value))
  return { isPlatformScope }
}
