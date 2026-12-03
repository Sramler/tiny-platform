#!/usr/bin/env node
import { spawnSync } from 'node:child_process'
import { mkdtempSync, openSync, closeSync, fstatSync, readSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../../', import.meta.url))
const collection = join(root, 'postman/exports/9c7a739a.postman_collection.json')
const folder = '用例 · 登录后并发读取工作台接口'
const logPath = process.env.POSTMAN_BACKEND_LOG || join(root, 'logs/tiny-platform.log')
const password = process.env.POSTMAN_DEV_PASSWORD
const dbPassword = process.env.DB_PASSWORD || process.env.E2E_DB_PASSWORD
const readPaths = ['/sys/users/current', '/self/security/status', '/sys/menus/tree']
const expected = [
  'GET /csrf 200', 'POST /auth/login 302', ...readPaths.map(path => `GET ${path} 200`),
  'GET /csrf 200', 'POST /auth/logout 302', 'GET /sys/users/current 401',
]
const trackedPaths = new Set([...readPaths, '/csrf', '/auth/login', '/auth/logout'])
const rounds = 5

function check(condition, message) {
  if (!condition) throw new Error(message)
}

function query(statement) {
  const result = spawnSync(process.env.MYSQL_BIN || 'mysql', [
    '--protocol=TCP', '--connect-timeout=5', '-N', '-B',
    '-h', process.env.DB_HOST || process.env.E2E_DB_HOST || '127.0.0.1',
    '-P', process.env.DB_PORT || process.env.E2E_DB_PORT || '3306',
    '-u', process.env.DB_USER || process.env.E2E_DB_USER || 'root',
    '-D', process.env.DB_NAME || process.env.E2E_DB_NAME || 'tiny_web',
    '-e', `START TRANSACTION READ ONLY; ${statement}; ROLLBACK;`,
  ], { encoding: 'utf8', timeout: 10_000, env: { ...process.env, MYSQL_PWD: dbPassword } })
  check(result.status === 0, 'MySQL 只读查询失败，请检查客户端和 dev 数据库配置')
  return result.stdout.trim()
}

// Treat both log and DATETIME values as local wall-clock values for comparison.
const timestamp = value => Date.parse(value.replace(' ', 'T') + 'Z')

function readWindow(fd, start) {
  const current = statSync(logPath)
  check(current.dev === start.dev && current.ino === start.ino && current.size >= start.size,
    '后端日志在本轮轮转或截断，请重新运行')
  const bytes = Buffer.alloc(current.size - start.size)
  let read = 0
  while (read < bytes.length) {
    const count = readSync(fd, bytes, read, bytes.length - read, start.size + read)
    check(count > 0, '后端日志读取期间截断')
    read += count
  }
  return bytes.toString('utf8')
}

function requestTimeline(log) {
  check(!/uk_user_session_session_id/i.test(log), '后端报告 user_session 会话唯一键冲突')
  const starts = new Map()
  const requests = new Map()
  for (const line of log.split('\n')) {
    const start = line.match(/\[REQUEST_ID\] 生成服务端 requestId: ([a-f0-9]{32})/)
    if (start) starts.set(start[1], timestamp(line.slice(0, 23)))
    const result = line.match(/ - REQ_LOG .*?method=(\S+) path=(\S+) status=(\d+) duration=(\d+)ms user=(\S+) activeTenantId=(\S+).*? requestId=([a-f0-9]{32})/)
    if (!result || !trackedPaths.has(result[2])) continue
    const [, method, path, status, duration, user, tenant, id] = result
    if (!starts.has(id)) continue // A request that began before this round.
    const began = starts.get(id)
    requests.set(id, { key: `${method} ${path} ${status}`, user, tenant, began, ended: began + Number(duration) })
  }
  return [...requests.values()].sort((a, b) => a.began - b.began)
}

async function verifyTimeline(fd, start) {
  let timeline
  for (let attempt = 0; attempt < 50; attempt++) {
    timeline = requestTimeline(readWindow(fd, start))
    if (timeline.length >= expected.length) break
    await delay(100)
  }
  const actual = timeline.map(request => request.key)
  check(actual.length === expected.length && actual.toSorted().join('\n') === expected.toSorted().join('\n'),
    '后端请求数或状态与预期不符，请确认没有其他客户端同时操作 dev 后端')
  const [csrf, login, ...rest] = timeline
  const [reads, logoutCsrf, logout, after] = [rest.slice(0, 3), ...rest.slice(3)]
  const user = reads[0].user
  check(csrf.key === expected[0] && csrf.user === 'null' && login.key === expected[1],
    '本轮没有从匿名 CSRF 开始并登录一次')
  check(/^\d+$/.test(user) && reads.every(read => read.user === user && read.tenant === 'null'),
    '三个 GET 的后端账号或活动租户不一致')
  const lastReadEnd = Math.max(...reads.map(read => read.ended))
  const firstReadEnd = Math.min(...reads.map(read => read.ended))
  const overlap = firstReadEnd - Math.max(...reads.map(read => read.began))
  check(overlap > 0, '后端日志没有观察到三个 GET 共同重叠')
  check(logoutCsrf.key === 'GET /csrf 200' && logoutCsrf.user === user
    && logout.key === 'POST /auth/logout 302' && after.key === 'GET /sys/users/current 401'
    && lastReadEnd <= logout.began && logout.ended <= after.began && after.user === 'null',
  '注销没有在三个 GET 完成后执行，或注销后的请求没有返回匿名 401')
  return { user, login, logout, overlap }
}

function verifyRegistration(before, { user, login, logout }) {
  // Compare against the pre-run high-water mark, then count all rows for the
  // resulting session ID, including any that could predate this run.
  const row = query(`
    SELECT recent.id, recent.status, recent.created_at, recent.ended_at,
           (SELECT COUNT(*) FROM user_session same WHERE same.session_id = recent.session_id)
    FROM user_session recent
    WHERE recent.id > ${before} AND recent.user_id = ${user} AND recent.tenant_id IS NULL
      AND recent.username = 'platform_admin'
  `)
  check(row && !row.includes('\n'), '本轮平台账号新增会话登记数不等于 1')
  const [id, status, createdAt, endedAt, count] = row.split('\t')
  const created = timestamp(createdAt)
  const ended = timestamp(endedAt)
  // The database columns have second precision and may round milliseconds.
  check(count === '1' && status === 'LOGGED_OUT'
    && created >= login.began - 1000 && created <= logout.began + 1000
    && ended >= logout.began - 1000 && ended <= logout.ended + 1000,
  '会话登记数量、注销状态或时间与本轮后端日志不一致')
  return id
}

let scratch
let round = 0
try {
  check(password, '请通过本地进程环境提供 POSTMAN_DEV_PASSWORD')
  const base = new URL(process.env.POSTMAN_DEV_BASE_URL || 'http://localhost:9000')
  check(base.protocol === 'http:' && ['localhost', '127.0.0.1', '[::1]'].includes(base.hostname)
    && base.href === base.origin + '/', '真实回归只接受本机 dev 后端的 HTTP origin')
  scratch = mkdtempSync(join(tmpdir(), 'tiny-postman-workbench-'))
  const environment = join(scratch, 'environment.json')
  writeFileSync(environment, JSON.stringify({
    name: 'tiny-platform dev',
    _postman_variable_scope: 'environment',
    values: Object.entries({ baseUrl: base.origin, username: 'platform_admin', password })
      .map(([key, value]) => ({ key, value, enabled: true })),
  }), { mode: 0o600 })
  const registrations = new Set()
  for (round = 1; round <= rounds; round++) {
    const before = query('SELECT COALESCE(MAX(id), 0) FROM user_session')
    check(/^\d+$/.test(before), '无法读取会话登记基线')
    const fd = openSync(logPath, 'r')
    try {
      const start = fstatSync(fd)
      const jar = join(scratch, `round-${round}.cookies.json`)
      writeFileSync(jar, JSON.stringify({ version: 'tough-cookie@4.1.4', storeType: 'MemoryCookieStore', cookies: [] }),
        { mode: 0o600 })
      const result = spawnSync('postman', [
        'collection', 'run', collection, '-e', environment, '-i', folder, '-n', '1',
        '--cookie-jar', jar, '--ignore-redirects', '--no-report-events', '--timeout', '30000',
      ], { encoding: 'utf8', timeout: 45_000 })
      check(result.status === 0, 'Postman CLI 运行失败（请检查 CLI 登录环境、dev 凭据和服务）')
      check(/\|\s*assertions\s*\|\s*8\s*\|\s*0\s*\|/.test(result.stdout),
        '原并发用例未通过全部 8 条 Postman 断言')
      const evidence = await verifyTimeline(fd, start)
      const registration = verifyRegistration(before, evidence)
      requestTimeline(readWindow(fd, start)) // Also check errors flushed during the DB query.
      check(!registrations.has(registration), '不同轮次命中了同一会话登记')
      registrations.add(registration)
      console.log(`第 ${round}/${rounds} 轮通过｜8/8 断言｜登录 1 次｜3×200 共同重叠 ${evidence.overlap} ms｜注销后 401｜唯一键冲突 0｜会话登记 1 条`)
    } finally {
      closeSync(fd)
    }
  }
} catch (error) {
  const stage = round ? `第 ${round} 轮` : '运行前检查'
  console.error(`${stage}失败：${error.message}`)
  process.exitCode = 1
} finally {
  if (scratch) rmSync(scratch, { recursive: true, force: true })
}
