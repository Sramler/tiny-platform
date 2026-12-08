import assert from 'node:assert/strict';
import test from 'node:test';
import { createExportFlowRequests, createExportFlowRequestCollection, exportFlowRequestNames,
  exportFlowRequestFolderName } from './export-flow-requests.mjs';

const items = createExportFlowRequests();
const requestFor = suffix => items.find(item => item.name.startsWith(suffix));
const scriptFor = (item, listen) => item.event.find(event => event.listen === listen).script.exec.join('\n');

test('exports five stable v2.1 requests for Flow branches and task delivery', () => {
  assert.equal(exportFlowRequestFolderName,'用例 · 100/101 行 AUTO 导出 Flow');
  assert.equal(items.length,5);
  assert.deepEqual(items.map(item => item.name),exportFlowRequestNames);
  assert.equal(new Set(items.map(item => item.id)).size,5);
  assert.deepEqual(items.map(item => [item.request.method,item.request.url.raw]),[
    ['POST','{{baseUrl}}/export/prepare/async'],
    ['POST','{{baseUrl}}/export/sync'],
    ['POST','{{baseUrl}}/export/async'],
    ['GET','{{baseUrl}}/platform/export/tasks/{{taskId}}'],
    ['GET','{{baseUrl}}/export/task/{{taskId}}/download'],
  ]);
  const collection = createExportFlowRequestCollection();
  assert.equal(collection.info.schema,'https://schema.getpostman.com/json/collection/v2.1.0/collection.json');
  assert.equal(collection.item.length,5);
});

test('only the prepare request accepts expectedRows and enforces the 100/101 AUTO split', () => {
  const prepare = items[0];
  assert.ok(prepare.request.header.some(header => header.key === 'X-Flow-Expected-Rows' && header.value === '{{expectedRows}}'));
  const before = scriptFor(prepare,'prerequest');
  const after = scriptFor(prepare,'test');
  assert.match(before,/\[100,101\]\.includes\(rowCount\)/);
  assert.match(before,/const exportCommandId = flowGuid\(\)/);
  assert.match(before,/const commandId = flowGenerationCommandId\(exportCommandId\)/);
  assert.match(before,/delivery:'AUTO',commandId:exportCommandId/);
  assert.match(before,/exportFlowFixtureRuntime\('create'/);
  assert.match(before,/expectedScopeType:'PLATFORM'/);
  assert.match(before,/allIds\.size === rowCount/);
  assert.match(before,/delivery:'AUTO'/);
  assert.match(after,/expectedRows === 100 \? 'SYNC' : 'ASYNC'/);
  assert.match(after,/receipt\.commandId === commandId/);
});

test('sync and async requests carry explicit Flow ports and assert delivery ownership', () => {
  const sync = items[1], submit = items[2], progress = items[3], download = items[4];
  assert.match(scriptFor(sync,'prerequest'),/flowJsonInput\('commandId'\)/);
  assert.match(scriptFor(sync,'test'),/flowCheckWorkbook\(100/);
  assert.match(scriptFor(sync,'test'),/flowCleanupFixture/);
  assert.match(scriptFor(submit,'test'),/receipt\.subjectId/);
  assert.match(scriptFor(submit,'test'),/Location/);
  assert.match(scriptFor(progress,'prerequest'),/taskId/);
  assert.match(scriptFor(progress,'prerequest'),/commandId/);
  assert.match(scriptFor(progress,'test'),/'PUBLISHED'/);
  assert.match(scriptFor(progress,'prerequest'), /if \(task.status === 'PUBLISHED'\) \{\s*fixture = ownedFixture;\s*flowCheck\(task.progress/);
  assert.ok(download.request.header.some(header => header.key === 'X-Flow-Command-Id' && header.value === '{{commandId}}'));
  assert.match(scriptFor(download,'test'),/flowCheckWorkbook\(101/);
  assert.match(scriptFor(download,'test'),/flowAwaitDelivered/);
  assert.match(scriptFor(download,'test'),/flowCleanupFixture/);
  assert.match(scriptFor(download,'test'),/await flowAwaitDelivered\(context,taskId\);\s+await flowCleanupFixture\([^\n]*inspected\.fixture,true\);/);
  assert.match(scriptFor(submit,'test'),/pm\.response\.code === 202 \|\| pm\.response\.code >= 500/);
});

test('fixture cleanup reconstructs the exact reservation plan after a partial prepare failure', () => {
  const before = scriptFor(items[0],'prerequest');
  assert.match(before,/fixture = \{commandId,rowCount,productCode:'DEMO-' \+ commandId\}/);
  assert.match(before,/const reservedFixture = \{commandId,jobId:plan\.jobId,productCode:plan\.productCode,rowCount:Number\(plan\.expectedRows\),/);
  assert.match(before,/fixture\[key\] !== undefined && String\(fixture\[key\]\) !== String\(reservedFixture\[key\]\)/);
  assert.match(before,/fixture = reservedFixture/);
});

test('both download scripts can invoke the embedded workbook verifier by its declared name', () => {
  for (const item of [items[1],items[4]]) {
    const readVerifier = new Function('pm',scriptFor(item,'test') + '\nreturn verifyExportWorkbook;');
    const verifier = readVerifier({variables:{replaceIn:()=> 'http://localhost:9000'},environment:{name:'tiny-platform dev'},test() {}});
    assert.equal(typeof verifier,'function');
    assert.match(scriptFor(item,'test'),/return verifyExportWorkbook\(/);
  }
});

test('Postman scripts are standalone, syntactically valid, and keep credentials/session out of shared variables', () => {
  for (const item of items) {
    for (const event of item.event) {
      const code = event.script.exec.join('\n');
      assert.doesNotThrow(() => new Function(code),item.name + ' ' + event.listen);
      assert.doesNotMatch(code,/pm\.(?:environment|globals|variables)\.set\(/);
      assert.match(code,/pm\.environment\.get\('username'\)/);
      assert.match(code,/pm\.environment\.get\('password'\)/);
      assert.match(code,/flowLogout/);
      assert.match(code,/allowWrites:true/);
    }
  }
  const submit = scriptFor(items[2],'test');
  assert.doesNotMatch(submit,/flowCheck\(receipt\.commandId/);
  assert.doesNotMatch(JSON.stringify(items),/a24e68200c1fa143f7342eba1d2f766bbd9dd800fc5a521ddfb298d3441b5d54|56e8e/);
});
