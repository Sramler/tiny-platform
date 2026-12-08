import { createHash } from 'node:crypto';
import { exportFlowFixtureRuntime } from './export-flow-fixture.mjs';
import { verifyExportWorkbook } from './export-test-data-xlsx.mjs';

const runtimeSource = exportFlowFixtureRuntime.toString();
const workbookSource = verifyExportWorkbook.toString();

const requestUrl = path => ({
  raw: '{{baseUrl}}' + path,
  host: ['{{baseUrl}}'],
  path: path.split('/').filter(Boolean),
});

function stableId(name) {
  const hex = createHash('sha1').update('tiny-platform-export-flow/' + name).digest('hex').slice(0, 32);
  return `${hex.slice(0,8)}-${hex.slice(8,12)}-5${hex.slice(13,16)}-${((parseInt(hex[16],16)&3)|8).toString(16)}${hex.slice(17,20)}-${hex.slice(20)}`;
}

function script(listen, code) {
  return {listen, script:{type:'text/javascript',exec:code.split('\n')}};
}

const common = String.raw`
const FLOW_ORIGIN = pm.variables.replaceIn('{{baseUrl}}').replace(/\/$/, '');
const FLOW_ENVIRONMENT = pm.environment.name;
const FLOW_EXPECTED_ENVIRONMENT = 'tiny-platform dev';
const FLOW_UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

function flowCheck(condition, message) { if (!condition) throw new Error(message); }
function flowIsApprovedLocation(value,path) {
  if (typeof value !== 'string' || !value) return false;
  try {
    const target = new URL(value,FLOW_ORIGIN);
    const approvedOrigin = target.origin === FLOW_ORIGIN
      || target.protocol === 'http:' && ['localhost','127.0.0.1'].includes(target.hostname) && target.port === '5173';
    return approvedOrigin && target.pathname === path;
  } catch { return false; }
}
function flowTarget() {
  flowCheck(FLOW_ENVIRONMENT === FLOW_EXPECTED_ENVIRONMENT, 'Select the tiny-platform dev environment.');
  let url;
  try { url = new URL(FLOW_ORIGIN); } catch { throw new Error('Invalid baseUrl.'); }
  flowCheck(url.protocol === 'http:' && ['localhost','127.0.0.1','[::1]'].includes(url.hostname)
    && url.port === '9000' && url.pathname === '/' && !url.username && !url.password && !url.search && !url.hash,
    'Export Flow writes are restricted to http://localhost:9000.');
}
function flowCookie(session) {
  return ['postmanExportFlow=1', ...Object.entries(session.cookies).map(([key,value]) => key + '=' + value)].join('; ');
}
function flowRemember(session, response) {
  for (const header of response.headers.all()) {
    if (header.key.toLowerCase() !== 'set-cookie') continue;
    const pair = header.value.split(';',1)[0];
    const index = pair.indexOf('=');
    if (index < 1) continue;
    const key = pair.slice(0,index), value = pair.slice(index+1);
    if (value) session.cookies[key] = value; else delete session.cookies[key];
  }
}
function flowHeaders(session, headers = {}) {
  return {Accept:'application/json', Cookie:flowCookie(session), ...headers};
}
async function flowSend(session, method, path, {body,form,headers = {},followRedirects} = {}) {
  const options = {url:FLOW_ORIGIN + path,method,header:flowHeaders(session,headers)};
  if (body !== undefined) {
    options.header['Content-Type'] = options.header['Content-Type'] || 'application/json';
    options.body = {mode:'raw',raw:JSON.stringify(body)};
  }
  if (form !== undefined) options.body = {mode:'urlencoded',urlencoded:Object.entries(form).map(([key,value]) => ({key,value}))};
  if (followRedirects === false) options.followRedirects = false;
  const response = await pm.sendRequest(options);
  flowRemember(session,response);
  return response;
}
function flowFormToken(response) {
  flowCheck(response.code === 200, 'Could not obtain CSRF for the local platform session.');
  const csrf = response.json();
  flowCheck(typeof csrf.headerName === 'string' && typeof csrf.token === 'string' && csrf.token,
    'The local CSRF response is invalid.');
  return {[csrf.headerName]:csrf.token};
}
async function flowOpenSession() {
  flowTarget();
  const username = pm.environment.get('username'), password = pm.environment.get('password');
  flowCheck(typeof username === 'string' && username.length > 0 && typeof password === 'string' && password.length > 0,
    'Fill the local username and password environment values.');
  const session = {cookies:{}};
  let opened = false;
  try {
    const initialCsrf = flowFormToken(await flowSend(session,'GET','/csrf'));
    const login = await flowSend(session,'POST','/login',{
      form:{username,password}, headers:{...initialCsrf,'Content-Type':'application/x-www-form-urlencoded',
        Accept:'text/html','Sec-Fetch-Dest':'document'}, followRedirects:false,
    });
    opened = login.code >= 200 && login.code < 400;
    const location = login.headers.get('Location') || '';
    const home = flowIsApprovedLocation(location,'/');
    const html = login.code === 200 && /text\/html/i.test(login.headers.get('Content-Type') || '');
    flowCheck(login.code === 302 && home || html, 'Platform login did not complete.');
    const current = await flowSend(session,'GET','/sys/users/current');
    flowCheck(current.code === 200, 'Could not read the authenticated platform identity.');
    const user = current.json();
    const actorId = String(user.userId ?? user.id ?? '');
    flowCheck(user.username === username && /^[1-9][0-9]*$/.test(actorId)
      && user.activeScopeType === 'PLATFORM' && user.activeScopeId == null,
      'The configured account is not an active PLATFORM identity.');
    const csrf = flowFormToken(await flowSend(session,'GET','/csrf'));
    return {origin:FLOW_ORIGIN,session,actorId,scopeType:'PLATFORM',scopeId:null,csrf};
  } catch (error) {
    let failure = error;
    if (opened) { try { await flowFinish({origin:FLOW_ORIGIN,session}); }
      catch (logoutError) { failure = new Error((error.message || 'login failed') + '; logout failed: ' + logoutError.message); } }
    throw failure;
  }
}
function flowAttachSession(context) {
  pm.request.headers.upsert({key:'Cookie',value:flowCookie(context.session)});
  for (const [key,value] of Object.entries(context.csrf)) pm.request.headers.upsert({key,value});
}
function flowSessionFromRequest() {
  const cookie = pm.request.headers.get('Cookie') || '';
  const session = {cookies:{}};
  for (const pair of cookie.split(';').map(value => value.trim())) {
    const index = pair.indexOf('=');
    if (index > 0 && pair.slice(0,index) !== 'postmanExportFlow') session.cookies[pair.slice(0,index)] = pair.slice(index+1);
  }
  flowCheck(Object.keys(session.cookies).length > 0, 'The request session cookie is unavailable for cleanup.');
  return {origin:FLOW_ORIGIN,session};
}
async function flowCurrent(context) {
  const response = await flowSend(context.session,'GET','/sys/users/current');
  flowCheck(response.code === 200, 'Could not recheck the platform identity.');
  const user = response.json();
  const actorId = String(user.userId ?? user.id ?? '');
  flowCheck(/^[1-9][0-9]*$/.test(actorId) && user.activeScopeType === 'PLATFORM' && user.activeScopeId == null,
    'The request session is not PLATFORM scoped.');
  return {actorId,scopeType:'PLATFORM',scopeId:null};
}
async function flowLogout(context) {
  const originalSessionCookie = flowCookie(context.session);
  const csrf = flowFormToken(await flowSend(context.session,'GET','/csrf'));
  const result = await flowSend(context.session,'POST','/auth/logout',{
    headers:{...csrf,Accept:'text/html','Sec-Fetch-Dest':'document'},followRedirects:false,
  });
  const location = result.headers.get('Location') || '';
  const loggedOut = flowIsApprovedLocation(location,'/login') && new URL(location,FLOW_ORIGIN).search === '?logout';
  const html = result.code === 200 && /text\/html/i.test(result.headers.get('Content-Type') || '');
  flowCheck(result.code === 302 && loggedOut || html,'Could not formally log out the temporary Flow session.');
  const protectedRead = await pm.sendRequest({url:FLOW_ORIGIN + '/sys/users/current',method:'GET',header:{
    Accept:'application/json',Cookie:originalSessionCookie,
  },followRedirects:false});
  flowCheck(protectedRead.code === 401,'Logged-out session can still access the protected current-user endpoint.');
}
async function flowFixtureRequest(context, request) {
  const url = new URL(request.url);
  flowCheck(url.origin === context.origin, 'Fixture helper attempted a non-same-origin request.');
  const response = await flowSend(context.session,request.method,url.pathname + url.search,{
    headers:request.headers || {}, body:request.body,
  });
  let body;
  try { body = response.json(); } catch { body = response.text(); }
  return {status:response.code,body};
}
async function flowCleanupFixture(context, exportCommandId, rowCount, fixture, requireAllRows = false) {
  const commandId = flowGenerationCommandId(exportCommandId);
  const reservationResponse = await flowFixtureRequest(context,{
    method:'GET',url:context.origin + '/demo/export-usage/reserve/generate/' + commandId,
  });
  flowCheck(reservationResponse.status === 200 && reservationResponse.body?.plan,
    'Could not read this run’s generation reservation for cleanup.');
  const plan = reservationResponse.body.plan;
  flowCheck(plan.commandId === commandId && plan.productCode === 'DEMO-' + commandId
    && String(plan.expectedRows) === String(rowCount), 'Generation plan does not match the Flow run.');
  const reservedFixture = {commandId,jobId:plan.jobId,productCode:plan.productCode,rowCount:Number(plan.expectedRows),
    firstRowId:plan.firstRowId,lastRowId:plan.lastRowId};
  if (fixture) {
    for (const key of ['commandId','jobId','productCode','rowCount','firstRowId','lastRowId']) {
      if (fixture[key] !== undefined && String(fixture[key]) !== String(reservedFixture[key])) {
        throw new Error('Fixture cleanup identity differs from its server reservation: ' + key);
      }
    }
  }
  fixture = reservedFixture;
  const result = await exportFlowFixtureRuntime('cleanup',{
    baseUrl:context.origin,environmentName:FLOW_ENVIRONMENT,allowWrites:true,actorId:context.actorId,
    scopeType:context.scopeType,scopeId:context.scopeId,commandId,rowCount:Number(rowCount),fixture,
    request:request => flowFixtureRequest(context,request),
  });
  flowCheck(result.remainingRows === 0, 'Fixture cleanup did not verify zero remaining rows.');
  if (requireAllRows) flowCheck(result.deletedRows === Number(rowCount),
    'Batch deletion did not remove exactly the rows exported by this run.');
  return result;
}
async function flowFinish(context) { await flowLogout(context); }
async function flowCloseRequest() {
  const context = flowSessionFromRequest();
  await flowFinish(context);
}
function flowGuid() { return pm.variables.replaceIn('{{$guid}}').toLowerCase(); }
function flowJsonInput(name) {
  const value = pm.variables.replaceIn('{{' + name + '}}');
  flowCheck(value !== '{{' + name + '}}' && value !== '', 'Connect the Flow input ' + name + '.');
  return value;
}
function flowCheckUuid(value,name) { flowCheck(FLOW_UUID.test(value || ''),name + ' must be a lowercase UUID.'); }
function flowGenerationCommandId(exportCommandId) {
  flowCheckUuid(exportCommandId,'Export commandId');
  // The Flow passes only the export ID between steps. Derive a distinct UUID
  // for generation because both operations persist delegated command IDs.
  const lastDigit = Number.parseInt(exportCommandId.slice(-1),16);
  return exportCommandId.slice(0,-1) + (lastDigit ^ 1).toString(16);
}
async function flowReadFixture(context,exportCommandId,rowCount) {
  const commandId = flowGenerationCommandId(exportCommandId);
  const response = await flowFixtureRequest(context,{
    method:'GET',url:context.origin + '/demo/export-usage/reserve/generate/' + commandId,
  });
  const plan = response.body?.plan;
  flowCheck(response.status === 200 && plan?.commandId === commandId
    && plan.productCode === 'DEMO-' + commandId && Number(plan.expectedRows) === Number(rowCount)
    && FLOW_UUID.test(plan.jobId || '') && /^[1-9][0-9]*$/.test(plan.firstRowId || '')
    && /^[1-9][0-9]*$/.test(plan.lastRowId || '')
    && BigInt(plan.lastRowId)-BigInt(plan.firstRowId)+1n === BigInt(rowCount),
    'Generation reservation does not match this Flow command and row count.');
  const fixture = {commandId,jobId:plan.jobId,productCode:plan.productCode,rowCount:Number(rowCount),
    firstRowId:plan.firstRowId,lastRowId:plan.lastRowId};
  const sample = [], seen = new Set();
  for (let page = 0; page < Math.ceil(rowCount / 100); page++) {
    const url = context.origin + '/demo/export-usage?page=' + page + '&size=100&productCode=' + encodeURIComponent(fixture.productCode);
    const listed = await flowFixtureRequest(context,{method:'GET',url});
    flowCheck(listed.status === 200 && Number(listed.body.total) === Number(rowCount)
      && Array.isArray(listed.body.rows) && listed.body.rows.length === Math.min(100,rowCount-page*100),
      'Generated fixture list is incomplete or has an unexpected total (HTTP ' + listed.status + ').');
    for (const row of listed.body.rows) {
      const id = String(row.id);
      flowCheck(/^[1-9][0-9]*$/.test(id) && !seen.has(id)
        && BigInt(id) >= BigInt(fixture.firstRowId) && BigInt(id) <= BigInt(fixture.lastRowId)
        && row.definition?.productCode === fixture.productCode && row.definition?.status === 'OK'
        && row.recordTenantId == null,'Generated fixture row is outside its reserved PLATFORM range.');
      seen.add(id); sample.push({id,productCode:row.definition.productCode,status:row.definition.status});
    }
  }
  flowCheck(sample.length === Number(rowCount),'Generated fixture sample does not contain every expected row.');
  return {fixture,sample};
}
function flowCheckWorkbook(rowCount,productCode,mode,commandId,taskId,sample) {
  const keepAlive = setInterval(() => {},1000);
  return verifyExportWorkbook({expectedRows:Number(rowCount),filters:{productCode},sample,verifyAll:false,
    mode,command:commandId,task:taskId}).finally(() => clearInterval(keepAlive));
}
async function flowAwaitDelivered(context,taskId) {
  for (let attempt = 0; attempt < 10; attempt++) {
    const response = await flowSend(context.session,'GET','/platform/export/tasks/' + taskId);
    flowCheck(response.code === 200,'Could not read the delivered export task.');
    const task = response.json();
    flowCheck(task.taskId === taskId && task.id === taskId,'Delivered task ID changed.');
    if (task.status === 'DELIVERED') return task;
    flowCheck(task.status === 'PUBLISHED','Export task left PUBLISHED before delivery was recorded.');
    await new Promise(resolve => setTimeout(resolve,1000));
  }
  throw new Error('The downloaded async task did not reach DELIVERED within ten reads.');
}
`;

