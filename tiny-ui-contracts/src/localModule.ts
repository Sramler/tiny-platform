import type { TinyUiModule, TinyUiPageLoader } from '@tiny-platform/ui-contracts'

type LocalTinyUiModuleOptions = Pick<
  TinyUiModule,
  'permissions' | 'navigation' | 'featureFlags' | 'requires' | 'optionalDependencies' | 'incompatibleWith'
> & {
  /** 持久化菜单组件键与模块物理目录不一致时，由模块显式声明兼容别名。 */
  pageAliases?: Readonly<Record<string, readonly string[]>>
}

export function tinyUiPageKey(path: string): string {
  const normalized = path.replaceAll('\\', '/').split('?')[0] ?? path
  const pagesMarker = '/pages/'
  const markerIndex = normalized.lastIndexOf(pagesMarker)
  if (markerIndex >= 0) return normalized.slice(markerIndex + pagesMarker.length)
  return normalized.replace(/^\.\/pages\//, '').replace(/^pages\//, '')
}

export function createLocalTinyUiModule(
  id: string,
  pageModules: Record<string, TinyUiPageLoader>,
  options: LocalTinyUiModuleOptions = {},
): TinyUiModule {
  const { pageAliases = {}, ...moduleOptions } = options
  return {
    id,
    apiVersion: '1.0.0',
    ...moduleOptions,
    pages: Object.entries(pageModules).map(([path, load]) => {
      const key = tinyUiPageKey(path)
      return {
        key,
        aliases: pageAliases[key] ? [...pageAliases[key]] : undefined,
        load,
      }
    }),
  }
}
