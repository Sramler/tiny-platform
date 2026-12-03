import { describe, it, expect } from 'vitest'
import { branchLabel } from '../../../tiny-scheduling/tiny-scheduling-ui/src/components/chainBranchLabel'

describe('gateway condition labels', () => {
  const gateway = { nodeCode: 'gateway', taskId: null, nodeType: 'GATEWAY' as const, controlConfig: JSON.stringify({
    branches: [
      { target: 'payment', priority: 2, status: 'SUCCESS', path: ['approved'], operator: 'EQ', value: true },
      { target: 'incident', priority: 1, status: 'FAILED' },
    ], defaultTarget: 'review',
  }) }
  it('distinguishes execution status, business result and fallback', () => {
    expect(branchLabel(gateway, 'payment')).toBe('优先级 2：执行成功 且 结果.approved = true')
    expect(branchLabel(gateway, 'incident')).toBe('优先级 1：执行失败')
    expect(branchLabel(gateway, 'review')).toBe('默认分支（其他条件均未命中）')
  })
  it('does not invent conditions for missing, invalid or non-gateway configuration', () => {
    expect(branchLabel(gateway, 'unknown')).toBe('未配置分支条件')
    expect(branchLabel({ ...gateway, controlConfig: 'bad' }, 'payment')).toBe('网关配置无效')
    expect(branchLabel({ ...gateway, nodeType: 'TASK' }, 'payment')).toBeUndefined()
  })
  it('preserves scalar types and nested paths instead of evaluating rules', () => {
    const node = { ...gateway, controlConfig: JSON.stringify({ branches: [{ target: 'a', priority: 3, path: ['review', 'code'], operator: 'NE', value: '0' }] }) }
    expect(branchLabel(node, 'a')).toBe('优先级 3：结果.review.code ≠ "0"')
  })
})