function wrappedBefore(body,{fixtureRuntime=false}={}) {
  const source = common + (fixtureRuntime ? '\n' + runtimeSource : '');
  return `${source}\n(async () => {\n  let context;\n  let fixture;\n  try {\n    context = await flowOpenSession();\n    flowAttachSession(context);\n${body.split('\n').map(line=>'    '+line).join('\n')}\n  } catch (error) {\n    let failure = error;\n    if (fixture && context) { try { await exportFlowFixtureRuntime('cleanup',{\n      baseUrl:context.origin,environmentName:FLOW_ENVIRONMENT,allowWrites:true,actorId:context.actorId,\n      scopeType:context.scopeType,scopeId:null,commandId:fixture.commandId,rowCount:fixture.rowCount,fixture,\n      request:request => flowFixtureRequest(context,request),\n    }); } catch (cleanupError) { failure = new Error((error.message || 'setup failed') + '; fixture cleanup failed: ' + cleanupError.message); } }\n    if (context) { try { await flowFinish(context); } catch (logoutError) { failure = new Error((failure.message || 'setup failed') + '; logout failed: ' + logoutError.message); } }\n    pm.execution.skipRequest();\n    throw new Error('Flow request preparation failed: ' + (failure && failure.message ? failure.message : 'unknown error'));\n  }\n})();`;
}

