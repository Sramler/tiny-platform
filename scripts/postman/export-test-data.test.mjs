import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash, randomUUID, webcrypto } from 'node:crypto';
import { createRequire } from 'node:module';
import test from 'node:test';
import { runInNewContext } from 'node:vm';
import { exportTestDataScenarios } from './export-test-data.mjs';
import { verifyExportWorkbook } from './export-test-data-xlsx.mjs';

const { expect } = createRequire(new URL('../../tiny-platform-ui/package.json', import.meta.url))('chai');
const actor = '1481';
const previewId = '3af22686-a2ab-4254-9fd0-d10c09efb420';
const taskId = '65a277b2-807a-4bfc-a5f6-ae4eb621f35f';
const origin = 'http://localhost:9000';
const future = new Date(Date.now() + 600_000).toISOString();
// Build a compressed, single-sheet OOXML sample without a checked-in binary.
const books = new Map();
function workbook(data, changes = {}) {
  const args = [String(changes.count ?? data.expectedRows), changes.product ?? data.productCode ?? 'PRODUCT',
    data.status ?? 'UNBILLED', changes.duplicate ? 'duplicate' : 'unique', String(changes.changedProductAtId ?? 0),
    data.documentStatus ? (changes.documentLabel ?? '已审核') : ''];
  const key = JSON.stringify(args);
  if (!books.has(key)) {
    const bytes = execFileSync('python3', ['-c', `
import io, sys, zipfile
from xml.sax.saxutils import escape
count, product, status, kind, changed_id, document_label = sys.argv[1:]
sheet = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main'
rel = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
registry = 'http://schemas.openxmlformats.org/package/2006/relationships'
output = io.BytesIO()
with zipfile.ZipFile(output, 'w', zipfile.ZIP_DEFLATED) as book:
    book.writestr('[Content_Types].xml', '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>')
    book.writestr('_rels/.rels', f'<Relationships xmlns="{registry}"><Relationship Id="rId1" Type="{rel}/officeDocument" Target="xl/workbook.xml"/></Relationships>')
    book.writestr('xl/workbook.xml', f'<workbook xmlns="{sheet}" xmlns:r="{rel}"><sheets><sheet name="导出测试数据" sheetId="1" r:id="rId1"/></sheets></workbook>')
    book.writestr('xl/_rels/workbook.xml.rels', f'<Relationships xmlns="{registry}"><Relationship Id="rId1" Type="{rel}/worksheet" Target="worksheets/sheet1.xml"/></Relationships>')
    with book.open('xl/worksheets/sheet1.xml', 'w') as out:
        out.write(f'<worksheet xmlns="{sheet}"><sheetData>'.encode())
        for i in range(int(count) + 1):
            values = ('ID', '产品编码', '状态') if i == 0 else (str(1 if kind == 'duplicate' else i), 'changed' if i == int(changed_id) else product, status)
            if document_label: values += ('单据状态' if i == 0 else document_label,)
            cells = ''.join(f'<c r="{col}{i+1}" t="inlineStr"><is><t>{escape(value)}</t></is></c>' for col, value in zip('ABCD', values))
            out.write(f'<row r="{i+1}">{cells}</row>'.encode())
        out.write(b'</sheetData></worksheet>')
sys.stdout.buffer.write(output.getvalue())
`, ...args], { maxBuffer: 8 * 1024 * 1024 });
    books.set(key, bytes);
  }
  return books.get(key);
}

const steps = exportTestDataScenarios[0].steps.map(step => {
  const item = { event: [], request: { url: {}, body: { urlencoded: [] } } };
  step.configure(item);
  return { key: step.key, id: randomUUID(), label: step.label, events: item.event };
});

function response(code, json, headers = {}, stream) {
  return {
    code, json: () => json, headers: { get: key => headers[key] }, stream,
    to: { have: { status: expected => assert.equal(code, expected) } },
  };
}

function download(stream) {
  return response(200, null, {
    'Content-Type': 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    'Content-Disposition': 'attachment; filename="demo_export_usage.xlsx"',
    'Content-Length': String(stream.length),
  }, stream);
}

