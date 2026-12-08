import { verifyExportWorkbook } from './export-test-data-xlsx.mjs';

// Each step is cloned from its owned HTTP request by collections.mjs. Only the scripts
// needed by that step are serialized into the v2/v3 request.
const stateKey = 'tinyExportTestDataRun';
const stateScript = `const run = JSON.parse(pm.variables.get('${stateKey}') || '{}');
const save = () => pm.variables.set('${stateKey}', JSON.stringify(run));`;
const call = fn => '(' + fn.toString() + ')();';

function start() {
  const data = pm.iterationData;
  const filters = {};
  for (const key of ['productCode', 'status', 'documentStatus']) {
    const value = data.get(key);
    if (value != null && String(value).trim()) filters[key] = String(value).trim();
  }
  const count = data.get('expectedRows');
  if (!/^(0|[1-9][0-9]*)$/.test(String(count)) || !Number.isSafeInteger(Number(count))) {
    throw new Error('自定义行须给出非负整数 expectedRows，校验成功后才可准备导出');
  }
  const mode = data.get('expectedMode');
  if (!['SYNC', 'ASYNC'].includes(mode)) throw new Error('expectedMode 须为 SYNC 或 ASYNC');
  const page = data.get('page') ?? 0;
  if (!/^\d+$/.test(String(page)) || Number(page) > 100000) throw new Error('无效的零基页码');
  const expectedDocumentId = data.get('expectedDocumentId');
  const excludedDocumentId = data.get('excludedDocumentId');
  if (filters.documentStatus &&
      !['OPEN', 'PENDING_REVIEW', 'APPROVED', 'RETURNED'].includes(filters.documentStatus)) {
    throw new Error('无效单据状态筛选');
  }
  if (expectedDocumentId != null || excludedDocumentId != null) {
    if (!/^[1-9][0-9]*$/.test(String(expectedDocumentId)) ||
        !/^[1-9][0-9]*$/.test(String(excludedDocumentId)) ||
        String(expectedDocumentId) === String(excludedDocumentId) ||
        filters.documentStatus !== 'APPROVED' || Number(count) !== 1 || mode !== 'SYNC' || Number(page) !== 0) {
      throw new Error('单据审核用例需要两个不同的单据编号、已审核筛选、单行同步导出及第一页');
    }
    run.expectedDocumentId = String(expectedDocumentId);
    run.excludedDocumentId = String(excludedDocumentId);
  }
  Object.assign(run, {phase:'login', filters, page:Number(page), expectedRows:Number(count), mode});
  save();
}

function principal() {
  pm.response.to.have.status(200);
  const user = pm.response.json();
  const actor = user.userId ?? user.id;
  if (typeof actor === 'number') pm.expect(Number.isSafeInteger(actor)).to.eql(true);
  pm.expect(String(actor)).to.match(/^[1-9][0-9]*$/);
  pm.expect(user.activeScopeType).to.eql('PLATFORM');
  pm.expect(user.activeScopeId == null).to.eql(true);
  run.actor = String(actor);
}

function filteredUrl() {
  const query = ['page=' + run.page, 'size=10'];
  for (const [name, value] of Object.entries(run.filters)) query.push(name + '=' + encodeURIComponent(value));
  pm.request.url.update(pm.variables.replaceIn('{{baseUrl}}') + '/demo/export-usage?' + query.join('&'));
}

