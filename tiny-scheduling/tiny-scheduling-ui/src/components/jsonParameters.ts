export type JsonField = { key: string; type: string; value: string }
export const jsonTypes = ['string', 'number', 'boolean', 'null', 'object', 'array']

/** Validate syntax and duplicate keys without converting numeric literals through JS Number. */
export function inspectJson(source: string, objectOnly = true): JsonField[] {
  const text = source.trim() || '{}'
  JSON.parse(text)
  const tokens = [...text.matchAll(/"(?:\\.|[^"\\])*"|[{}\[\],:]|[^\s{}\[\],:]+/g)]
  let cursor = 0
  const fields: JsonField[] = []
  function value(depth: number): void {
    if (depth > 100) throw new Error('JSON 嵌套不能超过 100 层')
    const token = tokens[cursor++]![0]
    if (token === '{') {
      const keys = new Set<string>()
      while (tokens[cursor]![0] !== '}') {
        const key = JSON.parse(tokens[cursor++]![0]) as string
        if (keys.has(key)) throw new Error(`重复字段：${key}`)
        keys.add(key)
        cursor++ // colon; JSON.parse above already verified syntax
        const start = tokens[cursor]!.index!
        value(depth + 1)
        const last = tokens[cursor - 1]!
        const raw = text.slice(start, last.index! + last[0].length)
        if (depth === 0) {
          const type = raw.startsWith('"') ? 'string' : raw.startsWith('{') ? 'object'
            : raw.startsWith('[') ? 'array' : raw === 'null' ? 'null'
              : ['true', 'false'].includes(raw) ? 'boolean' : 'number'
          fields.push({ key, type, value: type === 'string' ? JSON.parse(raw) : raw })
        }
        if (tokens[cursor]![0] === ',') cursor++
      }
      cursor++
    } else if (token === '[') {
      while (tokens[cursor]![0] !== ']') {
        value(depth + 1)
        if (tokens[cursor]![0] === ',') cursor++
      }
      cursor++
    }
  }
  value(0)
  if (objectOnly && tokens[0]![0] !== '{') throw new Error('任务参数必须是 JSON 对象')
  return fields
}

export function fieldsToJson(fields: JsonField[]): string {
  const source = '{\n' + fields.map(field => {
    const raw = field.type === 'string' ? JSON.stringify(field.value) : field.value.trim()
    if (!jsonTypes.includes(field.type)) throw new Error('不支持的字段类型')
    if (!raw) throw new Error(`字段 ${field.key} 的值不能为空`)
    inspectJson(raw, false)
    const actual = raw.startsWith('"') ? 'string' : raw.startsWith('{') ? 'object'
      : raw.startsWith('[') ? 'array' : raw === 'null' ? 'null'
        : ['true', 'false'].includes(raw) ? 'boolean' : 'number'
    if (actual !== field.type) throw new Error(`字段 ${field.key} 需要 ${field.type} 类型`)
    return `  ${JSON.stringify(field.key)}: ${raw}`
  }).join(',\n') + '\n}'
  inspectJson(source)
  return source
}
