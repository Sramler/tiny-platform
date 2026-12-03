import { describe, expect, it } from 'vitest'
import { inspectJson, fieldsToJson } from '@tiny-platform/scheduling-ui/components/jsonParameters'

describe('JSON parameter editing', () => {
  it('preserves types, nested JSON and exact numeric literals', () => {
    const source = '{"text":"false","flag":false,"n":9007199254740993123,"nil":null,"list":[1,{"x":2}],"object":{"a":true}}'
    const fields = inspectJson(source)
    expect(fields.map(f => f.type)).toEqual(['string', 'boolean', 'number', 'null', 'array', 'object'])
    const result = fieldsToJson(fields)
    expect(result).toContain('9007199254740993123')
    expect(JSON.parse(result)).toEqual(JSON.parse(source))
  })
  it('rejects duplicate keys including escaped and nested keys', () => {
    for (const source of ['{"a":1,"a":2}', '{"a":1,"\\u0061":2}', '{"x":[{"a":1,"a":2}]}']) {
      expect(() => inspectJson(source)).toThrow('重复字段')
    }
    expect(inspectJson('{"x":{"a":1},"y":{"a":2}}')).toHaveLength(2)
  })
  it('rejects malformed values and non-object task parameters', () => {
    for (const source of ['null', '[]', 'false', '{']) expect(() => inspectJson(source)).toThrow()
    expect(() => fieldsToJson([{ key: 'flag', type: 'boolean', value: '"false"' }])).toThrow('boolean')
    expect(() => fieldsToJson([{ key: 'x', type: 'number', value: '' }])).toThrow()
  })
  it('handles empty parameters and prototype-like keys without mutating objects', () => {
    expect(inspectJson('')).toEqual([])
    const source = fieldsToJson([{ key: '__proto__', type: 'object', value: '{"x":1}' }])
    expect(Object.keys(JSON.parse(source))).toEqual(['__proto__'])
    expect(({} as Record<string, unknown>).x).toBeUndefined()
  })
})
