import type { TinyUiModule } from '@tiny-platform/ui-contracts'
import { builtinTinyUiModules as buildSelectedTinyUiModules } from 'virtual:tiny-ui-builtins'

function normalizePageKey(key: string): string {
  return key.trim().replace(/^\/?views\//, '').replace(/^\//, '').toLowerCase()
}

export const builtinTinyUiModules: readonly TinyUiModule[] = buildSelectedTinyUiModules

export function resolveBuiltinTinyUiPage(component: string) {
  const key = normalizePageKey(component)
  for (const module of builtinTinyUiModules) {
    for (const page of module.pages ?? []) {
      if ([page.key, ...(page.aliases ?? [])].some((candidate) => normalizePageKey(candidate) === key)) {
        return page.load
      }
    }
  }
  return undefined
}