// Drive the same pre-request and response scripts that the generator embeds in the collection.
// Session middleware is exercised by the real CLI. These responses make branch/error cases deterministic.
async function simulate(data, changes = {}) {
  const vars = changes.variables ?? new Map();
  vars.set('baseUrl', origin);
  vars.set('allowWrites', 'true');
  const requests = [], failures = [];
  let polls = 0;
  function task(status, processed, id = taskId) {
    return { id, taskId: id, recordedRequester: actor, tenantId: null, sheetCount: 1, status,
      processedRows: String(processed), ...(['PUBLISHED', 'DELIVERED'].includes(status)
        ? { totalRows: String(data.expectedRows), progress: 100 } : {}) };
  }
  function reply(r) {
    switch (r.step.key) {
      case 'POST /login': return response(302, null, { Location: '/' });
      case 'GET /sys/users/current': return response(200, { id: actor, activeScopeType: 'PLATFORM' });
      case 'GET /demo/export-usage': {
        const n = Math.min(10, Math.max(0, data.expectedRows - (data.page ?? 0) * 10));
        return response(200, { total: data.expectedRows, rows: Array.from({ length: n }, (_, i) => ({
          id: String(data.expectedRows - (data.page ?? 0) * 10 - i),
          documentStatus: data.documentStatus,
          definition: { productCode: data.productCode ?? 'PRODUCT', status: data.status ?? 'UNBILLED' },
        })) });
      }
      case 'POST /export/prepare/async': {
        if (r.body.delivery === 'MANUAL') return response(changes.invalidStatus ?? 400, {});
        return response(200, { commandId: r.body.commandId, previewId, mode: changes.mode ?? data.expectedMode,
          releaseEpoch: '3', inputHash: 'a'.repeat(64), sourceHash: 'b'.repeat(64), expiresAt: future });
      }
      case 'POST /export/sync': return download(changes.stream ?? workbook(data, changes));
      case 'POST /export/async': return response(202, {
        taskId, status: 'PENDING', subjectId: actor, scopeType: 'PLATFORM', authorityUntil: future,
      }, { Location: '/platform/export/tasks/' + taskId });
      case 'GET /platform/export/tasks':
        if (requests.some(({ step }) => step.key === 'POST /auth/logout')) return response(401);
        if (changes.listStatus) return response(changes.listStatus, { status: changes.listStatus });
        return response(200, [task('PENDING', 0, previewId), task('RUNNING', polls)]);
      case 'GET /platform/export/tasks/{taskId}':
        if (requests.some(({ step }) => step.key.endsWith('/download'))) return response(200, task('DELIVERED', data.expectedRows));
        ++polls;
        return response(200, polls === 1 ? task('RUNNING', 1, changes.detailTaskId)
          : task('PUBLISHED', data.expectedRows));
      case 'GET /export/task/{taskId}/download': return download(workbook(data));
      case 'POST /auth/logout': return response(302, null, { Location: '/login?logout' });
      default: throw new Error('Unexpected request ' + r.step.key);
    }
  }

  for (let i = 0, visits = 0; i < steps.length; ++i) {
    assert.ok(++visits <= 40, 'Collection must end within the simulated publication window');
    const step = steps[i], r = { step, url: origin + step.key.split(' ')[1] };
    let skipped = false, next;
    const pending = [];
    const pm = {
      expect, iterationData: { get: key => data[key], has: key => Object.hasOwn(data, key) },
      info: { requestId: step.id }, variables: {
        get: key => vars.get(key), set: (key, value) => vars.set(key, value), unset: key => vars.delete(key),
        replaceIn: value => value.replace(/\{\{([^}]+)\}\}/g, (_, key) => key === '$guid' ? randomUUID() : vars.get(key)),
      },
      request: { url: { update: url => { r.url = url; } }, body: { update: ({ raw }) => { r.body = JSON.parse(raw); } } },
      execution: { skipRequest: () => { skipped = true; }, setNextRequest: id => { next = id; } },
      test(label, check) {
        const done = error => { if (error) failures.push({ label, message: error.message }); };
        if (check.length) pending.push(new Promise(resolve => check(error => { done(error); resolve(); })));
        else try { check(); } catch (error) { done(error); }
      },
    };
    const run = async event => {
      for (const e of step.events.filter(e => e.listen === event)) {
        runInNewContext(e.script.exec.join('\n'), {
          pm, ReadableStream, DecompressionStream, TextDecoder, setInterval, clearInterval, setTimeout: fn => fn(),
        }, { timeout: 1000 });
      }
      await Promise.all(pending);
    };
    await run('prerequest');
    if (skipped) continue;
    requests.push(r);
    pm.response = reply(r);
    await run('test');
    if (next === null) break;
    if (next !== undefined) {
      const target = steps.findIndex(step => step.id === next);
      assert.notEqual(target, -1, 'Polling must target a request in this folder');
      i = target - 1;
    }
  }
  return { requests, failures };
}

