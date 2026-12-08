import assert from 'node:assert/strict';

export const guideCollection = '9c7a739a';
export const exportGuideCollection = 'd0bb0fe6';
export const guideFile = 'postman/documents/用例运行指南.md';
export const guideDocumentId = '20b6d176-1452-496a-a1ae-53644a2d53fa';
const folderName = '用例 · 平台登录到工作台并注销';
const parallelName = '登录后并发读取工作台接口';
const parallelGuideHeading = '### 并发用例：' + parallelName;
const steps = [
  'POST /login',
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
  const workbenchLink = '[打开 Postman 用例文件夹](' + folderUrl(folder.id) + ')';
  const loginInstructions = '主应用通过 **GET /login** 打开登录页，通过 **POST /login** 提交表单。原 **POST /auth/login** 已移除。Runner 会自动获取 CSRF，并使用同一会话完成工作台和注销校验。';
  if (!markdown.includes(loginInstructions)) {
    const lineEnd = markdown.indexOf('\n',markdown.indexOf(workbenchLink));
    const end = lineEnd === -1 ? markdown.length : lineEnd;
    markdown = markdown.slice(0,end) + '\n\n' + loginInstructions + '\n' + markdown.slice(end);
    changed++;
  }
  replace('直接打开 Collection Runner',runnerUrl(folder.id));
  // Upgrade the existing guide label before rebinding its request URL.
  markdown = markdown.replace(/^(1\.\s+)(\[?)POST \/auth\/login(?=[\]\s]|$)/m, (_, prefix, bracket) => {
    changed++;
    return prefix + bracket + 'POST /login';
  });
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
  const oauthFolders = ['OAuth 资源受众隔离','OAuth 机密客户端续签','OAuth 改名后主体与续签校验'];
  const oauthHeading = '### OAuth 与 OIDC 回归';
  const present = oauthFolders.filter(name => cloud.items.some(item => item.name === '用例 · ' + name));
  if (present.length) {
    assert.equal(present.length,oauthFolders.length,'Incomplete OAuth regression folders');
    if (!markdown.split('\n').includes(oauthHeading)) {
      markdown = markdown.trimEnd() + '\n\n' + oauthHeading
        + '\n\n使用 tiny-platform dev。按各用例说明准备单独的本地令牌与测试账号。编号只读 RPC 使用原 gRPC 集合。';
      changed++;
    }
    for (const name of present) {
      const oauth = findFolder('用例 · ' + name);
      assert.ok(validId(oauth.id),'Invalid OAuth folder binding');
      replace('打开 ' + name + ' 用例',folderUrl(oauth.id),undefined,true);
      replace('直接运行 ' + name,runnerUrl(oauth.id),undefined,true);
      if (name === 'OAuth 改名后主体与续签校验') {
        const link = '[直接运行 ' + name + '](' + runnerUrl(oauth.id) + ')';
        const instructions = '在这台 Mac 的 Postman 桌面版选择 **tiny-platform dev**，打开上面的 Runner 链接后直接点 **Run（Start run）**。所需凭据已保存在本机，无需填写变量。保留默认的 9 个步骤并运行到最后一步。用例失败时也会自动恢复专用测试账号的原名。';
        if (!markdown.includes(link + '\n\n' + instructions)) {
          markdown = markdown.replace(link, link + '\n\n' + instructions);
          changed++;
        }
      }
    }
  }
  const approvalName = '用例 · 平台角色审批写入与精确撤销';
  let additionalLinks = present.length * 2;
  if (cloud.items.some(item => item.name === approvalName)) {
    const approval = findFolder(approvalName);
    assert.ok(validId(approval.id),'Invalid approval folder binding');
    const heading = '### 平台角色审批';
    if (!markdown.split('\n').includes(heading)) {
      markdown = markdown.trimEnd() + '\n\n' + heading
        + '\n\n在这台 Mac 的 Postman 桌面版选择 **tiny-platform dev**，保留全部 10 个步骤，点击 **Run**。写入用例使用三个独立会话，校验普通租户账号审批返回 403，批准后按本轮分配 ID 和修订号精确撤销。只读 Flow 用于查询已有审批单。';
      changed++;
    }
    replace('直接打开审批写入 Runner',runnerUrl(approval.id),undefined,true);
    replace('打开平台审批只读 Flow',base + '/flow/6b123224d241bd12f850ce17',undefined,true);
    additionalLinks += 2;
  }
  return {markdown,changed,...(additionalLinks ? {additionalLinks} : {})};
}

export const exportGuideFlowName = 'tiny-platform · 导出全部筛选结果';
export const exportGuideFlowLabel = '打开导出全部筛选结果 Flow';

