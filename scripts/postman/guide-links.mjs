import assert from 'node:assert/strict';

export const guideCollection = '9c7a739a';
export const guideFile = 'postman/documents/用例运行指南.md';
export const guideDocumentId = '20b6d176-1452-496a-a1ae-53644a2d53fa';
const folderName = '用例 · 平台登录到工作台并注销';
const parallelName = '登录后并发读取工作台接口';
const parallelGuideHeading = '### 并发用例：' + parallelName;
const steps = [
  'POST /auth/login',
  'GET /sys/users/current',
  'GET /self/security/status',
  'GET /sys/menus/tree',
  'POST /auth/logout',
  'GET /sys/users/current',
];
const escapeRegex = value => value.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
const validId = id => typeof id === 'string' && /^[\da-f-]+$/.test(id);

export function repairGuideLinks(markdown, cloud, workspace, environment) {
  const base = 'https://eatme0.postman.co/workspace/tiny-platform~' + workspace;
  const findFolder = name => {
    const matches = cloud.items.filter(item => item.name === name);
    assert.equal(matches.length,1,'Expected exactly one ' + name);
    return matches[0];
  };
  const folder = findFolder(folderName);
  const parallel = findFolder('用例 · ' + parallelName);
  assert.ok([workspace,environment,cloud.id,folder.id,parallel.id].every(validId),'Invalid Postman binding');
  assert.notEqual(folder.id,parallel.id,'The sequential and parallel guides must point to different folders');
  assert.equal(folder.items.length,steps.length,'Unexpected guide workflow step count');
  const ids = folder.items.map(item => item.id);
  assert.ok(ids.every(validId) && new Set(ids).size === steps.length,'Guide requests must have distinct cloud IDs');
  let changed = 0;
  function replace(label, url, step, allowMissing = false) {
    const prefix = step ? `${step}\\.\\s+` : '';
    const text = escapeRegex(label);
    const pattern = new RegExp(`^(${prefix})(?:\\[${text}\\]\\(([^)\\s]+)\\)|${text})(?=\\s|$)`,'gm');
    const count = [...markdown.matchAll(pattern)].length;
    if (allowMissing && count === 0) {
      if (!markdown.split('\n').includes(parallelGuideHeading)) {
        markdown = markdown.trimEnd() + '\n\n' + parallelGuideHeading
          + '\n\n选择 **tiny-platform dev**，从空 Cookie jar 运行一轮。只登录一次，同一会话并发读取当前用户、MFA 状态和菜单树，三个响应预期均为 200。注销后当前用户接口预期返回 401，Runner 预期 8 条断言通过。';
      }
      markdown = markdown.trimEnd() + '\n\n[' + label + '](' + url + ')\n';
      changed++;
      return;
    }
    assert.equal(count,1,'Missing or ambiguous guide entry: ' + (step ?? '') + ' ' + label);
    markdown = markdown.replace(pattern,(_match,lead,old) => {
      if (old !== url) changed++;
      return lead + '[' + label + '](' + url + ')';
    });
  }
  const folderUrl = id => base + '/folder/' + id + '?active-environment=' + environment;
  const runnerUrl = id => base + '/run/create?' + new URLSearchParams({folder:id,collection:cloud.id});
  replace('打开 Postman 用例文件夹',folderUrl(folder.id));
  replace('直接打开 Collection Runner',runnerUrl(folder.id));
  for (const [index, step] of steps.entries()) {
    const [method,path] = step.split(' ');
    const item = folder.items[index];
    assert.equal(item.method,method,'Wrong guide method at step ' + (index+1));
    assert.equal(item.url,'{{baseUrl}}' + path,'Wrong guide path at step ' + (index+1));
    if (step === steps[1]) {
      assert.equal(item.name,index === 1 ? '2. GET /sys/users/current' : '6. 注销后：GET /sys/users/current',
        'Cannot distinguish the two current-user requests');
    }
    replace(step,base + '/http-request/' + item.id + '?sideView=agentMode',index+1);
  }
  replace('打开并发用例文件夹',folderUrl(parallel.id),undefined,true);
  replace('直接打开并发用例 Runner',runnerUrl(parallel.id),undefined,true);
  return {markdown,changed};
}

export function syncGuideLinks({documentId,cloud,workspace,environment,readGuide,updateGuide}) {
  const repair = markdown => repairGuideLinks(markdown,cloud,workspace,environment);
  const {markdown,changed} = repair(readGuide(documentId,'before'));
  if (changed) {
    updateGuide(documentId,markdown);
    assert.equal(repair(readGuide(documentId,'after')).changed,0,'Guide still contains stale links after update');
  }
  return {linksVerified:steps.length+4,linksUpdated:changed};
}

export function pushBoundGuide({workspace,documentId,preview,push}) {
  const diff = preview();
  assert.equal(diff.workspaceId,workspace);
  assert.equal(diff.entities.length,1,'Guide upload must affect only the bound document');
  const [entity] = diff.entities;
  assert.deepEqual([entity.type,entity.action,entity.remoteId],['document','update',documentId],
    'Guide preview must update the bound document');
  const report = push();
  assert.equal(report.workspaceId,workspace);
  for (const key of ['created','deleted','failed','blocked']) assert.equal(report.counts[key],0,key);
  assert.equal(report.counts.updated,1,'Expected to update only the bound document');
}