function wrappedAfter(body,{fixtureRuntime=false,workbook=false}={}) {
  const source = common + (fixtureRuntime ? '\n' + runtimeSource : '')
    + (workbook ? '\n' + workbookSource : '');
  return `${source}\npm.test('Flow request assertions and cleanup', done => {\n  (async () => {\n    let failure;\n    try {\n${body.split('\n').map(line=>'      '+line).join('\n')}\n    } catch (error) { failure = error; }\n    try { await flowCloseRequest(); } catch (error) { failure = failure ? new Error(failure.message + '; logout failed: ' + error.message) : error; }\n    if (failure) done(failure); else done();\n  })();\n});`;
}

function requestItem({name,description,method,path,headers=[],body,pre,post}) {
  const request = {method,header:headers.map(([key,value,description]) => ({key,value,...(description?{description}:{}),type:'text'})),
    url:requestUrl(path),auth:{type:'noauth'}};
  if (body !== undefined) request.body = {mode:'raw',raw:JSON.stringify(body,null,2),options:{raw:{language:'json'}}};
  return {id:stableId(name),name,description,request,protocolProfileBehavior:{followRedirects:false},
    event:[script('prerequest',pre),script('test',post)]};
}

const prepareBefore = wrappedBefore(String.raw`
const rowCount = Number(pm.variables.replaceIn('{{expectedRows}}'));
flowCheck([100,101].includes(rowCount),'Flow scenario expectedRows must be exactly 100 or 101.');
const exportCommandId = flowGuid();
const commandId = flowGenerationCommandId(exportCommandId);
const firstDate = new Date().toISOString().slice(0,10);
const expiresAt = new Date(Date.now() + 14 * 60 * 1000).toISOString();
fixture = {commandId,rowCount,productCode:'DEMO-' + commandId};
fixture = await exportFlowFixtureRuntime('create',{
  baseUrl:FLOW_ORIGIN,environmentName:FLOW_ENVIRONMENT,allowWrites:true,actorId:context.actorId,
  scopeType:'PLATFORM',scopeId:null,rowCount,commandId,expiresAt,
  firstDate,
  request:request => flowFixtureRequest(context,request),
});
flowCheck(fixture.commandId === commandId && fixture.rowCount === rowCount && fixture.productCode === 'DEMO-' + commandId,
  'Fixture helper returned a different command, size, or product code.');
const pageSize = 100, allIds = new Set();
for (let page = 0; page < Math.ceil(rowCount / pageSize); page++) {
  const query = '?page=' + page + '&size=' + pageSize + '&productCode=' + encodeURIComponent(fixture.productCode);
  const response = await flowSend(context.session,'GET','/demo/export-usage' + query);
  flowCheck(response.code === 200,'The formal export source list did not return HTTP 200.');
  const result = response.json();
  flowCheck(Number(result.total) === rowCount && Array.isArray(result.rows)
    && result.rows.length === Math.min(pageSize,rowCount-page*pageSize),
    'Formal export source total or page length does not equal expectedRows.');
  for (const row of result.rows) {
    flowCheck(/^[1-9][0-9]*$/.test(String(row.id)) && !allIds.has(String(row.id))
      && row.definition?.productCode === fixture.productCode && row.definition?.status === 'OK'
      && row.recordTenantId == null && BigInt(row.id) >= BigInt(fixture.firstRowId)
      && BigInt(row.id) <= BigInt(fixture.lastRowId),
      'Formal export source row is duplicated or outside the generated PLATFORM fixture.');
    allIds.add(String(row.id));
  }
}
flowCheck(allIds.size === rowCount,'Formal export source did not contain every generated row.');
pm.request.body.update({mode:'raw',raw:JSON.stringify({
  delivery:'AUTO',commandId:exportCommandId,expectedActorId:context.actorId,expectedScopeType:'PLATFORM',expectedScopeId:null,
  request:{fileName:'demo_export_usage',pageSize:5000,sheets:[{
    name:'导出测试数据',dataset:'demo_export_usage',filters:{productCode:fixture.productCode},
    columns:[['ID','id'],['产品编码','productCode'],['状态','status']].map(([title,field])=>({title,field,children:[],metadata:{}})),
    aggregate:null,options:{},
  }]},
})});
`,{fixtureRuntime:true});

