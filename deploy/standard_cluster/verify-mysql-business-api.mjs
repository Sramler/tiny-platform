// Shared-cluster real Session/API acceptance. No direct scheduling database writes.
import assert from 'node:assert/strict';
export async function verifyMysqlBusiness({api, until, dataset}) {
  assert.match(dataset, /^e2e_unload_[a-z0-9]{8,40}$/);
  const catalogue = await api('/scheduling/executors?capabilities=true');
  const results = [];
  async function run(label, executor, params, expected, expectedStatus = 'SUCCESS') {
    assert(catalogue.some(handler => handler.id === executor), `Missing handler ${executor}`);
    const code = `${dataset}-${label}`;
    const existing = await api(`/scheduling/task/list?code=${encodeURIComponent(code)}&page=0&size=100`);
    assert(!existing.content.some(task => task.code === code), 'Existing evidence: use a new dataset, do not rerun blindly');
    const task = await api('/scheduling/task', 'POST', {code, name:`MySQL 验收 ${label}`, executor,
      params:JSON.stringify(params), enabled:true, scheduleType:'NONE', autoScheduleEnabled:false,
      blockStrategy:'WAIT', routeStrategy:'ROUND', timeoutSec:180, maxRetry:0});
    const instance = await api(`/scheduling/task/${task.id}/trigger`, 'POST');
    console.log(`RUN ${label} task=${task.id} instance=${instance.id} dataset=${dataset}`);
    const completed = await until(async () => {
      const page = await api(`/scheduling/task/${task.id}/runs?page=0&size=100`);
      const current = page.content.find(row => row.id === instance.id);
      return current && ['SUCCESS','FAILED','CANCELLED','SKIPPED'].includes(current.status) && current;
    }, `${label} terminal`, 210000);
    assert.equal(completed.status, expectedStatus, `${label}: ${completed.errorMessage || completed.status}`);
    if (expectedStatus === 'FAILED') {
      assert.match(completed.errorMessage || '', /VALIDATION_FAILED/, 'Invalid parameters must not become UNKNOWN');
      console.log(`PASS rejected before submit ${label} task=${task.id} instance=${instance.id}`);
      return completed;
    }
    const result = typeof completed.result === 'string' ? JSON.parse(completed.result) : completed.result;
    for (const [key, value] of Object.entries(expected || {})) assert.equal(result?.[key], value, `${label}.${key}`);
    results.push({label,taskId:task.id,instanceId:instance.id,worker:completed.routedWorkerId,status:completed.status,result});
    console.log(`PASS ${label} ${JSON.stringify(results.at(-1))}`);
    return completed;
  }
  await run('H01', 'http:mysqlHttpPrepare', {dataset}, {baselineRows:100,sourceEvents:24});
  await run('G01', 'grpc:mysqlGrpcIncrement', {dataset}, {rows:20});
  await run('G02-poll', 'grpc:mysqlGrpcFullPoll', {dataset}, {rows:100,amountCent:110000});
  await run('G02-callback', 'grpc:mysqlGrpcFullCallback', {dataset}, {rows:100,amountCent:110000});
  const exported = await run('S02', 'shell:mysqlFullExportSshPoll', {dataset}, {rows:100});
  const delivery = {dataset, exportInstanceId:exported.id, exportAttempt:exported.attemptNo};
  const expectedDelivery = {rows:100,sha256:JSON.parse(exported.result).sha256};
  const poll = await run('H02-poll', 'http:mysqlHttpDeliveryPoll', delivery, expectedDelivery);
  const callback = await run('H02-callback', 'http:mysqlHttpDeliveryCallback', delivery, expectedDelivery);
  assert.equal(JSON.parse(poll.result).receiptId, JSON.parse(callback.result).receiptId, 'Duplicate delivery must reuse receipt');
  await run('H01-invalid', 'http:mysqlHttpPrepare', {dataset,sql:'SELECT 1'}, {}, 'FAILED');
  console.log(`PASS seven real task executions; retained dataset=${dataset}; validate database and SSH artifact separately`);
}

export async function verifyMysqlChain({api, until, dataset}) {
  assert.match(dataset, /^e2e_unload_[a-z0-9]{8,40}$/);
  const nodes = [];
  for (const label of ['H01','G01','G02-poll','S02','H02-callback']) {
    const code = `${dataset}-${label}`;
    const page = await api(`/scheduling/task/list?code=${encodeURIComponent(code)}&page=0&size=100`);
    const matches = page.content.filter(task => task.code === code);
    assert.equal(matches.length, 1, 'Exactly one dedicated task required');
    assert.equal(matches[0].autoScheduleEnabled, false);
    // Delivery uses a dedicated chain task so individual task defaults cannot inject an old export identity.
    const task = label === 'H02-callback' ? await api('/scheduling/task','POST',{
      code:`${dataset}-chain-delivery-${Date.now()}`,name:'MySQL 链内自动交付',executor:'http:mysqlHttpDeliveryCallback',
      params:JSON.stringify({dataset,exportNodeCode:'S02'}),enabled:true,scheduleType:'NONE',autoScheduleEnabled:false,
      blockStrategy:'WAIT',routeStrategy:'ROUND',timeoutSec:180,maxRetry:0}) : matches[0];
    nodes.push({nodeCode:label,nodeType:'TASK',name:label,taskId:task.id});
  }
  const chain = await api('/scheduling/chain','POST', {code:`${dataset}-serial-${Date.now()}`,
    name:'MySQL 真实串行边界验收',enabled:true,parameterStrategy:'NONE'});
  const definition = JSON.stringify({controlFlow:{version:1,start:{x:40,y:160},end:{x:1000,y:160},edges:[
    {fromNodeCode:'__chain_start__',toNodeCode:'H01'}, {fromNodeCode:'H02-callback',toNodeCode:'__chain_end__'}]}});
  const version = await api(`/scheduling/chain/${chain.id}/version`,'POST',{status:'ACTIVE',definition,
    graphNodes:nodes,graphEdges:nodes.slice(1).map((node,i)=>({fromNodeCode:nodes[i].nodeCode,toNodeCode:node.nodeCode}))});
  const run = await api(`/scheduling/chain/${chain.id}/trigger`,'POST');
  const prefix = `/scheduling/chain/${chain.id}/run/${run.id}`;
  console.log(`RUN serial chain=${chain.id} version=${version.id} run=${run.id}`);
  const terminal = await until(async()=> {
    const current = await api(prefix);
    return ['SUCCESS','FAILED','PARTIAL_FAILED','CANCELLED'].includes(current.status) && current;
  }, 'MySQL serial chain', 240000);
  const instances = await api(`${prefix}/nodes`);
  console.log(JSON.stringify({chainId:chain.id,runId:run.id,status:terminal.status,nodes:instances.map(n=>({id:n.id,node:n.nodeCode,status:n.status,error:n.errorMessage}))}));
  assert.equal(terminal.status,'SUCCESS','Real chain execution must succeed, not just individual tasks');
  assert(instances.filter(n=>n.nodeType==='TASK').every(n=>n.status==='SUCCESS'));
}