function filterResult() {
  pm.response.to.have.status(200);
  const page = pm.response.json();
  pm.expect(String(page.total)).to.match(/^(0|[1-9][0-9]*)$/);
  pm.expect(Number(page.total)).to.eql(run.expectedRows);
  pm.expect(page.rows).to.be.an('array');
  pm.expect(page.rows.length).to.eql(Math.min(10, Math.max(0, run.expectedRows - 10 * run.page)));
  const ids = new Set();
  for (const row of page.rows) {
    pm.expect(row.id).to.match(/^[1-9][0-9]*$/);
    pm.expect(ids.has(row.id)).to.eql(false);
    ids.add(row.id);
    for (const [name, value] of Object.entries(run.filters)) pm.expect(name === 'documentStatus' ? row.documentStatus : row.definition[name]).to.eql(value);
  }
  if (run.expectedDocumentId) {
    pm.expect([...ids]).to.eql([run.expectedDocumentId]);
    pm.expect(ids.has(run.excludedDocumentId)).to.eql(false);
  }
  run.sample = page.rows.map(row => ({id:row.id,
    productCode:String(row.definition.productCode ?? ''), status:String(row.definition.status ?? '')}));
  run.command = pm.variables.replaceIn('{{$guid}}').toLowerCase();
}

function prepareEnvelope(delivery, actor, command, filters) {
  const fields = [['ID','id'], ['产品编码','productCode'], ['状态','status']];
  if (filters.documentStatus) fields.push(['单据状态','documentStatus']);
  const columns = fields.map(([title,field]) => ({title,field,children:[],metadata:{}}));
  return {delivery, commandId:command, expectedActorId:actor,
    expectedScopeType:'PLATFORM', expectedScopeId:null,
    request:{fileName:'demo_export_usage', pageSize:5000, sheets:[{
      name:'导出测试数据', dataset:'demo_export_usage', filters, columns, aggregate:null, options:{}
    }]}};
}

function prepared() {
  pm.response.to.have.status(200);
  const receipt = pm.response.json();
  pm.expect(receipt.mode).to.eql(run.mode);
  pm.expect(receipt.commandId).to.eql(run.command);
  pm.expect(receipt.previewId).to.match(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/);
  pm.expect(receipt.inputHash).to.match(/^[0-9a-f]{64}$/);
  pm.expect(receipt.sourceHash).to.match(/^[0-9a-f]{64}$/);
  pm.expect(receipt.releaseEpoch).to.match(/^[1-9][0-9]*$/);
  pm.expect(Date.parse(receipt.expiresAt)).to.be.greaterThan(Date.now());
  run.preview = receipt.previewId;
}

function commitBody() {
  pm.request.body.update({mode:'raw',raw:JSON.stringify({commandId:run.command,previewId:run.preview})});
}

function submitted() {
  pm.response.to.have.status(202);
  const receipt = pm.response.json();
  pm.expect(receipt.taskId).to.match(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/);
  pm.expect(receipt.subjectId).to.eql(run.actor);
  pm.expect(receipt.scopeType).to.eql('PLATFORM');
  pm.expect(receipt.scopeId == null).to.eql(true);
  pm.expect(receipt.status).to.eql('PENDING');
  pm.expect(pm.response.headers.get('Location')).to.eql('/platform/export/tasks/' + receipt.taskId);
  run.task = receipt.taskId;
  run.polls = 0;
  run.deadline = Date.now() + 15 * 60 * 1000;
}

function taskUrl() {
  pm.request.url.update(pm.variables.replaceIn('{{baseUrl}}') + '/platform/export/tasks/' + run.task);
}
function downloadUrl() {
  pm.request.url.update(pm.variables.replaceIn('{{baseUrl}}') + '/export/task/' + run.task + '/download');
}

function checkTask(row, statuses) {
  pm.expect(row.taskId).to.eql(run.task);
  pm.expect(row.id).to.eql(run.task);
  pm.expect(row.status).to.be.oneOf(statuses);
  pm.expect(row.processedRows).to.match(/^(0|[1-9][0-9]*)$/);
  const count = Number(row.processedRows);
  pm.expect(count).to.be.within(run.processed ?? 0, run.expectedRows);
  run.processed = count;
  pm.expect(row.sheetCount).to.eql(1);
  if (row.status === 'PUBLISHED' || row.status === 'DELIVERED') {
    pm.expect(row.progress).to.eql(100);
    pm.expect(row.totalRows).to.eql(String(run.expectedRows));
    pm.expect(row.processedRows).to.eql(row.totalRows);
  }
}