export function repairExportGuideLinks(markdown, cloud, workspace, folderNames, flow = null) {
  const labels = ['打开 100,000 行同步下载 Runner','打开 100,001 行自动转后台 Runner'];
  assert.equal(folderNames.length,labels.length,'Expected both export boundary cases');
  assert.ok([workspace,cloud.id].every(validId),'Invalid export collection binding');
  const ids = folderNames.map(name => {
    const matches = cloud.items.filter(item => item.name === name);
    assert.equal(matches.length,1,'Expected exactly one cloud folder named ' + name);
    assert.ok(validId(matches[0].id) && matches[0].items?.length,'Invalid or empty export folder: ' + name);
    return matches[0].id;
  });
  assert.notEqual(ids[0],ids[1],'Export boundaries must use distinct folders');
  if (flow != null) {
    assert.equal(flow.name,exportGuideFlowName,'Unexpected export Flow name');
    assert.ok(validId(flow.id),'Invalid export Flow binding');
  }
  const heading = '### 导出测试数据的全部筛选结果';
  const headings = markdown.split('\n').filter(line => line === heading);
  assert.ok(headings.length <= 1,'Ambiguous export guide heading');
  if (!headings.length) {
    markdown += (markdown.endsWith('\n') ? '\n' : '\n\n') + heading
      + '\n\n在 Postman 桌面版选择 **tiny-platform dev**，打开下方对应的 Runner，保留全部步骤，点击 **Run**。每档自带筛选条件和预期行数，复用本机已保存的平台登录信息。'
      + '同步用例按状态 `OK` 筛选，异步用例使用全部记录。列表停在第二页时，Excel 应包含全部匹配行。Runner 对照验收快照核对每行的 ID、产品编码和状态。后台用例跟踪本次受理的任务，发布后下载并检查交付状态。'
      + '\n\n' + labels.join('\n\n') + '\n';
  }
  let changed = 0;
  if (flow) {
    const pattern = new RegExp('^(?:\\[' + escapeRegex(exportGuideFlowLabel) + '\\]\\(([^)\\s]+)\\)|' + escapeRegex(exportGuideFlowLabel) + ')(?=\\s|$)','gm');
    const count = [...markdown.matchAll(pattern)].length;
    assert.ok(count <= 1,'Ambiguous export Flow link');
    const url = 'https://eatme0.postman.co/workspace/tiny-platform~' + workspace + '/flow/' + flow.id;
    if (count) {
      markdown = markdown.replace(pattern,(_match,old) => {
        if (old !== url) changed++;
        return '[' + exportGuideFlowLabel + '](' + url + ')';
      });
    } else {
      const headingOffset = markdown.indexOf(heading) + heading.length;
      const instructions = '\n\n日常快测使用 Postman Free。在桌面版选择 **tiny-platform dev**，打开 Flow 后点 **Run** 旁的下拉箭头，保持 **Cloud Run** 关闭，点击「100 行 · 同步下载」或「101 行 · 自动转后台」即可本机执行。两个场景都已保存行数。'
        + '\n\n[' + exportGuideFlowLabel + '](' + url + ')';
      markdown = markdown.slice(0,headingOffset) + instructions + markdown.slice(headingOffset);
      changed++;
    }
  }
  for (const [index,label] of labels.entries()) {
    const pattern = new RegExp('^(?:\\[' + escapeRegex(label) + '\\]\\(([^)\\s]+)\\)|' + escapeRegex(label) + ')(?=\\s|$)','gm');
    assert.equal([...markdown.matchAll(pattern)].length,1,'Missing or ambiguous export Runner link: ' + label);
    const runner = 'https://eatme0.postman.co/workspace/tiny-platform~' + workspace
      + '/run/create?' + new URLSearchParams({folder:ids[index],collection:cloud.id});
    markdown = markdown.replace(pattern,(_match,old) => {
      if (runner !== old) changed++;
      return '[' + label + '](' + runner + ')';
    });
  }
  return {markdown,changed,linksVerified:labels.length + (flow ? 1 : 0)};
}

export function syncGuideLinks({documentId,cloud,workspace,environment,readGuide,updateGuide,repairLinks=repairGuideLinks}) {
  const repair = markdown => repairLinks(markdown,cloud,workspace,environment);
  const {markdown,changed,additionalLinks=0,linksVerified=steps.length+4+additionalLinks} = repair(readGuide(documentId,'before'));
  if (changed) {
    updateGuide(documentId,markdown);
    const published = readGuide(documentId,'after');
    assert.equal(repair(published).changed,0,'Guide still contains stale links after update');
    assert.equal(published,markdown,'Guide readback differs from the requested document');
  }
  return {linksVerified,linksUpdated:changed};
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