const safe = { productCode: 'A +中', status: 'UNBILLED', expectedRows: 1, expectedMode: 'SYNC' };
for (const [index, rows, mode, filters] of [[1,100000,'SYNC',{status:'OK'}], [2,100001,'ASYNC',{}]]) {
  test('guide initializes ' + rows + ' rows with private dev settings and no iteration file', () => {
    const item = {request:{body:{urlencoded:[]}}};
    exportTestDataScenarios[index].steps[0].configure(item);
    const pre = item.event[0].script.exec.join('\n');
    for (const [name, url, allowed] of [
      ['tiny-platform dev',origin,true], ['tiny-platform dev','https://example.org',false],
      ['another environment',origin,false],
    ]) {
      const vars = new Map([['allowWrites','false']]);
      const failures = [];
      let skipped = false;
      const pm = {environment:{name}, variables:{get:key=>vars.get(key), set:(key,value)=>vars.set(key,value),
        replaceIn:()=>url}, execution:{skipRequest:()=>{ skipped = true; }}, expect,
        test(label, check) { try { check(); } catch { failures.push(label); } }};
      runInNewContext(pre, {pm});
      assert.equal(vars.get('allowWrites'), 'false');
      assert.equal(skipped, !allowed);
      assert.equal(failures.length, allowed ? 0 : 1);
      const state = JSON.parse(vars.get('tinyExportTestDataRun'));
      if (allowed) {
        assert.deepEqual([state.page,state.expectedRows,state.mode,state.filters,state.verifyAll], [1,rows,mode,filters,true]);
        assert.match(state.expectedValuesSha256, /^[0-9a-f]{64}$/);
      } else assert.equal(state.phase, 'start');
    }
  });
}
const threshold = { expectedRows: 100001, expectedMode: 'ASYNC' };
const forRoute = (run, key) => run.requests.filter(({ step }) => step.key === key);

test('a 500 for the invalid delivery is reported while the independent AUTO export and logout still run', async () => {
  const result = await simulate(safe, { invalidStatus: 500 });
  const prepares = forRoute(result, 'POST /export/prepare/async');
  assert.deepEqual(result.failures.map(f => f.label), [prepares[0].step.label]);
  assert.deepEqual(prepares.map(r => r.body.delivery), ['MANUAL', 'AUTO']);
  assert.notEqual(prepares[0].body.commandId, prepares[1].body.commandId);
  assert.deepEqual(forRoute(result, 'POST /export/sync').map(r => r.body),
    [{ commandId: prepares[1].body.commandId, previewId }]);
  assert.deepEqual(result.requests.slice(-2).map(r => r.step.key), ['POST /auth/logout', 'GET /platform/export/tasks']);
});

for (const [label, data] of [
  ['product and status together', safe],
  ['a later list page of the 100000-row selection', { ...safe, page: 1, expectedRows: 100000 }],
  ['no matches', { ...safe, expectedRows: 0 }],
]) {
  test('SYNC exports all filtered rows — ' + label, async () => {
    const result = await simulate(data);
    assert.deepEqual(result.failures, []);
    const [{ url }] = forRoute(result, 'GET /demo/export-usage');
    assert.equal(new URL(url).searchParams.get('productCode'), data.productCode);
    assert.equal(new URL(url).searchParams.get('page'), String(data.page ?? 0));
    const [invalid, valid] = forRoute(result, 'POST /export/prepare/async');
    assert.equal(invalid.body.delivery, 'MANUAL');
    assert.equal(valid.body.delivery, 'AUTO');
    assert.equal(valid.body.expectedScopeId, null);
    assert.equal(valid.body.expectedActorId, actor);
    assert.deepEqual(valid.body.request.sheets[0].filters, { productCode: data.productCode, status: data.status });
    assert.equal(valid.body.request.pageSize, 5000);
    assert.deepEqual(forRoute(result, 'POST /export/sync').map(r => r.body), [{ commandId: valid.body.commandId, previewId }]);
    assert.equal(forRoute(result, 'POST /export/async').length, 0);
  });
}

test('100001 rows poll the same accepted task until publication and read back delivery', async () => {
  const variables = new Map();
  for (let iteration = 0; iteration < 2; iteration++) {
    const result = await simulate(threshold, { variables });
    assert.deepEqual(result.failures, []);
    const [, valid] = forRoute(result, 'POST /export/prepare/async');
    assert.deepEqual(valid.body.request.sheets[0].filters, {});
    assert.deepEqual(forRoute(result, 'POST /export/async').map(r => r.body), [{ commandId: valid.body.commandId, previewId }]);
    assert.equal(forRoute(result, 'POST /export/sync').length, 0);
    assert.deepEqual(forRoute(result, 'GET /platform/export/tasks/{taskId}').map(r => r.url),
      Array(3).fill(origin + '/platform/export/tasks/' + taskId));
    assert.deepEqual(forRoute(result, 'GET /export/task/{taskId}/download').map(r => r.url),
      [origin + '/export/task/' + taskId + '/download']);
  }
});