function listed() {
  pm.response.to.have.status(200);
  const tasks = pm.response.json();
  pm.expect(tasks).to.be.an('array');
  const ours = tasks.filter(task => task.taskId === run.task);
  pm.expect(ours.length).to.eql(1);
  checkTask(ours[0], ['PENDING', 'RUNNING', 'PUBLISHED']);
  run.listStepId = pm.info.requestId;
}

function progress() {
  pm.response.to.have.status(200);
  const row = pm.response.json();
  checkTask(row, ['PENDING', 'RUNNING', 'PUBLISHED']);
  if (row.status === 'PUBLISHED') {
    run.phase = 'published';
    return;
  }
  ++run.polls;
  pm.expect(run.polls, '等待发布超过 180 次').to.be.lessThan(180);
  pm.expect(Date.now(), '等待本次任务发布超过 15 分钟').to.be.lessThan(run.deadline);
  run.phase = 'list';
  pm.execution.setNextRequest(run.listStepId);
  setTimeout(() => {}, 5000);
}

function delivered() {
  pm.response.to.have.status(200);
  const row = pm.response.json();
  // The client can receive the last byte just before the delivery transaction commits.
  checkTask(row, ['PUBLISHED', 'DELIVERED']);
  if (row.status === 'DELIVERED') {
    run.phase = 'finished';
    return;
  }
  run.deliveryReads = (run.deliveryReads || 0) + 1;
  pm.expect(run.deliveryReads, '下载完成后 10 次读取仍未交付').to.be.lessThan(10);
  pm.execution.setNextRequest(pm.info.requestId);
  setTimeout(() => {}, 1000);
}

const name = '用例 · 导出测试数据的全部筛选结果';
const description = '在 Collection Runner 中运行整个文件夹。使用平台会话，将 allowWrites 置为 true 后，从列表的已应用筛选准备 AUTO 导出。迭代数据传 productCode、status、documentStatus（筛选可留空）、expectedRows、expectedMode（SYNC 或 ASYNC）和可选零基 page。单据审核验收先用同批两笔开立样本，由申请人提交其中一笔、另一有权主体批准，再以批次产品编码、APPROVED、expectedRows=1、expectedMode=SYNC、expectedDocumentId 和 excludedDocumentId 运行。先断言列表总数再提交，异步回查与下载仅针对本次任务。';
// Independent tiny_web snapshot from 2026-12-07, data watermark 299753.
// Each line is a JSON array of ID, product code and status, sorted by numeric ID.
const boundaries = [
  { name:'用例 · 100,000 行同步导出', mode:'SYNC', expectedRows:100000, filters:{status:'OK'},
    expectedValuesSha256:'a24e68200c1fa143f7342eba1d2f766bbd9dd800fc5a521ddfb298d3441b5d54' },
  { name:'用例 · 100,001 行自动转后台', mode:'ASYNC', expectedRows:100001, filters:{},
    expectedValuesSha256:'56e83bf80f4c35d96e84ae7733647163ca6541b71a48363e88ea6c7d238c365c' },
];
export const exportBoundaryFolderNames = boundaries.map(row => row.name);