const prepareAfter = wrappedAfter(String.raw`
const expectedRows = Number(pm.variables.replaceIn('{{expectedRows}}'));
let validationError;
const body = JSON.parse(pm.request.body.raw), commandId = body.commandId;
try {
  pm.response.to.have.status(200);
  const receipt = pm.response.json();
  flowCheckUuid(receipt.commandId,'Export commandId');
  flowCheck(receipt.commandId === commandId,'Export prepare response commandId differs from the generated fixture.');
  flowCheck(receipt.mode === (expectedRows === 100 ? 'SYNC' : 'ASYNC'),
    'AUTO routing must be SYNC for 100 rows and ASYNC for 101 rows.');
  flowCheck(receipt.previewId && FLOW_UUID.test(receipt.previewId),'Export prepare response has no previewId.');
  flowCheck(receipt.inputHash && /^[0-9a-f]{64}$/.test(receipt.inputHash)
    && receipt.sourceHash && /^[0-9a-f]{64}$/.test(receipt.sourceHash),'Export prepare response hashes are invalid.');
  flowCheck(Number.isFinite(Date.parse(receipt.expiresAt)) && Date.parse(receipt.expiresAt) > Date.now(),
    'Export preparation is already expired.');
} catch (error) { validationError = error; }
if (validationError) {
  if (pm.response.code === 202) {
    throw new Error(validationError.message + '; async task was accepted, so fixture rows are retained for safe task completion.');
  }
  const context = flowSessionFromRequest();
  try { const identity = await flowCurrent(context); await flowCleanupFixture({...context,...identity},commandId,expectedRows); }
  catch (error) { validationError = new Error(validationError.message + '; fixture cleanup failed: ' + error.message); }
  throw validationError;
}
`,{fixtureRuntime:true});

