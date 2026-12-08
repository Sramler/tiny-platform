import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import https from 'node:https'
import { mkdtempSync, writeFileSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { spawn, spawnSync } from 'node:child_process'
import { once } from 'node:events'
import { runInNewContext } from 'node:vm'
import { render } from './render-nginx.mjs'

async function listen(server) {
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  return server.address().port
}
async function freePort() {
  const server = createServer()
  const port = await listen(server)
  await new Promise(resolve => server.close(resolve))
  return port
}
test('renderer rejects configuration injection', () => {
  assert.throws(() => render({ BFF_SERVER_NAME: 'localhost; include attacker;' }), /SERVER_NAME/)
})
test('SPA preboot works without allowing inline scripts in CSP', () => {
  const html = readFileSync(new URL('../../tiny-platform-ui/index.html', import.meta.url), 'utf8')
  for (const script of html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)) {
    assert.match(script[1], /\bsrc=/, 'all entry scripts must be external same-origin assets')
    assert.equal(script[2].trim(), '')
  }
  const code = readFileSync(new URL('../../tiny-platform-ui/public/preboot.js', import.meta.url), 'utf8')
  const element = { textContent: '', className: '' }
  const retry = { hidden: true, addEventListener() {} }
  let callback
  const window = {
    __TINY_APP_MOUNTED__: false,
    addEventListener() {},
    setTimeout(fn, ms) { assert.equal(ms, 15000); callback = fn },
  }
  runInNewContext(code, { window, document: { getElementById: (id) => ({ 'app-preboot-text': element, 'app-preboot-retry': retry })[id] } })
  callback()
  assert.match(element.className, /--slow/)
  assert.equal(retry.hidden, false)
  element.textContent = 'mounted'; window.__TINY_APP_MOUNTED__ = true
  callback()
  assert.equal(element.textContent, 'mounted')
})
test('real Nginx TLS/routing/headers/rate-limit contract (stub upstreams, NOT application E2E)', async () => {
  const directory = mkdtempSync(join(tmpdir(), 'tiny-bff-gateway-'))
  let nginx
  const nodes = ['A', 'B'].map(node => createServer((req, res) => {
    res.setHeader('Content-Type', 'application/json')
    res.setHeader('Cache-Control', 'public, max-age=3600')
    res.end(JSON.stringify({ node, path: req.url, method: req.method, headers: req.headers }))
  }))
  try {
    const [a, b, httpPort, tlsPort] = await Promise.all([listen(nodes[0]), listen(nodes[1]), freePort(), freePort()])
    const cert = join(directory, 'cert.pem'), key = join(directory, 'key.pem')
    const generated = spawnSync('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1',
      '-subj', '/CN=localhost', '-addext', 'subjectAltName=DNS:localhost', '-keyout', key, '-out', cert])
    assert.equal(generated.status, 0, 'openssl must generate a local test-only TLS certificate')
    writeFileSync(join(directory, 'index.html'), '<!doctype html><title>tiny-spa-contract</title>')
    writeFileSync(join(directory, 'nginx.conf'), render({
      BFF_SERVER_NAME: 'localhost', BFF_HTTP_PORT: String(httpPort), BFF_HTTPS_PORT: String(tlsPort),
      BFF_NODE_A: `127.0.0.1:${a}`, BFF_NODE_B: `127.0.0.1:${b}`,
      BFF_TLS_CERT: cert, BFF_TLS_KEY: key, BFF_WEB_ROOT: directory,
    }))
    const binary = process.env.NGINX_BIN || 'nginx'
    const checked = spawnSync(binary, ['-p', directory + '/', '-c', join(directory, 'nginx.conf'), '-t'])
    assert.equal(checked.status, 0, checked.stderr?.toString() || 'nginx unavailable')
    nginx = spawn(binary, ['-p', directory + '/', '-c', join(directory, 'nginx.conf'), '-g', 'daemon off;'], { stdio: 'ignore' })
    const request = (path, method = 'GET', headers = {}) => new Promise((resolve, reject) => {
      const req = https.request({ hostname: '127.0.0.1', servername: 'localhost', port: tlsPort,
        ca: readFileSync(cert), path, method, headers: { Host: 'localhost', ...headers } }, res => {
        let body = ''
        res.on('data', chunk => body += chunk)
        res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, body }))
      })
      req.on('error', reject); req.end()
    })
    let ready = false
    for (let i = 0; i < 50; i++) {
      try { await request('/csrf'); ready = true; break } catch { await new Promise(r => setTimeout(r, 100)) }
    }
    assert.ok(ready, 'Nginx must become ready')
    for (const path of [
      '/login', '/platform/roles', '/scheduling/dag/detail', '/process/task', '/export/task', '/self/security/totp-verify',
      '/platform/scheduling/dag', '/platform/scheduling/chain', '/platform/scheduling/chain/detail?id=7',
      '/platform/scheduling/chain/history', '/platform/scheduling/logs?taskId=7', '/platform/scheduling/cluster',
    ]) {
      assert.match((await request(path, 'GET', { Accept: 'text/html', 'Sec-Fetch-Dest': 'document' })).body, /tiny-spa-contract/, path)
      assert.equal(JSON.parse((await request(path, 'GET', { Accept: 'text/html', 'Sec-Fetch-Dest': 'empty' })).body).path, path)
      assert.equal(JSON.parse((await request(path, 'POST', { Accept: 'text/html' })).body).method, 'POST')
      const head = await request(path, 'HEAD', { Accept: 'text/html', 'Sec-Fetch-Dest': 'document' })
      assert.equal(head.status, 200)
      assert.match(head.headers['content-type'], /text\/html/)
      assert.equal(head.body, '')
    }
    const clusterApi = await request('/platform/scheduling/cluster', 'GET', { Accept: 'application/json' })
    assert.equal(JSON.parse(clusterApi.body).path, '/platform/scheduling/cluster')
    for (const path of ['/sys/users/current', '/platform/users/123', '/export/task/123/download', '/oauth2/token', '/.well-known/openid-configuration']) {
      const response = await request(path, 'GET', { Accept: 'text/html', 'Sec-Fetch-Dest': 'document' })
      assert.equal(JSON.parse(response.body).path, path, 'real API/download must not fall back to SPA')
      assert.equal(response.headers['cache-control'], 'no-store')
      assert.match(response.headers['strict-transport-security'], /max-age=31536000/)
      assert.match(response.headers['content-security-policy'], /frame-ancestors 'none'/)
    }
    const spoof = JSON.parse((await request('/csrf', 'GET', {
      'X-Forwarded-For': '198.51.100.5', 'X-Forwarded-Proto': 'http', 'X-Forwarded-Host': 'evil.invalid',
      Forwarded: 'for=198.51.100.5;proto=http;host=evil.invalid',
    })).body).headers
    assert.equal(spoof['x-forwarded-for'], '127.0.0.1')
    assert.equal(spoof['x-forwarded-proto'], 'https')
    assert.equal(spoof['x-forwarded-host'], 'localhost')
    assert.equal(spoof.forwarded, undefined)
    assert.equal((await request('/csrf', 'GET', { Host: 'evil.invalid' })).status, 421)
    assert.equal((await request('/api/sys/users/current')).status, 404)
    const attempts = await Promise.all(Array.from({ length: 20 }, () => request('/login', 'POST')))
    assert.ok(attempts.some(r => r.status === 200), 'some requests must reach application nodes')
    assert.ok(attempts.some(r => r.status === 429), 'shared gateway auth limiter must reject bursts')
    assert.equal((await request('/csrf')).status, 200, 'safe bootstrap must not consume auth rate quota')
    for (const response of attempts.filter(r => r.status === 429)) {
      assert.equal(response.headers['cache-control'], 'no-store')
      assert.ok(response.headers['strict-transport-security'])
    }
    const seen = new Set()
    for (let i = 0; i < 12; i++) seen.add(JSON.parse((await request('/csrf')).body).node)
    assert.deepEqual([...seen].sort(), ['A', 'B'])
  } finally {
    if (nginx && nginx.exitCode === null) { nginx.kill('SIGTERM'); await once(nginx, 'exit') }
    await Promise.all(nodes.map(server => new Promise(resolve => server.close(resolve))))
    rmSync(directory, { recursive: true, force: true })
  }
})
