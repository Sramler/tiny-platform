import test from 'node:test';
import assert from 'node:assert/strict';
import { exportFlowFixtureRuntime } from './export-flow-fixture.mjs';

const digest = 'a'.repeat(64);
const actorId = '42';
const commandId = '01234567-89ab-4cde-8fab-0123456789ab';
const jobId = '10234567-89ab-4cde-8fab-0123456789ab';

function fixtureServer(rowCount) {
  const rows = new Map();
  const firstRowId = '9007199254740900';
  for (let position = 0; position < rowCount; position++) {
    const id = (BigInt(firstRowId) + BigInt(position)).toString();
    rows.set(id, { id, revision: '1', definition: { productCode: `DEMO-${commandId}`, status: 'OK' } });
  }
  const state = {
    reservation: null,
    preparation: null,
    clearCommands: new Map(),
    clearBatchSizes: [],
    generationCommits: 0,
    writes: 0
  };
  const plan = {
    jobId, commandId, productCode: `DEMO-${commandId}`, expectedRows: rowCount,
    firstRowId, lastRowId: (BigInt(firstRowId) + BigInt(rowCount - 1)).toString(),
    inputHash: digest, definitionHash: digest
  };
  const request = async ({ method, url, headers = {}, body }) => {
    const parsed = new URL(url);
    const path = parsed.pathname;
    const params = parsed.searchParams;
    if (method === 'POST') {
      assert.equal(headers['X-CSRF-TOKEN'], 'csrf-test-token');
      state.writes++;
    }
    if (method === 'GET' && path === '/sys/users/current') {
      return { status: 200, body: { id: actorId, activeScopeType: 'PLATFORM', activeScopeId: null } };
    }
    if (method === 'GET' && path === '/csrf') return { status: 200, body: { headerName: 'X-CSRF-TOKEN', token: 'csrf-test-token' } };
    if (method === 'GET' && path === `/demo/export-usage/reserve/generate/${commandId}`) {
      return state.reservation
        ? { status: 200, body: state.reservation }
        : { status: 403, body: { detail: 'Original generation outcome unknown' } };
    }
    if (method === 'POST' && path === '/demo/export-usage/reserve/generate') {
      assert.equal(body.commandId, commandId);
      assert.equal(body.expectedActorId, actorId);
      assert.equal(body.expectedScopeType, 'PLATFORM');
      assert.equal(body.expectedScopeId, null);
      assert.equal(body.input.targetRows, rowCount);
      assert.equal(body.input.clearExisting, false);
      state.reservation = { plan, status: 'RESERVED', expiresAt: body.expiresAt, sourceHash: digest, releaseEpoch: '7', preparation: null };
      return { status: 200, body: state.reservation };
    }
    if (method === 'POST' && path === '/demo/export-usage/prepare/generate') {
      assert.equal(body.input.targetRows, rowCount);
      assert.equal(body.input.clearExisting, false);
      state.preparation = {
        commandId, verb: 'generate', previewId: '11234567-89ab-4cde-8fab-0123456789ab',
        inputHash: digest, sourceHash: digest, releaseEpoch: '7',
        expiresAt: new Date(Date.now() + 5 * 60 * 1000).toISOString(), generationPlan: plan
      };
      state.reservation.preparation = state.preparation;
      return { status: 200, body: state.preparation };
    }
    if (method === 'POST' && path === '/demo/export-usage/commit/generate') {
      assert.equal(body.commandId, commandId);
      assert.equal(body.previewId, state.preparation.previewId);
      state.generationCommits++;
      state.reservation.status = 'SUBMITTED';
      return { status: 202, body: { generation: { jobId, status: 'PENDING' } } };
    }
    if (method === 'GET' && path === `/demo/export-usage/generate/${jobId}`) {
      return { status: 200, body: { jobId, revision: '2', status: 'PUBLISHED', expectedRows: rowCount, stagedRows: rowCount } };
    }
    if (method === 'GET' && path === '/demo/export-usage') {
      const all = [...rows.values()].sort((left, right) => BigInt(left.id) < BigInt(right.id) ? -1 : 1);
      const page = Number(params.get('page'));
      const size = Number(params.get('size'));
      const start = page * size;
      return { status: 200, body: { total: all.length, rows: all.slice(start, start + size) } };
    }
    if (method === 'POST' && path === '/demo/export-usage/prepare/bulk-delete') {
      const targetIds = body.input.targets.map(target => target.id);
      assert.ok(targetIds.length > 0 && targetIds.length <= 64);
      const clear = { commandId: body.commandId, targets: body.input.targets, previewId: `${String(state.clearCommands.size + 2).padStart(8, '0')}-89ab-4cde-8fab-0123456789ab` };
      state.clearCommands.set(body.commandId, clear);
      state.clearBatchSizes.push(targetIds.length);
      return { status: 200, body: { ...clear, verb: 'bulk-delete', inputHash: digest, sourceHash: digest, releaseEpoch: '7' } };
    }
    if (method === 'POST' && path === '/demo/export-usage/commit/bulk-delete') {
      const clear = state.clearCommands.get(body.commandId);
      assert.ok(clear);
      assert.equal(body.previewId, clear.previewId);
      for (const target of clear.targets) rows.delete(target.id);
      return { status: 200, body: { mutation: { commandId: body.commandId, resultRevision: '1', affectedIds: clear.targets.map(target => target.id) } } };
    }
    assert.fail(`Unexpected request ${method} ${path}`);
  };
  return { request, state, rows };
}

