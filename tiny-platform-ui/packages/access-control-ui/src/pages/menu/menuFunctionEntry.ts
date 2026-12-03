import type { MenuItem, MenuPageLink } from '../../api/menu'

export type MenuEntry = Pick<MenuItem, 'type' | 'presentation' | 'projectionKind' | 'functionModule' | 'contentPage'>

export function menuFunctionModule(entry?: MenuEntry) {
  if (entry?.type === 1 && entry.projectionKind !== 'STRUCTURAL_ANCESTOR') return entry.functionModule
}

export function ownsPageContent(entry: MenuEntry): boolean {
  return entry.type === 1 && entry.projectionKind !== 'STRUCTURAL_ANCESTOR' && !entry.contentPage
}

export function canHostRouteTabs(page?: Pick<MenuItem, 'type' | 'enabled' | 'presentation' | 'projectionKind'>): boolean {
  return page?.type === 1 && page.enabled !== false && page.presentation !== 'TAB' && page.projectionKind !== 'STRUCTURAL_ANCESTOR'
}

export function menuEntryType(entry?: MenuEntry): string {
  if (entry?.projectionKind === 'STRUCTURAL_ANCESTOR') return '仅展示层级'
  if (entry?.type === 0) return '目录'
  if (entry?.type !== 1) return '—'
  const presentation = entry.presentation === 'TAB' ? '路由页签' : '独立页面'
  if (entry.contentPage) return presentation + ' · 引用页面'
  return menuFunctionModule(entry)?.reference ? presentation + ' · 引用功能' : presentation
}

export function contentPageLabel(target: MenuPageLink): string {
  return target.title || '引用页面不可见'
}
