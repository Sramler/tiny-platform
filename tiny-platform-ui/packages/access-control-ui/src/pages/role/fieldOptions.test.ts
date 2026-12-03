import { describe, it, expect } from 'vitest'
import { fieldOptions } from './fieldOptions'
describe('field presentation', () => {
  it('uses configured labels without changing authorization keys or adding fields', () => {
    expect(fieldOptions({ readableFields: ['apiKey', 'productCode'], fieldLabels: { apiKey: 'API密钥', productCode: '产品编码', secret: '不可加入' } }, 'readableFields'))
      .toEqual([{ value: 'apiKey', label: 'API密钥' }, { value: 'productCode', label: '产品编码' }])
  })
  it('falls back to stable key and keeps read and write capabilities separate', () => {
    expect(fieldOptions({ readableFields: ['name'], writableFields: ['amount'], fieldLabels: { name: '名称' } }, 'writableFields'))
      .toEqual([{ value: 'amount', label: 'amount' }])
    expect(fieldOptions({}, 'readableFields')).toEqual([])
  })
})