const syncBefore = wrappedBefore(String.raw`
const commandId = flowJsonInput('commandId'), previewId = flowJsonInput('previewId');
flowCheckUuid(commandId,'Export commandId'); flowCheckUuid(previewId,'Export previewId');
fixture = (await flowReadFixture(context,commandId,100)).fixture;
pm.request.body.update({mode:'raw',raw:JSON.stringify({commandId,previewId})});
`,{fixtureRuntime:true});
const syncAfter = wrappedAfter(String.raw`
let validationError;
const context = flowSessionFromRequest();
let inspected;
try {
  const commandId = flowJsonInput('commandId');
  inspected = await flowReadFixture(context,commandId,100);
  await flowCheckWorkbook(100,inspected.fixture.productCode,'SYNC',commandId,null,inspected.sample);
} catch (error) { validationError = error; }
try {
  const identity = await flowCurrent(context);
  const commandId = flowJsonInput('commandId');
  await flowCleanupFixture({...context,...identity},commandId,100,inspected?.fixture,!validationError);
} catch (error) { validationError = validationError ? new Error(validationError.message + '; cleanup failed: ' + error.message) : error; }
if (validationError) throw validationError;
`,{fixtureRuntime:true,workbook:true});

const submitBefore = wrappedBefore(String.raw`
const commandId = flowJsonInput('commandId'), previewId = flowJsonInput('previewId');
flowCheckUuid(commandId,'Export commandId'); flowCheckUuid(previewId,'Export previewId');
fixture = (await flowReadFixture(context,commandId,101)).fixture;
pm.request.body.update({mode:'raw',raw:JSON.stringify({commandId,previewId})});
`,{fixtureRuntime:true});
const submitAfter = wrappedAfter(String.raw`
const commandId = flowJsonInput('commandId');
let validationError;
try {
  pm.response.to.have.status(202);
  const receipt = pm.response.json();
  flowCheckUuid(receipt.taskId,'Export taskId');
  flowCheck(receipt.status === 'PENDING' && receipt.scopeType === 'PLATFORM' && receipt.scopeId == null,
    'Async receipt scope or initial status does not match this platform Flow.');
  const context = flowSessionFromRequest();
  const identity = await flowCurrent(context);
  flowCheck(String(receipt.subjectId) === identity.actorId,'Async receipt belongs to a different platform actor.');
  flowCheck(pm.response.headers.get('Location') === '/platform/export/tasks/' + receipt.taskId,
    'Async receipt Location does not match taskId.');
} catch (error) { validationError = error; }
if (validationError) {
  if (pm.response.code === 202 || pm.response.code >= 500) {
    throw new Error(validationError.message + '; task acceptance may have occurred, so fixture rows were retained.');
  }
  const context = flowSessionFromRequest();
  try { const identity = await flowCurrent(context); await flowCleanupFixture({...context,...identity},commandId,101); }
  catch (error) { validationError = new Error(validationError.message + '; fixture cleanup failed: ' + error.message); }
  throw validationError;
}
`,{fixtureRuntime:true});