function stepFor(boundary, instructions, key, label, phase, next, options = {}) {
  return {key, label, idSuffix:'/export-data-' + label, configure(item) {
    const writeGuard = boundary ? 'run.boundaryEnabled !== true' : "pm.variables.get('allowWrites') !== 'true'";
    let originalBefore = (item.event ?? []).filter(e => e.listen === 'prerequest')
      .flatMap(e => e.script.exec).join('\n');
    if (boundary) originalBefore = originalBefore.replaceAll("pm.variables.get('allowWrites') !== 'true'", writeGuard);
    const before = options.before ? (typeof options.before === 'string' ? options.before : call(options.before)) : '';
    const isFirst = phase === 'start';
    const isLogout = phase === 'logout';
    // The login guard also initializes each iteration, including a new run after a failed sample.
    const setup = isFirst && boundary ? `for (const key of Object.keys(run)) delete run[key];
run.phase = "start";
run.boundaryEnabled = pm.environment.name === 'tiny-platform dev' &&
  /^http:\\/\\/(?:localhost|127\\.0\\.0\\.1):9000$/.test(pm.variables.replaceIn('{{baseUrl}}'));
save();
pm.test('选中本机 tiny-platform dev 环境', () => pm.expect(run.boundaryEnabled).to.eql(true));` : isFirst ? `for (const key of Object.keys(run)) delete run[key];
run.phase = "start"; save();
pm.test('本轮已开启 allowWrites', () => pm.expect(pm.variables.get('allowWrites')).to.eql('true'));` : '';
    const initialize = boundary
      ? 'Object.assign(run, ' + JSON.stringify({phase:'login', filters:boundary.filters, page:1,
        expectedRows:boundary.expectedRows, mode:boundary.mode, verifyAll:true,
        expectedValuesSha256:boundary.expectedValuesSha256}) + '); save();'
      : call(start);
    const guard = isLogout ? 'run.opened' : 'run.phase === ' + JSON.stringify(phase);
    const pre = [stateScript, setup,
      'if (' + writeGuard + ' || !(' + guard + ')) { pm.execution.skipRequest(); } else {',
      ...(isFirst ? ['try { ' + initialize + ' } catch (error) { pm.test("迭代数据有效", () => { throw error; }); pm.execution.skipRequest(); throw error; }'] : []),
      before, originalBefore, '}'].filter(Boolean).join('\n');
    const test = options.check ? (typeof options.check === 'string' ? options.check : call(options.check)) : '';
    const post = options.workbook ? [stateScript, verifyExportWorkbook.toString(),
      'pm.test(' + JSON.stringify(label) + ', done => {',
      '  // Keep the Runner on this response until its asynchronous ZIP stream has been consumed.',
      '  const keepAlive = setInterval(() => {}, 1000);',
      '  (async () => {',
      '    try { await verifyExportWorkbook(run); run.phase = ' + JSON.stringify(next) + '; save();',
      ...(boundary ? ["      pm.test('XLSX 校验通过 ' + JSON.stringify(run.workbookEvidence), () => {});"] : []),
      '      done(); }',
      '    catch (error) { done(error); }',
      '    finally { clearInterval(keepAlive); }',
      '  })();',
      '});'].join('\n') : [stateScript, 'pm.test(' + JSON.stringify(label) + ', () => {',
      options.helpers?.map(fn => fn.toString()).join('\n'), test,
      next ? 'run.phase = ' + (typeof next === 'string' ? JSON.stringify(next) : '(' + next.toString() + ')()') + ';' : '',
      'save();', '});'].filter(Boolean).join('\n');
    item.event = [ ['prerequest',pre], ['test',post] ].map(([listen,code]) => ({
      listen,script:{type:'text/javascript',exec:code.split('\n')}
    }));
    item.request.description = label + '。' + instructions;
    if (options.exampleBody) item.request.body.raw = JSON.stringify(options.exampleBody,null,2);
    if (key === 'GET /demo/export-usage') {
      const query = {page:boundary ? '1' : '0', size:'10',
        ...(boundary ? boundary.filters : {})};
      item.request.url.query = Object.entries(query).map(([key,value]) => ({key,value}));
      item.request.url.raw = '{{baseUrl}}/demo/export-usage?' + new URLSearchParams(query);
    }
    if (key === 'POST /login') {
      item.request.body.urlencoded = item.request.body.urlencoded.filter(field =>
        field.key === 'username' || field.key === 'password');
    }
    if (key === 'POST /login' || isLogout) item.protocolProfileBehavior = {followRedirects:false};
  }};
}

