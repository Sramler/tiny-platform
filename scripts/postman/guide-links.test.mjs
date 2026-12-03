import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { test } from 'node:test';
import { repairGuideLinks, syncGuideLinks } from './guide-links.mjs';

const requests = [
  ['POST','/auth/login'],['GET','/sys/users/current'],['GET','/self/security/status'],
  ['GET','/sys/menus/tree'],['POST','/auth/logout'],['GET','/sys/users/current'],
];
const cloud = {id:'a-10',items:[{name:'用例 · 平台登录到工作台并注销',id:'a-20',
  items:requests.map(([method,path],index)=>({
    id:'a-3' + index, method, url:'{{baseUrl}}' + path,
    name:(index+1) + '. ' + (index===5?'注销后：':'') + method + ' ' + path,
  })),
},{name:'用例 · 登录后并发读取工作台接口',id:'a-21',items:[]}]};
const markdown = [
  '# Guide',
  '[打开 Postman 用例文件夹](https://example.invalid/old-folder)',
  ...requests.map(([method,path],index)=>`${index+1}. [${method} ${path}](https://example.invalid/${5-index}) → keep this note`),
  '[直接打开 Collection Runner](https://example.invalid/old-runner)',
  'Keep this paragraph.',
].join('\n');

test('repairs the original eight links and adds two links for the parallel scenario', () => {
  const result = repairGuideLinks(markdown,cloud,'a-40','a-50');
  assert.equal(result.changed,10);
  assert.match(result.markdown,/\/folder\/a-20\?active-environment=a-50/);
  assert.match(result.markdown,/\/run\/create\?folder=a-20&collection=a-10/);
  assert.match(result.markdown,/^2\. \[GET \/sys\/users\/current\]\([^)]*\/http-request\/a-31\?[^)]*\) → keep this note$/m);
  assert.match(result.markdown,/^6\. \[GET \/sys\/users\/current\]\([^)]*\/http-request\/a-35\?[^)]*\) → keep this note$/m);
  assert.match(result.markdown,/^Keep this paragraph\.$/m);
  assert.match(result.markdown,/\[打开并发用例文件夹\]\([^)]*\/folder\/a-21\?active-environment=a-50\)/);
  assert.match(result.markdown,/\[直接打开并发用例 Runner\]\([^)]*\/run\/create\?folder=a-21&collection=a-10\)/);
  assert.deepEqual(repairGuideLinks(result.markdown,cloud,'a-40','a-50'),{markdown:result.markdown,changed:0});
});

test('rebinds only the parallel folder and Runner links after the parallel folder ID changes', () => {
  const original = repairGuideLinks(markdown,cloud,'a-40','a-50').markdown;
  const moved = structuredClone(cloud);
  moved.items[1].id = 'a-22';
  const result = repairGuideLinks(original,moved,'a-40','a-50');
  assert.equal(result.changed,2);
  assert.equal(result.markdown,original.replace('/folder/a-21?','/folder/a-22?').replace('folder=a-21&','folder=a-22&'));
});

test('refuses to guess when the two current-user steps are swapped', () => {
  const wrong = structuredClone(cloud);
  const items = wrong.items[0].items;
  [items[1],items[5]] = [items[5],items[1]];
  assert.throws(()=>repairGuideLinks(markdown,wrong,'a-40','a-50'),/Cannot distinguish/);
});

test('repairs only the step 6 link on the original guide and skips pushing on the next sync', () => {
  const workspace = 'a-40';
  const environment = 'a-50';
  const documentId = 'fixture-guide';
  const correct = repairGuideLinks(markdown,cloud,workspace,environment).markdown;
  const wrong = correct.replace('/http-request/a-35?','/http-request/a-31?');
  assert.notEqual(wrong,correct);
  const documents = new Map([[documentId,wrong]]);
  const calls = [];
  const readGuide = (id,phase) => {
    calls.push(['read',id,phase]);
    assert.ok(documents.has(id));
    return documents.get(id);
  };
  const updateGuide = (id,content) => {
    calls.push(['update',id]);
    assert.ok(documents.has(id),'Only the original guide may be updated');
    documents.set(id,content);
  };
  const sync = () => syncGuideLinks({documentId,cloud,workspace,environment,readGuide,updateGuide});

  assert.deepEqual(sync(),{linksVerified:10,linksUpdated:1});
  assert.equal(documents.get(documentId),correct);
  assert.deepEqual(sync(),{linksVerified:10,linksUpdated:0});
  assert.deepEqual(calls,[
    ['read',documentId,'before'],
    ['update',documentId],
    ['read',documentId,'after'],
    ['read',documentId,'before'],
  ]);
});