const waitBefore = wrappedBefore(String.raw`
const taskId = flowJsonInput('taskId');
const commandId = flowJsonInput('commandId');
flowCheckUuid(taskId,'Export taskId'); flowCheckUuid(commandId,'Export commandId');
const ownedFixture = (await flowReadFixture(context,commandId,101)).fixture;
let finalStatus;
for (let attempt = 0; attempt < 180; attempt++) {
  const response = await flowSend(context.session,'GET','/platform/export/tasks/' + taskId);
  flowCheck(response.code === 200,'Export task progress read did not return HTTP 200.');
  const task = response.json();
  flowCheck(task.taskId === taskId && task.id === taskId && task.sheetCount === 1
    && /^(0|[1-9][0-9]*)$/.test(String(task.processedRows)),
    'Export task status does not match the submitted task.');
  flowCheck(Number(task.processedRows) <= 101,'Export task exceeded the Flow row limit.');
  if (task.status === 'PUBLISHED') {
    fixture = ownedFixture;
    flowCheck(task.progress === 100 && String(task.totalRows) === '101'
      && String(task.processedRows) === '101','Published async task does not contain exactly 101 rows.');
    finalStatus = task;
    break;
  }
  if (task.status === 'FAILED' || task.status === 'CANCELLED' || task.status === 'EXPIRED') {
    fixture = ownedFixture;
    throw new Error('Async export ended as ' + task.status + '; compensating fixture cleanup will run.');
  }
  flowCheck(['PENDING','RUNNING'].includes(task.status),'Async export ended before publish: ' + task.status);
  await new Promise(resolve => setTimeout(resolve,2000));
}
if (!finalStatus) {
  fixture = null;
  throw new Error('Async export is still active after six minutes; fixture retained to avoid racing its reader.');
}
pm.request.url.update(FLOW_ORIGIN + '/platform/export/tasks/' + taskId);
`,{fixtureRuntime:true});
const waitAfter = wrappedAfter(String.raw`
const taskId = flowJsonInput('taskId');
pm.response.to.have.status(200);
const task = pm.response.json();
flowCheck(task.taskId === taskId && task.id === taskId && task.status === 'PUBLISHED'
  && task.progress === 100 && String(task.totalRows) === '101' && String(task.processedRows) === '101',
  'The final async progress response is not the published 101-row task; fixture rows were retained.');
`);

