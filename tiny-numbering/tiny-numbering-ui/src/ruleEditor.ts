import type { NumberingElementDefinition, StructuredRuleDraft } from './api/numbering'

const RULE_CODE = /^[A-Za-z][A-Za-z0-9_-]{0,63}$/
const SEPARATOR = /^[-_/.:]*$/

export function characterSetOf(element: NumberingElementDefinition): string {
  return ({
    UPPER: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ',
    LOWER: 'abcdefghijklmnopqrstuvwxyz',
    ALNUM: '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ',
    UPPER_NUMERIC: 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789',
    CUSTOM: element.sourceRef || '',
  }[element.format || 'UPPER'] || '')
}

export function validateStructuredRuleDraft(draft: StructuredRuleDraft): string[] {
  const errors: string[] = []
  if (!RULE_CODE.test(draft.ruleCode.trim())) errors.push('规则编码须以字母开头，仅包含字母、数字、下划线或短横线，最长 64 位')
  if (draft.encodingMode !== 'MANUAL' && draft.elements.length === 0) errors.push('自动编码至少需要一个编号元素')
  const generators = draft.elements.filter(item => ['SEQUENCE', 'CHAR_SEQUENCE', 'GENERATED_ID'].includes(item.type))
  if (generators.length > 1) errors.push('数字流水、字符流水和通用标识最多只能存在一个')
  if (!Number.isInteger(draft.initialValue) || draft.initialValue < 0) errors.push('流水初始值必须是非负整数')
  if (!Number.isInteger(draft.step) || draft.step < 1) errors.push('流水步长必须是正整数')
  if (draft.maxValue != null && draft.maxValue < draft.initialValue) errors.push('流水最大值不能小于初始值')

  let estimatedLength = 0
  draft.elements.forEach((element, index) => {
    const label = `第 ${index + 1} 个元素`
    for (const separator of [element.separatorBefore, element.separatorAfter]) {
      if (separator && (separator.length > 8 || !SEPARATOR.test(separator))) errors.push(`${label}分隔符仅允许 -_/.:，最长 8 位`)
      estimatedLength += separator?.length || 0
    }
    if (element.type === 'CONSTANT') {
      if (!element.literal || element.literal.length > 64 || /[{}]/.test(element.literal)) errors.push(`${label}常量不能为空、不能含花括号且最长 64 位`)
      estimatedLength += element.literal?.length || 0
    } else if (element.type === 'DATE_TIME') {
      if (!element.format || element.format.length > 32) errors.push(`${label}时间格式不能为空且最长 32 位`)
      estimatedLength += element.format?.replace(/[A-Za-z]/g, '0').length || 0
    } else if (element.type === 'ATTRIBUTE') {
      if (!element.sourceRef) errors.push(`${label}必须选择属性来源`)
      if (element.length != null && (element.length < 1 || element.length > 64)) errors.push(`${label}属性长度必须在 1 到 64 之间`)
      estimatedLength += element.length || 0
    } else if (element.type === 'SEQUENCE' || element.type === 'CHAR_SEQUENCE') {
      if (!element.length || element.length < 1 || element.length > 18) errors.push(`${label}流水长度必须在 1 到 18 之间`)
      estimatedLength += element.length || 0
      if (element.type === 'CHAR_SEQUENCE') {
        const charset = characterSetOf(element)
        if (!/^[A-Za-z0-9]{2,64}$/.test(charset) || new Set(charset).size !== charset.length) errors.push(`${label}字符集须包含 2 到 64 个不重复的字母或数字`)
        if (!element.literal || element.literal.length > (element.length || 0) || [...element.literal].some(value => !charset.includes(value))) errors.push(`${label}字符流水初始值必须属于字符集且不能超过设置长度`)
        if (element.paddingDirection !== 'NONE' && charset.includes(element.paddingChar || '')) errors.push(`${label}补位符不能属于字符集`)
      }
    } else if (element.type === 'GENERATED_ID') {
      estimatedLength += element.format === 'SNOWFLAKE' ? 19 : element.format === 'ULID' ? 26 : 36
    }
  })
  if (estimatedLength > 128) errors.push(`预计编号长度 ${estimatedLength} 超过 128 位上限`)
  return [...new Set(errors)]
}