test('serialized runtime creates and formally clears exact 100/101-row PLATFORM fixtures in bounded batches', async () => {
  const runtime = Function(`return (${exportFlowFixtureRuntime.toString()})`)();
  for (const rowCount of [100, 101]) {
    const server = fixtureServer(rowCount);
    const args = {
      baseUrl: 'http://127.0.0.1:9000', environmentName: 'tiny-platform dev', allowWrites: true,
      actorId, scopeType: 'PLATFORM', scopeId: null, rowCount, commandId,
      expiresAt: new Date(Date.now() + 10 * 60 * 1000).toISOString(), firstDate: '2026-12-07',
      request: server.request, pause: async () => {}
    };
    const fixture = await runtime('create', args);
    assert.deepEqual([fixture.commandId, fixture.jobId, fixture.productCode, fixture.rowCount],
      [commandId, jobId, `DEMO-${commandId}`, rowCount]);
    assert.equal(server.rows.size, rowCount);
    const replayed = await runtime('create', args);
    assert.equal(replayed.jobId, fixture.jobId);
    assert.equal(server.state.generationCommits, 1);

    const cleaned = await runtime('cleanup', { ...args, fixture });
    assert.equal(cleaned.deletedRows, rowCount);
    assert.equal(cleaned.remainingRows, 0);
    assert.deepEqual(server.state.clearBatchSizes, rowCount === 100 ? [64, 36] : [64, 37]);
    assert.equal(server.rows.size, 0);

    const retried = await runtime('cleanup', { ...args, fixture });
    assert.equal(retried.remainingRows, 0);
    assert.equal(server.rows.size, 0);
  }
});

test('fixture creation refuses non-dev, non-loopback, non-platform and non-threshold inputs before writing', async () => {
  const runtime = Function(`return (${exportFlowFixtureRuntime.toString()})`)();
  const server = fixtureServer(100);
  const args = {
    baseUrl: 'http://127.0.0.1:9000', environmentName: 'tiny-platform dev', allowWrites: true,
    actorId, scopeType: 'PLATFORM', scopeId: null, rowCount: 100, commandId,
    expiresAt: new Date(Date.now() + 10 * 60 * 1000).toISOString(), firstDate: '2026-12-07', request: server.request
  };
  for (const invalid of [
    { environmentName: 'production' },
    { baseUrl: 'https://127.0.0.1:9000' },
    { baseUrl: 'http://example.test:9000' },
    { scopeType: 'TENANT', scopeId: '9' },
    { rowCount: 99 }
  ]) {
    await assert.rejects(runtime('create', { ...args, ...invalid }));
  }
  assert.equal(server.state.writes, 0);
});
