import { expect, it } from 'vitest'
import { resourceWriteError } from './resourceWriteError'
it('explains server conflicts without exposing generic payloads', () => {
  expect(resourceWriteError({response:{status:409,data:{detail:'资源标识已存在'}}})).toContain('资源标识已存在；当前草稿已保留')
  expect(resourceWriteError({response:{status:409,data:{detail:{unsafe:'object'}}}})).toContain('发生冲突')
  expect(resourceWriteError({response:{status:403,data:{detail:'not a conflict'}}},'禁止')).toBe('禁止')
  expect(resourceWriteError({response:{status:400,data:{detail:'实际接口动作与当前资源业务动作不一致'}}})).toContain('实际接口动作与当前资源业务动作不一致；当前草稿已保留')
  expect(resourceWriteError({response:{status:422,data:{detail:'x'.repeat(501)}}},'关联无效')).toBe('关联无效')
  expect(resourceWriteError(null,'无法保存')).toBe('无法保存')
})
