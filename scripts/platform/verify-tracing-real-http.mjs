#!/usr/bin/env node
// Opt-in shared-env smoke: real HTTP -> async audit -> MySQL. No business writes or mock APIs.
// Requires a running dev application and DB_PASSWORD (or E2E_DB_PASSWORD).
// Deletes only the probe's exact request_id audit rows, after saving sanitized evidence to stdout.
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { spawnSync } from 'node:child_process'

const base = process.env.TRACING_BASE_URL || 'http://127.0.0.1:9000'
const expectedServiceName = process.env.TRACING_EXPECTED_SERVICE_NAME || 'tiny-platform'
const password = process.env.DB_PASSWORD || process.env.E2E_DB_PASSWORD
assert.ok(password, 'DB_PASSWORD or E2E_DB_PASSWORD is required')
const hex = (bytes) => randomBytes(bytes).toString('hex')
const parentTrace = hex(16)
const parentSpan = hex(8)
const correlation = hex(16)
const rows = []

function sql(query) {
  const result = spawnSync(process.env.MYSQL_BIN || 'mysql', [
    '--protocol=TCP', '--connect-timeout=5', '-N', '-B',
    '-h', process.env.DB_HOST || process.env.E2E_DB_HOST || '127.0.0.1',
    '-P', process.env.DB_PORT || process.env.E2E_DB_PORT || '3306',
    '-u', process.env.DB_USER || process.env.E2E_DB_USER || 'root',
    '-D', process.env.DB_NAME || process.env.E2E_DB_NAME || 'tiny_web', '-e', query,
  ], { env: { ...process.env, MYSQL_PWD: password }, encoding: 'utf8', timeout: 10_000 })
  assert.equal(result.status, 0, 'MySQL probe failed (check connectivity/schema; credentials not logged)')
  return result.stdout.trim()
}

async function probe(name, path, headers, status) {
  const response = await fetch(new URL(path, base), {
    headers: { Accept: 'application/json', ...headers }, redirect: 'manual',
    signal: AbortSignal.timeout(10_000),
  })
  const row = {
    name, status: response.status, traceId: response.headers.get('x-trace-id'),
    requestId: response.headers.get('x-request-id'), correlationId: response.headers.get('x-correlation-id'),
  }
  assert.match(row.requestId || '', /^[0-9a-f]{32}$/)
  rows.push(row)
  await response.arrayBuffer() // Consume without exposing cookies, CSRF tokens or response bodies.
  assert.equal(row.status, status)
  assert.match(row.traceId || '', /^[0-9a-f]{32}$/)
  return row
}

function requestIds() {
  return rows.map(row => `'${row.requestId}'`).join(',')
}

try {
  const sampled = await probe('w3c-sampled', '/csrf', {
    traceparent: `00-${parentTrace}-${parentSpan}-01`, 'X-Correlation-Id': correlation,
  }, 200)
  assert.equal(sampled.traceId, parentTrace)
  assert.equal(sampled.correlationId, correlation)
  const unsampled = await probe('w3c-unsampled', '/csrf', {
    traceparent: `00-${parentTrace}-${parentSpan}-00`,
  }, 200)
  assert.equal(unsampled.traceId, parentTrace)
  const legacy = await probe('legacy-ignored', `/csrf?trace_id=${parentTrace}`, {
    'X-Trace-Id': parentTrace, 'trace-id': parentTrace, b3: `${parentTrace}-${parentSpan}-1`,
    'X-B3-TraceId': parentTrace, 'X-B3-SpanId': parentSpan, 'X-B3-Sampled': '1',
  }, 200)
  assert.notEqual(legacy.traceId, parentTrace)
  assert.equal(legacy.correlationId, null)
  const invalid = await probe('invalid-w3c', '/csrf', { traceparent: `ff-${parentTrace}-${parentSpan}-01` }, 200)
  assert.notEqual(invalid.traceId, parentTrace)
  assert.notEqual(invalid.traceId, legacy.traceId)
  const denied = await probe('anonymous-denied', '/sys/users/current', {
    traceparent: `00-${parentTrace}-${parentSpan}-01`,
  }, 401)
  assert.equal(denied.traceId, parentTrace)

  let persisted = []
  const deadline = Date.now() + 10_000
  do {
    const output = sql(`SELECT request_id, trace_id, span_id, status, trace_source, service_name FROM http_request_log WHERE request_id IN (${requestIds()})`)
    persisted = output ? output.split('\n').map(line => line.split('\t')) : []
    if (persisted.length === rows.length) break
    await new Promise(resolve => setTimeout(resolve, 200))
  } while (Date.now() < deadline)
  assert.equal(persisted.length, rows.length, 'async audit rows must all reach real MySQL')
  for (const row of rows) {
    const audit = persisted.find(item => item[0] === row.requestId)
    assert.ok(audit)
    assert.equal(audit[1], row.traceId)
    assert.match(audit[2], /^[0-9a-f]{16}$/)
    assert.equal(Number(audit[3]), row.status)
    assert.equal(audit[4], 'micrometer')
    assert.equal(audit[5], expectedServiceName)
    row.serviceName = audit[5]
    row.auditSpanId = audit[2]
  }
  console.log(JSON.stringify({ result: 'PASS', rows }, null, 2))
} finally {
  if (rows.length) {
    // IDs are validated server UUIDs captured only from this run; never clean by time/user/prefix.
    sql(`DELETE FROM http_request_log WHERE request_id IN (${requestIds()})`)
    assert.equal(sql(`SELECT COUNT(*) FROM http_request_log WHERE request_id IN (${requestIds()})`), '0')
    console.log(`Cleaned probe audit rows for ${rows.length} exact request IDs`)
  }
}
