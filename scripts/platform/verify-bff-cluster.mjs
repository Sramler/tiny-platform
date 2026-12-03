// Local/CI destructive scenarios use an OWNED disposable database, never the developer database.
import { spawn, spawnSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { existsSync, mkdirSync, openSync, closeSync, writeFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { createServer } from 'node:net'
import { once } from 'node:events'

const root = fileURLToPath(new URL('../../', import.meta.url))
const webapp = resolve(root, 'tiny-platform-ui')
if (process.env.E2E_IGNORE_LOCAL_ENV !== 'true' && existsSync(resolve(webapp, '.env.e2e.local'))) {
  process.loadEnvFile(resolve(webapp, '.env.e2e.local'))
}
const store = process.argv[2]
if (!['jdbc', 'redis'].includes(store)) throw new Error('Usage: node scripts/platform/verify-bff-cluster.mjs jdbc|redis')
for (const key of ['E2E_DB_PASSWORD', 'E2E_USERNAME', 'E2E_PASSWORD', 'E2E_TOTP_SECRET']) {
  if (!process.env[key] || process.env[key].startsWith('<')) throw new Error(`Missing ${key}`)
}
const host = process.env.E2E_DB_HOST || '127.0.0.1'
if (!['127.0.0.1', 'localhost'].includes(host)) throw new Error('Disposable cluster gate only supports a local test MySQL')
const suffix = randomBytes(5).toString('hex')
const database = `e2e_bff_${suffix}`
const namespace = `tiny-platform:e2e-bff:${suffix}`
const output = resolve(root, `tiny-platform-boot/target/bff-cluster-${store}-${suffix}`)
mkdirSync(output, { recursive: true, mode: 0o700 })
const env = { ...process.env, E2E_DB_NAME: database, E2E_MYSQL_DATABASE: database,
  // Explicit fresh-Liquibase fixture choice, NOT an implicit default for a shared/production DB.
  E2E_PLATFORM_TENANT_CODE: 'default', E2E_TENANT_CODE: 'default',
  E2E_USERNAME_B: '', E2E_USERNAME_READONLY: '', E2E_USERNAME_BIND: '',
  E2E_PLATFORM_USERNAME: process.env.E2E_PLATFORM_USERNAME || 'e2e_bff_platform',
  E2E_PLATFORM_PASSWORD: process.env.E2E_PLATFORM_PASSWORD || process.env.E2E_PASSWORD,
  E2E_PLATFORM_TOTP_SECRET: process.env.E2E_PLATFORM_TOTP_SECRET || process.env.E2E_TOTP_SECRET,
  E2E_IGNORE_LOCAL_ENV: 'true', SPRING_PROFILES_ACTIVE: 'e2e',
  TINY_SESSION_STORE_TYPE: store, TINY_SESSION_NAMESPACE: namespace,
  SERVER_SERVLET_SESSION_TIMEOUT: '45s',
  TINY_SCHEDULING_WORKLOAD_PRINCIPAL: 'scheduling-worker',
  SPRING_QUARTZ_AUTO_STARTUP: 'false', CAMUNDA_BPM_ENABLED: 'false',
  HTTP_REQUEST_LOG_INCLUDE_REQUEST_BODY: 'false', HTTP_REQUEST_LOG_INCLUDE_RESPONSE_BODY: 'false',
}
const mysqlArgs = ['-h', host, '-P', process.env.E2E_DB_PORT || '3306', '-u', process.env.E2E_DB_USER || 'root', '-N', '-s']
const mysql = sql => {
  const result = spawnSync(process.env.MYSQL_BIN || 'mysql', [...mysqlArgs, '-e', sql], {
    env: { ...env, MYSQL_PWD: env.E2E_DB_PASSWORD }, encoding: 'utf8',
  })
  if (result.status !== 0) throw new Error(`MySQL operation failed (${result.status}); inspect local environment`)
  return result.stdout.trim()
}
async function run(command, args, cwd, childEnv = env) {
  const child = spawn(command, args, { cwd, env: childEnv, stdio: 'inherit' })
  const [code] = await once(child, 'exit')
  if (code !== 0) throw new Error(`${command} failed (${code})`)
}
async function port() {
  const server = createServer().listen(0, '127.0.0.1')
  await once(server, 'listening')
  const value = server.address().port
  await new Promise(resolve => server.close(resolve))
  return value
}
const owned = []
function start(command, args, log, cwd, extra = {}) {
  const fd = openSync(resolve(output, log), 'w', 0o600)
  const child = spawn(command, args, { cwd, env: { ...env, ...extra }, stdio: ['ignore', fd, fd] })
  closeSync(fd); owned.push(child)
  return child
}
async function ready(url, child) {
  for (let i = 0; i < 180; i++) {
    if (child.exitCode !== null) throw new Error(`Owned service exited; logs: ${output}`)
    try { if ((await fetch(url, { signal: AbortSignal.timeout(1000) })).ok) return } catch {}
    await new Promise(resolve => setTimeout(resolve, 1000))
  }
  throw new Error(`Readiness timeout: ${url}; logs: ${output}`)
}
let created = false, failed = false, redisReady = false, redisChild
const redisArgs = () => ['-h', env.SPRING_DATA_REDIS_HOST || '127.0.0.1', '-p', env.SPRING_DATA_REDIS_PORT || '6379', '-n', env.SPRING_DATA_REDIS_DATABASE || '0']
const redisCommand = args => {
  const childEnv = { ...env }
  // An empty REDISCLI_AUTH still sends AUTH; unauthenticated test servers reject SCAN in that case.
  delete childEnv.REDISCLI_AUTH
  if (env.SPRING_DATA_REDIS_PASSWORD) childEnv.REDISCLI_AUTH = env.SPRING_DATA_REDIS_PASSWORD
  return spawnSync('redis-cli', [...redisArgs(), ...args], { env: childEnv, encoding: 'utf8', timeout: 5000 })
}
try {
  if (store === 'redis') {
    if (process.env.BFF_START_REDIS === '1') {
      Object.assign(env, { SPRING_DATA_REDIS_HOST: '127.0.0.1', SPRING_DATA_REDIS_PORT: String(await port()),
        SPRING_DATA_REDIS_DATABASE: '0', SPRING_DATA_REDIS_PASSWORD: '' })
      redisChild = start('redis-server', ['--bind', '127.0.0.1', '--port', env.SPRING_DATA_REDIS_PORT,
        '--save', '', '--appendonly', 'no'], 'redis.log', output)
      for (let i = 0; i < 50; i++) {
        if (redisCommand(['PING']).stdout?.trim() === 'PONG') break
        await new Promise(resolve => setTimeout(resolve, 100))
      }
    }
    const ping = redisCommand(['PING'])
    if (ping.status !== 0 || ping.stdout.trim() !== 'PONG') throw new Error('Redis prerequisite unavailable; start test Redis or use BFF_START_REDIS=1')
    redisReady = true
  }
  mysql(`CREATE DATABASE ${database} CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci`)
  created = true
  console.log(`[bff-cluster] ${store}: owned DB ${database}; logs ${output}`)
  await run('mvn', ['-q', '-pl', 'tiny-platform-boot', '-am', '-DskipTests', 'package'], root)
  const jar = resolve(root, 'tiny-platform-boot/target/tiny-platform-boot-1.0.0.jar')
  const [a, b, frontend] = await Promise.all([port(), port(), port()])
  Object.assign(env, { E2E_BACKEND_PORT: String(a), E2E_BACKEND_BASE_URL: `http://localhost:${a}`,
    E2E_FRONTEND_PORT: String(frontend), E2E_FRONTEND_BASE_URL: `http://localhost:${frontend}`,
    BFF_NODE_A_URL: `http://localhost:${a}`, BFF_NODE_B_URL: `http://localhost:${b}` })
  for (const node of ['a', 'b']) {
    mkdirSync(resolve(output, `scratch-${node}`), { mode: 0o700 })
  }
  const nodeA = start('java', ['-Xmx768m', '-jar', jar], 'node-a.log', root, {
    TINY_EXPORT_NATIVE_STAGING_DIRECTORY: resolve(output, 'staging-a'),
    TINY_EXPORT_NATIVE_SCRATCH_DIRECTORY: resolve(output, 'scratch-a'),
  })
  await ready(`${env.BFF_NODE_A_URL}/csrf`, nodeA)
  const nodeB = start('java', ['-Xmx768m', '-jar', jar], 'node-b.log', root, {
    E2E_BACKEND_PORT: String(b),
    TINY_EXPORT_NATIVE_STAGING_DIRECTORY: resolve(output, 'staging-b'),
    TINY_EXPORT_NATIVE_SCRATCH_DIRECTORY: resolve(output, 'scratch-b'),
  })
  await ready(`${env.BFF_NODE_B_URL}/csrf`, nodeB)
  env.BFF_OWNED_NODE_A_PID = String(nodeA.pid)
  // Seed only this run's disposable DB through the established credential/bootstrap writer.
  for (const tenant of new Set([env.E2E_PLATFORM_TENANT_CODE, env.E2E_TENANT_CODE])) {
    const seeded = spawnSync('bash', ['scripts/platform/e2e/ensure-scheduling-e2e-auth.sh'], {
      cwd: root, env: { ...env, E2E_TENANT_CODE: tenant }, encoding: 'utf8', maxBuffer: 10 * 1024 * 1024,
    })
    writeFileSync(resolve(output, `seed-${tenant}.log`), seeded.stdout + seeded.stderr, { mode: 0o600 })
    if (seeded.status !== 0 || /异常错误|Exception|Error:/.test(seeded.stdout + seeded.stderr)) {
      throw new Error(`Seed failed for ${tenant}; inspect ${output}`)
    }
  }
  const vite = start(process.execPath, [resolve(webapp, 'node_modules/vite/bin/vite.js'), '--host', 'localhost', '--port', String(frontend), '--strictPort'],
    'frontend.log', webapp, { VITE_DEV_BACKEND_TARGET: env.BFF_NODE_A_URL })
  await ready(`${env.E2E_FRONTEND_BASE_URL}/login`, vite)
  await run('npx', ['playwright', 'test', '--config', 'playwright.cluster.config.ts', '--reporter=line'], webapp)
} catch (error) {
  failed = true
  console.error(error.message)
} finally {
  for (const child of owned.reverse()) {
    if (child === redisChild) continue // keep owned Redis alive until namespace residual checks finish
    if (child.exitCode === null && child.signalCode === null) {
      child.kill('SIGTERM')
      const timer = setTimeout(() => child.kill('SIGKILL'), 10000)
      await once(child, 'exit'); clearTimeout(timer)
    }
  }
  if (redisReady) {
    const scan = redisCommand(['--scan', '--pattern', `${namespace}:*`])
    if (scan.status !== 0) { failed = true; console.error('Redis cleanup scan failed') }
    else {
      const keys = scan.stdout.trim().split('\n').filter(Boolean)
      if (keys.some(key => !key.startsWith(namespace + ':'))) {
        failed = true; console.error('Unsafe Redis cleanup key; refusing deletion')
      } else {
        if (keys.length && redisCommand(['UNLINK', ...keys]).status !== 0) failed = true
        const remaining = redisCommand(['--scan', '--pattern', `${namespace}:*`])
        if (remaining.status !== 0 || remaining.stdout.trim()) { failed = true; console.error('Redis namespace residual verification failed') }
        else console.log(`[bff-cluster] reclaimed ${keys.length} keys; owned namespace verified empty`)
      }
    }
  }
  if (created) {
    mysql(`DROP DATABASE ${database}`)
    if (mysql(`SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='${database}'`) !== '0') failed = true
    console.log(`[bff-cluster] owned DB removed: ${database}`)
  }
  if (redisChild && redisChild.exitCode === null && redisChild.signalCode === null) {
    redisChild.kill('SIGTERM')
    await once(redisChild, 'exit')
  }
}
writeFileSync(resolve(output, 'result.json'), JSON.stringify({ store, database, status: failed ? 'failed' : 'passed',
  cleanupIncluded: true, head: spawnSync('git', ['rev-parse', 'HEAD'], { cwd: root, encoding: 'utf8' }).stdout.trim(),
  workingTreeDirty: Boolean(spawnSync('git', ['status', '--porcelain'], { cwd: root, encoding: 'utf8' }).stdout.trim()),
}, null, 2), { mode: 0o600 })
process.exitCode = failed ? 1 : 0