function downloadAsyncBefore() {
  return wrappedBefore(String.raw`
const taskId = flowJsonInput('taskId'), commandId = flowJsonInput('commandId');
flowCheckUuid(taskId,'Export taskId'); flowCheckUuid(commandId,'Export commandId');
fixture = (await flowReadFixture(context,commandId,101)).fixture;
pm.request.url.update(FLOW_ORIGIN + '/export/task/' + taskId + '/download');
`,{fixtureRuntime:true});
}
function downloadAsyncAfter() {
  return wrappedAfter(String.raw`
const context = flowSessionFromRequest();
const taskId = flowJsonInput('taskId'), commandId = flowJsonInput('commandId');
const identity = await flowCurrent(context);
const inspected = await flowReadFixture({...context,...identity},commandId,101);
await flowCheckWorkbook(101,inspected.fixture.productCode,'ASYNC',commandId,taskId,inspected.sample);
await flowAwaitDelivered(context,taskId);
await flowCleanupFixture({...context,...identity},commandId,101,inspected.fixture,true);
`,{fixtureRuntime:true,workbook:true});
}

export const exportFlowRequestNames = [
  'Flow 1. 准备 AUTO 导出与 100/101 行夹具',
  'Flow 2. 下载 100 行同步 XLSX 并清理',
  'Flow 3. 提交 101 行后台导出',
  'Flow 4. 等待 101 行任务发布',
  'Flow 5. 下载 101 行异步 XLSX 并清理',
];
export const exportFlowRequestFolderName = '用例 · 100/101 行 AUTO 导出 Flow';

