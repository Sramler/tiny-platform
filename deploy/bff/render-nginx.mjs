import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

export function render(env) {
  const required = (name, pattern) => {
    const value = env[`BFF_${name}`]
    if (!value || !pattern.test(value)) throw new Error(`Invalid or missing BFF_${name}`)
    return value
  }
  const port = (name) => {
    const value = required(name, /^\d+$/)
    if (Number(value) < 1 || Number(value) > 65535) throw new Error(`Invalid BFF_${name}`)
    return value
  }
  const path = (name) => required(name, /^\/[A-Za-z0-9_./ -]+$/)
  const values = {
    SERVER_NAME: required('SERVER_NAME', /^[a-z0-9]+(?:[.-][a-z0-9]+)*$/),
    HTTP_PORT: port('HTTP_PORT'), HTTPS_PORT: port('HTTPS_PORT'),
    NODE_A: required('NODE_A', /^[a-zA-Z0-9.-]+:\d{1,5}$/),
    NODE_B: required('NODE_B', /^[a-zA-Z0-9.-]+:\d{1,5}$/),
    TLS_CERT: path('TLS_CERT'), TLS_KEY: path('TLS_KEY'), WEB_ROOT: path('WEB_ROOT'),
  }
  if (values.HTTP_PORT === values.HTTPS_PORT) throw new Error('Gateway ports must differ')
  return readFileSync(new URL('./nginx.conf.template', import.meta.url), 'utf8')
    .replace(/__([A-Z_]+)__/g, (_, name) => values[name] ?? (() => { throw new Error(`Unknown ${name}`) })())
}
if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  if (!process.argv[2]) throw new Error('Usage: node deploy/bff/render-nginx.mjs OUTPUT')
  const output = resolve(process.argv[2])
  const config = render(process.env)
  mkdirSync(dirname(output), { recursive: true })
  writeFileSync(output, config, { mode: 0o600 })
  console.log(`Rendered ${output}; validate with nginx -t before deployment`)
}