for (const [label, changes, failingRoute, blockedRoute] of [
  ['unexpected server mode', { mode: 'SYNC' }, 'POST /export/prepare/async', 'POST /export/async'],
  ['409 while refreshing progress', { listStatus: 409 }, 'GET /platform/export/tasks', 'GET /export/task/{taskId}/download'],
  ['details for a different task', { detailTaskId: previewId }, 'GET /platform/export/tasks/{taskId}', 'GET /export/task/{taskId}/download'],
  ['wrong XLSX row count', { count: 0 }, 'POST /export/sync', 'POST /export/async'],
  ['duplicate XLSX record IDs', { duplicate: true }, 'POST /export/sync', 'POST /export/async'],
  ['a value outside the filter', { product: 'WRONG' }, 'POST /export/sync', 'POST /export/async'],
  ['truncated ZIP despite HTTP 200', { stream: workbook(safe).subarray(0, -1) }, 'POST /export/sync', 'POST /export/async'],
]) {
  test('Runner fails on ' + label, async () => {
    const data = failingRoute === 'POST /export/sync' ? { ...safe, expectedRows: changes.duplicate ? 2 : 1 } : threshold;
    const result = await simulate(data, changes);
    assert.deepEqual(result.failures.slice(1).map(f => f.label), [steps.at(-1).label]);
    assert.ok(forRoute(result, failingRoute).some(r => r.step.label === result.failures[0].label));
    assert.equal(forRoute(result, blockedRoute).length, 0);
    assert.equal(forRoute(result, 'POST /auth/logout').length, 1);
  });
}

test('unfiltered XLSX still matches the visible source sample by record ID', async () => {
  const result = await simulate({ expectedRows: 1, expectedMode: 'SYNC' }, { product: 'OTHER' });
  assert.deepEqual(result.failures.slice(1).map(f => f.label), [steps.at(-1).label]);
  assert.match(result.failures[0].message, /列表样本|列表快照/);
});

function expectedValuesHash(data) {
  const hash = createHash('sha256');
  for (let id = 1; id <= data.expectedRows; id++) {
    hash.update(JSON.stringify([String(id), data.productCode ?? 'PRODUCT', data.status ?? 'UNBILLED']) + '\n');
  }
  return hash.digest('hex');
}

async function verifyBoundary(data, changes = {}) {
  const bytes = workbook(data, changes);
  const run = {
    verifyAll: true, expectedValuesSha256: expectedValuesHash(data), expectedRows: data.expectedRows,
    mode: data.expectedMode, command: previewId, task: data.expectedMode === 'ASYNC' ? taskId : undefined,
    filters: {}, sample: [{ id: '1', productCode: data.productCode ?? 'PRODUCT', status: data.status ?? 'UNBILLED' }],
  };
  await runInNewContext('(' + verifyExportWorkbook.toString() + ')(run)', {
    pm: { expect, response: download(bytes) }, run, crypto: webcrypto, TextEncoder, TextDecoder,
    ReadableStream, DecompressionStream, console: { info() {} },
  });
  return { evidence: run.workbookEvidence, bytes };
}

for (const [expectedMode, expectedRows] of [['SYNC', 100000], ['ASYNC', 100001]]) {
  test(`full ${expectedMode} evidence covers every exported value`, async () => {
    const data = { expectedMode, expectedRows, status: 'OK', productCode: '产品 A&"Ⅲ"' };
    const { evidence, bytes } = await verifyBoundary(data);
    assert.deepEqual({ ...evidence }, {
      mode: expectedMode, commandId: previewId, taskId: expectedMode === 'ASYNC' ? taskId : null,
      rows: expectedRows, cells: expectedRows * 3, bytes: bytes.length,
      valuesSha256: expectedValuesHash(data), fileSha256: createHash('sha256').update(bytes).digest('hex'),
    });
  });
}

test('full verification rejects a changed field outside the original page although all IDs match', async () => {
  const data = { expectedMode: 'ASYNC', expectedRows: 18 };
  await assert.rejects(verifyBoundary(data, { changedProductAtId: 17 }), /全部 ID、产品编码、状态/);
});


test('Approved document exports one matching document with its Chinese status and excludes the open control', async () => {
  const approved = { productCode: 'DOCUMENT', status: 'OK', documentStatus: 'APPROVED',
    expectedRows: 1, expectedMode: 'SYNC', expectedDocumentId: '1', excludedDocumentId: '2' };
  const { requests, failures } = await simulate(approved);
  assert.deepEqual(failures, []);
  const prepare = requests.find(request => request.body?.delivery === 'AUTO');
  assert.equal(prepare.body.request.sheets[0].filters.documentStatus, 'APPROVED');
  assert.equal(prepare.body.request.sheets[0].columns.at(-1).field, 'documentStatus');
  const wrongStatus = await simulate(approved, { documentLabel: '开立' });
  assert.ok(wrongStatus.failures.some(failure => /单据状态/.test(failure.message)));
  const openControlLeaked = await simulate(approved, { count: 2 });
  assert.ok(openControlLeaked.failures.length > 0);
});