function runIsolatedGuideFailure(failure) {
  const workspace = 'a-40';
  const environment = 'a-50';
  const documentId = 'fixture-guide';
  const correct = repairGuideLinks(markdown,cloud,workspace,environment).markdown;
  const stale = correct.replace('/http-request/a-35?','/http-request/a-31?');
  assert.notEqual(stale,correct);
  const child = spawnSync(process.execPath,['--input-type=module','-e',`
    import assert from 'node:assert/strict';
    import { readFileSync } from 'node:fs';
    import { pushBoundGuide, syncGuideLinks } from ${JSON.stringify(new URL('./guide-links.mjs',import.meta.url).href)};
    const {stale,correct,failure,...context} = JSON.parse(readFileSync(0,'utf8'));
    const result = syncGuideLinks({
      ...context,
      readGuide(id,phase) {
        console.log(JSON.stringify(['read',id,phase]));
        if (failure === 'initial-read' && phase === 'before') throw new Error('Postman could not read the original guide');
        if (failure === 'readback' && phase === 'after') throw new Error('Postman could not read back the updated guide');
        return stale;
      },
      updateGuide(id,content) {
        assert.equal(content,correct);
        if (failure === 'preview-create') {
          return pushBoundGuide({
            workspace:context.workspace,documentId:id,
            preview() {
              console.log(JSON.stringify(['preview',id]));
              return {workspaceId:context.workspace,entities:[{type:'document',action:'create'}]};
            },
            push() {
              console.log(JSON.stringify(['push',id]));
            },
          });
        }
        console.log(JSON.stringify(['push',id]));
        if (failure === 'push') throw new Error('Postman rejected the guide update');
      },
    });
    console.log(JSON.stringify(result));
  `],{
    input:JSON.stringify({stale,correct,failure,documentId,cloud,workspace,environment}),
    encoding:'utf8',
    timeout:10_000,
  });
  assert.ifError(child.error);
  assert.equal(child.signal,null);
  assert.equal(child.status,1,child.stderr);
  return {documentId,stderr:child.stderr,calls:child.stdout.trim().split('\n').map(line=>JSON.parse(line))};
}

test('exits nonzero without a success report or retry when an accepted push leaves step 6 stale', () => {
  const {documentId,stderr,calls} = runIsolatedGuideFailure('stale-readback');
  assert.match(stderr,/Guide still contains stale links after update/);
  assert.deepEqual(calls,[
    ['read',documentId,'before'],
    ['push',documentId],
    ['read',documentId,'after'],
  ]);
});

test('exits nonzero without readback, retry, or a success report when Postman rejects the guide push', () => {
  const {documentId,stderr,calls} = runIsolatedGuideFailure('push');
  assert.match(stderr,/Postman rejected the guide update/);
  assert.deepEqual(calls,[
    ['read',documentId,'before'],
    ['push',documentId],
  ]);
});

test('exits nonzero without a push or success report when the initial guide read fails', () => {
  const {documentId,stderr,calls} = runIsolatedGuideFailure('initial-read');
  assert.match(stderr,/Postman could not read the original guide/);
  assert.deepEqual(calls,[['read',documentId,'before']]);
});

test('exits nonzero without another push or a success report when the updated guide cannot be read back', () => {
  const {documentId,stderr,calls} = runIsolatedGuideFailure('readback');
  assert.match(stderr,/Postman could not read back the updated guide/);
  assert.deepEqual(calls,[
    ['read',documentId,'before'],
    ['push',documentId],
    ['read',documentId,'after'],
  ]);
});

test('exits nonzero without pushing or reporting success when the guide preview proposes creation', () => {
  const {documentId,stderr,calls} = runIsolatedGuideFailure('preview-create');
  assert.match(stderr,/Guide preview must update the bound document/);
  assert.deepEqual(calls,[
    ['read',documentId,'before'],
    ['preview',documentId],
  ]);
});
