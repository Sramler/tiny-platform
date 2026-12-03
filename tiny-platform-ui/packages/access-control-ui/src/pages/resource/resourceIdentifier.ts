/** Resource names and UI action keys; never apply this to permissions or paths. */
export const RESOURCE_IDENTIFIER_PATTERN = /^[a-z0-9]+(?:-[a-z0-9]+)*$/
export const RESOURCE_IDENTIFIER_MESSAGE = '标识须为1–100位小写英文字母、数字和短横线，不可使用连续或首尾短横线。'
export function isResourceIdentifier(value: string): boolean {
  return value.length <= 100 && RESOURCE_IDENTIFIER_PATTERN.test(value)
}