export function createExportFlowRequests() {
  return [
    requestItem({name:exportFlowRequestNames[0],method:'POST',path:'/export/prepare/async',
      description:'Flow block request. Flow input `expectedRows` is limited to 100 or 101. Each execution generates a new export command UUID and derives a separate generation UUID to identify its own rows. The pre-request script requires `tiny-platform dev`, localhost:9000, and 100/101 scenario input; it logs in with local environment credentials, confirms PLATFORM scope, creates and validates the exact generation fixture, then submits this AUTO prepare request. Outputs: body.commandId (export command), body.previewId, body.mode.',
      headers:[['Content-Type','application/json'],['Accept','application/json'],['X-Flow-Expected-Rows','{{expectedRows}}','Postman Flow input port: 100 or 101']],
      body:{delivery:'AUTO',commandId:'',expectedActorId:'',expectedScopeType:'PLATFORM',expectedScopeId:null,request:{fileName:'demo_export_usage',pageSize:5000,sheets:[]}},
      pre:prepareBefore,post:prepareAfter}),
    requestItem({name:exportFlowRequestNames[1],method:'POST',path:'/export/sync',
      description:'Flow block request for the 100-row branch. Inputs: body.commandId and body.previewId from Flow 1. Downloads and verifies one-sheet XLSX with exactly 100 unique rows, the matching DEMO productCode, and the expected three columns; then compensates the generated rows and formally logs out.',
      headers:[['Content-Type','application/json'],['Accept','application/vnd.openxmlformats-officedocument.spreadsheetml.sheet']],
      body:{commandId:'{{commandId}}',previewId:'{{previewId}}'},pre:syncBefore,post:syncAfter}),
    requestItem({name:exportFlowRequestNames[2],method:'POST',path:'/export/async',
      description:'Flow block request for the 101-row branch. Inputs: body.commandId and body.previewId from Flow 1. Asserts HTTP 202, the same commandId, PLATFORM scope, and the Location/taskId correspondence. Output: body.taskId.',
      headers:[['Content-Type','application/json'],['Accept','application/json']],
      body:{commandId:'{{commandId}}',previewId:'{{previewId}}'},pre:submitBefore,post:submitAfter}),
    requestItem({name:exportFlowRequestNames[3],method:'GET',path:'/platform/export/tasks/{{taskId}}',
      description:'Flow block request for the 101-row branch. Input: body.taskId from Flow 3. Pre-request polls this exact task until first PUBLISHED within a bounded six-minute window; the response and test confirm 101 processed/total rows.',
      headers:[['Accept','application/json'],['X-Flow-Command-Id','{{commandId}}','Postman Flow input port: body.commandId from Flow 1']],pre:waitBefore,post:waitAfter}),
    requestItem({name:exportFlowRequestNames[4],method:'GET',path:'/export/task/{{taskId}}/download',
      description:'Flow block request for the 101-row branch. Inputs: taskId from Flow 3 and the export commandId from Flow 1. Verifies the XLSX has exactly 101 unique rows matching the generation fixture and the selected three columns; then logically deletes the fixture rows and logs out.',
      headers:[['Accept','application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'],
        ['X-Flow-Command-Id','{{commandId}}','Postman Flow input port: body.commandId from Flow 1']],
      pre:downloadAsyncBefore(),post:downloadAsyncAfter()}),
  ];
}

export function createExportFlowRequestCollection() {
  return {info:{name:'tiny-platform export flow requests',schema:'https://schema.getpostman.com/json/collection/v2.1.0/collection.json'},
    item:createExportFlowRequests()};
}