const prepare = (delivery, filters) => ({
  before:prepareEnvelope.toString() + '\npm.request.body.update({mode:"raw",raw:JSON.stringify(prepareEnvelope('
    + JSON.stringify(delivery) + ',run.actor,run.command,run.filters))});',
  exampleBody:prepareEnvelope(delivery,'{{exportActorId}}','{{exportCommandId}}', filters)
});
function scenario(boundary) {
  const instructions = boundary
    ? '在《用例运行指南》打开本用例，选用 tiny-platform dev 后开始运行。沿用原环境的平台账号。用例自动准备 AUTO 导出，读取实际下载并比对本机验收快照的 ID、产品编码和状态。'
    : description;
  const step = (...args) => stepFor(boundary, instructions, ...args);
  const filters = boundary?.filters ?? {};
  return {name:boundary?.name ?? name, description:instructions, steps:[
    step('POST /login', '登录平台测试账号', 'start', 'identity', {check:() => {
      if (run.verifyAll && pm.response.code === 200) {
        pm.expect(pm.response.headers.get('Content-Type')).to.match(/^text\/html/i);
      } else {
        pm.response.to.have.status(302);
        pm.expect(pm.response.headers.get('Location')).to.match(/^(?:https?:\/\/[^/]+)?\/$/);
      }
      run.opened = true;
    }}),
    step('GET /sys/users/current', '确认平台操作者', 'identity', 'source', {check:principal}),
    step('GET /demo/export-usage', '核对已应用筛选和当前页', 'source', 'invalid', {before:filteredUrl,check:filterResult}),
    step('POST /export/prepare/async', '拒绝无效交付方式', 'invalid', null, {
      ...prepare('MANUAL', filters), check:() => {
        // The negative probe owns its command. Exercise AUTO independently even if the probe fails.
        run.command = pm.variables.replaceIn('{{$guid}}').toLowerCase();
        run.phase = 'prepare';
        save();
        pm.response.to.have.status(400);
      }
    }),
    step('POST /export/prepare/async', '按同一筛选准备 AUTO 导出', 'prepare',
      () => run.mode === 'SYNC' ? 'sync' : 'async', {...prepare('AUTO', filters),check:prepared}),
    step('POST /export/sync', '下载同步 XLSX', 'sync', 'finished', {before:commitBody,workbook:true}),
    step('POST /export/async', '受理本次后台任务', 'async', 'list', {before:commitBody,check:submitted}),
    step('GET /platform/export/tasks', '刷新列表并定位同一任务', 'list', 'detail', {helpers:[checkTask],check:listed}),
    step('GET /platform/export/tasks/{taskId}', '核对生成进度直至发布', 'detail', null, {before:taskUrl,helpers:[checkTask],check:progress}),
    step('GET /export/task/{taskId}/download', '下载已发布任务的 XLSX', 'published', 'delivery', {before:downloadUrl,workbook:true}),
    step('GET /platform/export/tasks/{taskId}', '读回已交付任务', 'delivery', null, {before:taskUrl,helpers:[checkTask],check:delivered}),
    step('POST /auth/logout', '注销本轮平台会话', 'logout', 'closed', {check:() => {
      if (run.verifyAll && pm.response.code === 200) {
        pm.expect(pm.response.headers.get('Content-Type')).to.match(/^text\/html/i);
      } else {
        pm.response.to.have.status(302);
        pm.expect(pm.response.headers.get('Location')).to.match(/\/login\?logout$/);
      }
      run.exportCompleted = run.phase === 'finished';
      run.opened = false;
    }}),
    step('GET /platform/export/tasks', '注销后拒绝读取任务', 'closed', 'complete',
      {check:() => {
        pm.response.to.have.status(401);
        pm.expect(run.exportCompleted, '本轮 XLSX 校验及后台交付回查必须先完成').to.eql(true);
      }})
  ]};
}

export const exportTestDataScenarios = [scenario(), ...boundaries.map(scenario)];
