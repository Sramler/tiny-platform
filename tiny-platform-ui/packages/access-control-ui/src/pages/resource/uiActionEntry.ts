import type { CarrierItem } from '../../api/carrier'

export function uiActionEntryLabel(reference: boolean | null | undefined) {
  if (reference === true) return '引用入口'
  if (reference === false) return '直接入口'
  return '未知'
}

export function uiActionTargetLabel(target: CarrierItem['referenceTarget']) {
  if (!target) return '引用目标不可见'
  const action = target.title || target.name
  return target.pageTitle ? `${target.pageTitle} › ${action}` : action
}
