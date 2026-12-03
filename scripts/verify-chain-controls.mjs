// Shared-environment real-link. Real Session, APIs, workers and MySQL; no request mocks.
// Own UUID fixtures only. Refuse cleanup while execution is still active.
import { chromium, expect } from '../tiny-platform-ui/node_modules/@playwright/test/index.mjs'
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { mkdir, writeFile } from 'node:fs/promises'
import assert from 'node:assert/strict'
const keep=process.argv.includes('--keep-examples')
const base='http://localhost:5173', prefix=`${keep?'demo_chain':'e2e_chain_control'}_${randomUUID().slice(0,8)}`
const examples=[],runs=[]
const scenarios={
  payment_child:['Demo 子链｜异步结果计算','模拟异步任务：17 + 25 = 42，等待结果后结束；不调用真实付款服务。'],
  approved:['Demo 01｜条件命中调用子链','校验结果 sum=42 → 异步子链 → 汇合 → 收尾。预期 SUCCESS，其他两条分支 SKIPPED。'],
  review:['Demo 02｜默认分支复核','校验结果 sum=26 → 默认复核任务 → 汇合 → 收尾。预期 SUCCESS，不启动子运行。'],
  failure:['Demo 03｜失败分支处理','校验任务故意失败 → 异常处理子链 → 汇合 → 收尾。预期 PARTIAL_FAILED，保留原始失败事实。'],
  slow_child:['Demo 子链｜慢速异步计算','等待约 10 秒异步结果，用于取消和超时场景；不产生外部业务副作用。'],
  cancel:['Demo 04｜取消父子运行','执行一次后在运行历史停止父运行，观察子运行取消与实际退出。验收记录预期 CANCELLED；不手动停止则正常结束。'],
  timeout:['Demo 05｜子链等待超时','子链等待上限 2 秒，小于模拟异步完成时间；请求取消并确认退出，预期 FAILED。'],
}
assert.ok(process.argv[2] && process.env.E2E_DB_PASSWORD, 'Real authentication state and cleanup credentials required')
const browser=await chromium.launch({headless:true})
const context=await browser.newContext({storageState:process.argv[2],viewport:{width:1600,height:1100}})
const taskIds=[],chainIds=[]
function sql(query){return execFileSync('/Users/bliu/software/mysql/3306/bin/mysql',['-h127.0.0.1','-u'+(process.env.E2E_DB_USER||'root'),'-D','tiny_web','-N','-B','-e',query],{env:{...process.env,MYSQL_PWD:process.env.E2E_DB_PASSWORD},encoding:'utf8'}).trim()}
async function api(path,data,method='POST') {
  const csrf=await (await context.request.get(base+'/csrf')).json()
  const response=await context.request.fetch(base+path,{method,data,headers:{[csrf.headerName]:csrf.token,'X-Idempotency-Key':randomUUID()}})
  assert.ok(response.ok(),`${method} ${path}: ${response.status()} ${await response.text()}`)
  const body=await response.text()
  return body?JSON.parse(body):null
}
const identity=await api('/sys/users/current',undefined,'GET')
const taskBase=identity.activeScopeType==='PLATFORM'?'/platform/scheduling/tasks':'/sys/scheduling/tasks'
async function task(name,params,async=false){const labels={child_async:'异步计算',review:'复核与收尾模拟',source_approved:'命中条件校验',source_review:'默认分支校验',source_failure:'故意失败校验',slow_child:'慢速异步计算'};const t=await api(taskBase,{commandId:randomUUID(),definition:{code:prefix+'_'+name,name:keep?`Demo｜${labels[name]||name}`:name,owner:'平台演示',description:'仅用于任务链编排演示，无真实外部业务副作用。',executor:async?'bean:demoBeanAsync':'bean:demoBeanSync',enabled:true,autoScheduleEnabled:false,scheduleType:'NONE',params:JSON.stringify(params),paramSchema:null,timeoutSec:60,maxRetry:0,retryPolicy:null,blockStrategy:'WAIT',routeStrategy:'FIRST',scheduleConfig:'',scheduleTimezone:'UTC',misfireStrategy:'DO_NOTHING'}});assert.ok(Number.isSafeInteger(Number(t.id)));taskIds.push(Number(t.id));return t.id}

async function chain(name){const [label,description]=scenarios[name]||[name,name];const c=await api('/scheduling/chain',{code:prefix+'_'+name,name:keep?label:name,description,enabled:true,cronEnabled:false,executionStrategy:'NEW',parameterStrategy:'NONE'});chainIds.push(Number(c.id));examples.push({id:c.id,code:prefix+'_'+name,name:label,description,url:`${base}/platform/scheduling/chain?editor=1&id=${c.id}`});return c.id}
async function version(id,nodes,links){
  if(keep){const positions={source:[200,280],gateway:[510,280],child:[820,140],review:[820,320],incident:[820,500],join:[1130,280],finish:[1440,280]};nodes=nodes.map(n=>({...n,meta:JSON.stringify({diagram:{x:(positions[n.nodeCode]||[200,280])[0],y:(positions[n.nodeCode]||[200,280])[1]}})}))}
  const incoming=new Set(links.map(e=>e[1])),outgoing=new Set(links.map(e=>e[0]))
  const controlFlow={version:1,start:keep?{x:70,y:312}:{x:40,y:160},end:keep?{x:nodes.length>1?1770:1130,y:312}:{x:1300,y:160},edges:[
    ...nodes.filter(n=>!incoming.has(n.nodeCode)).map(n=>({fromNodeCode:'__chain_start__',toNodeCode:n.nodeCode})),
    ...nodes.filter(n=>!outgoing.has(n.nodeCode)).map(n=>({fromNodeCode:n.nodeCode,toNodeCode:'__chain_end__'}))]}
  return api(`/scheduling/chain/${id}/version`,{status:'ACTIVE',definition:JSON.stringify({controlFlow}),graphNodes:nodes,graphEdges:links.map(([fromNodeCode,toNodeCode])=>({fromNodeCode,toNodeCode}))})
}
async function waitRun(chainId,runId){
  for(let n=0;n<100;n++){
    const r=await (await context.request.get(`${base}/scheduling/chain/${chainId}/run/${runId}`)).json()
    if(['SUCCESS','FAILED','PARTIAL_FAILED','CANCELLED'].includes(r.status))return r
    await new Promise(resolve=>setTimeout(resolve,500))
  }
  throw Error(`Run ${runId} did not finish`)
}
try{
  const worker=await task('child_async',{left:17,right:25,delayMs:1500},true)
  const child=await chain('payment_child')
  const cv=await version(child,[{nodeCode:'payment',taskId:worker,name:'异步付款模拟'}],[])
  const fallback=await task('review',{left:17,right:25})
  let lastParent,lastRun
  for(const scenario of (process.env.CHAIN_CONTROL_UI_ONLY==='1'?['failure']:['approved','review','failure'])){
    const source=await task('source_'+scenario,{left:scenario==='review'?1:17,right:25,fail:scenario==='failure'})
    const parent=await chain(scenario)
    const config={defaultTarget:'review',branches:[{target:'child',priority:1,status:'SUCCESS',path:['sum'],operator:'EQ',value:42},{target:'incident',priority:2,status:'FAILED'}]}
    await version(parent,[
      {nodeCode:'source',taskId:source,name:'校验'},
      {nodeCode:'gateway',nodeType:'GATEWAY',taskId:null,name:'结果分流',controlConfig:JSON.stringify(config)},
      {nodeCode:'child',nodeType:'SUBCHAIN',taskId:null,childVersionId:cv.id,name:'付款子链'},
      {nodeCode:'incident',nodeType:'SUBCHAIN',taskId:null,childVersionId:cv.id,name:'异常处理子链'},
      {nodeCode:'review',taskId:fallback,name:'人工复核模拟'},
      {nodeCode:'join',nodeType:'JOIN',taskId:null,name:'汇合'},
      {nodeCode:'finish',taskId:fallback,name:'收尾'},
    ],[['source','gateway'],['gateway','child'],['gateway','review'],['gateway','incident'],['child','join'],['review','join'],['incident','join'],['join','finish']])
    const run=await api(`/scheduling/chain/${parent}/trigger`,null)
    const runId=run.id||run.runId||run.dagRunId
    assert.ok(runId,JSON.stringify(run))
    const result=await waitRun(parent,runId)
    assert.equal(result.status,scenario==='failure'?'PARTIAL_FAILED':'SUCCESS')
    const selected=scenario==='approved'?'child':scenario==='failure'?'incident':'review'
    assert.equal(sql(`SELECT JSON_UNQUOTE(JSON_EXTRACT(result,'$.selectedTarget')) FROM scheduling_task_instance WHERE dag_run_id=${Number(runId)} AND node_code='gateway' AND tenant_id IS NULL`),selected)
    assert.equal(sql(`SELECT status FROM scheduling_task_instance WHERE dag_run_id=${Number(runId)} AND node_code='finish' AND tenant_id IS NULL`),'SUCCESS')
    assert.equal(sql(`SELECT COUNT(*) FROM scheduling_chain_run WHERE parent_instance_id IN (SELECT id FROM scheduling_task_instance WHERE dag_run_id=${Number(runId)})`),scenario==='review'?'0':'1')
    assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_run_id=${Number(runId)} AND node_code IN ('child','incident','review') AND status='SKIPPED'`),'2')
    console.log(`PASS ${scenario}: run=${runId}, selected=${selected}, state=${result.status}`)
    runs.push({scenario,chainId:parent,runId,status:result.status,selected})
    lastParent=parent
    lastRun=runId
  }
  const slowTask=await task('slow_child',{left:17,right:25,delayMs:10000},true)
  const slowChain=await chain('slow_child')
  const slowVersion=await version(slowChain,[{nodeCode:'slow',taskId:slowTask,name:'等待异步完成'}],[])
  for(const scenario of (process.env.CHAIN_CONTROL_UI_ONLY==='1'?[]:['cancel','timeout'])) {
    const parent=await chain(scenario)
    await version(parent,[{nodeCode:'child',nodeType:'SUBCHAIN',taskId:null,childVersionId:slowVersion.id,name:'等待子链',...(scenario==='timeout'?{timeoutSec:2}:{})}],[])
    const run=await api(`/scheduling/chain/${parent}/trigger`,null),runId=Number(run.id||run.runId||run.dagRunId)
    let childRun=''
    for(let n=0;n<60;n++) {
      childRun=sql(`SELECT COALESCE(child_run_id,'') FROM scheduling_task_instance WHERE dag_run_id=${runId} AND node_code='child'`)
      if(childRun)break
      await new Promise(resolve=>setTimeout(resolve,300))
    }
    assert.match(childRun,/^\d+$/)
    if(scenario==='cancel') {
      for(let n=0;n<60 && sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_run_id=${childRun} AND status='RUNNING'`)==='0';n++)await new Promise(r=>setTimeout(r,100))
      assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_run_id=${childRun} AND status='RUNNING'`),'1')
      await api(`/scheduling/chain/${parent}/run/${runId}/stop`,null)
    }
    const result=await waitRun(parent,runId)
    assert.equal(result.status,scenario==='cancel'?'CANCELLED':'FAILED')
    // Parent logical cancellation can precede the coordinator's child cancellation tick.
    // Wait for both child cancellation and physical exit, not just a momentarily idle worker.
    for(let n=0;n<80;n++) {
      if(sql(`SELECT status FROM scheduling_chain_run WHERE id=${childRun}`)==='CANCELLED'
        && sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_run_id=${childRun} AND execution_active=TRUE`)==='0')break
      await new Promise(r=>setTimeout(r,300))
    }
    assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_run_id=${childRun} AND execution_active=TRUE`),'0')
    assert.equal(sql(`SELECT status FROM scheduling_chain_run WHERE id=${childRun}`),'CANCELLED')
    console.log(`PASS ${scenario}: parent=${runId}, child=${childRun}, no active execution`)
    runs.push({scenario,chainId:parent,runId,childRunId:Number(childRun),status:result.status})
  }
  if(!keep) {
  // Actual editor renders typed nodes and retains version-bound configuration after reload.
  const page=await context.newPage()
  await page.goto(`${base}/platform/scheduling/chain?editor=1&id=${lastParent}`)
  await expect(page.getByText('结果分流',{exact:true}).first()).toBeVisible({timeout:30000})
  await expect(page.getByText('排他网关',{exact:true}).first()).toBeVisible()
  await expect(page.getByText(`子链版本 ${cv.id}`,{exact:true}).first()).toBeVisible()
  await page.getByRole('button',{name:'新建草稿（基于当前版本）',exact:true}).click()
  await expect(page.getByRole('button',{name:'保存编排',exact:true})).toBeEnabled()
  await page.getByRole('button',{name:'收起操作',exact:true}).click()
  await page.getByRole('button',{name:'适应屏幕',exact:true}).click()
  await page.locator('[data-element-id="gateway"] .djs-hit').dblclick()
  const rules=page.getByLabel('网关分支规则')
  await expect(rules).toBeVisible()
  const edited=JSON.parse(await rules.inputValue());edited.branches[0].priority=3
  await rules.fill(JSON.stringify(edited))
  const saved=page.waitForResponse(r=>r.request().method()==='PUT' && r.url().includes('/version/') && !!r.request().postDataJSON()?.graphNodes)
  await page.getByRole('button',{name:'展开操作',exact:true}).click()
  await page.getByRole('button',{name:'保存编排',exact:true}).click()
  assert.equal((await saved).status(),200)
  await page.reload()
  await page.getByRole('button',{name:'收起操作',exact:true}).click()
  await page.getByRole('button',{name:'适应屏幕',exact:true}).click()
  await page.locator('[data-element-id="gateway"] .djs-hit').dblclick()
  await expect(page.getByLabel('网关分支规则')).toBeVisible()
  assert.deepEqual(JSON.parse(await page.getByLabel('网关分支规则').inputValue()),edited)
  await mkdir('output/playwright/chain-controls',{recursive:true})
  await page.screenshot({path:'output/playwright/chain-controls/runtime-editor.png',fullPage:true})
  console.log('PASS real editor change -> save -> reload preserves gateway and child version')
  await page.goto(`${base}/platform/scheduling/chain/history?dagId=${lastParent}&runId=${lastRun}`)
  await page.getByRole('button',{name:/子链运行/}).first().click()
  await expect(page).toHaveURL(new RegExp(`dagId=${child}`))
  await expect(page.getByText('payment',{exact:true}).first()).toBeVisible()
  console.log('PASS parent node -> child run navigation')
  }
}finally{
  await browser.close()
  if(keep) {
    await mkdir('output/demo',{recursive:true})
    await writeFile('output/demo/chain-scenarios.json',JSON.stringify({prefix,examples,runs,taskIds},null,2))
    console.log('Retained requested demo assets (including partial progress on failure): output/demo/chain-scenarios.json')
    console.log(JSON.stringify(examples))
  } else {
  if(chainIds.length){
    const ids=chainIds.join(',')
    console.log(`Cleanup owned chains=${ids}, tasks=${taskIds.join(',')}`)
    for(let n=0;n<100 && Number(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_id IN (${ids}) AND (execution_active=TRUE OR status IN ('RUNNING','RESERVED'))`));n++)await new Promise(r=>setTimeout(r,500))
    assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_id IN (${ids}) AND (execution_active=TRUE OR status IN ('RUNNING','RESERVED'))`),'0','Active fixtures preserved for investigation')
    sql(`DELETE a FROM scheduling_audit a WHERE a.tenant_id IS NULL AND (
      (a.object_type='chain' AND a.object_id IN (${ids})) OR
      (a.object_type='chain_run' AND a.object_id IN (SELECT id FROM scheduling_chain_run WHERE dag_id IN (${ids}))) OR
      (a.object_type='chain_version' AND a.object_id IN (SELECT id FROM scheduling_chain_version WHERE dag_id IN (${ids}))) OR
      (a.object_type='chain_node' AND a.object_id IN (SELECT n.id FROM scheduling_chain_node n JOIN scheduling_chain_version v ON v.id=n.dag_version_id WHERE v.dag_id IN (${ids}))) OR
      (a.object_type='chain_edge' AND a.object_id IN (SELECT e.id FROM scheduling_chain_edge e JOIN scheduling_chain_version v ON v.id=e.dag_version_id WHERE v.dag_id IN (${ids}))));
      DELETE l FROM scheduling_execution_log l JOIN scheduling_task_instance i ON i.id=l.instance_id WHERE i.dag_id IN (${ids});
      DELETE h FROM scheduling_handler_execution h JOIN scheduling_task_instance i ON i.id=h.instance_id WHERE i.dag_id IN (${ids});
      DELETE h FROM scheduling_task_history h JOIN scheduling_task_instance i ON i.id=h.task_instance_id WHERE i.dag_id IN (${ids});
      DELETE FROM scheduling_task_instance WHERE dag_id IN (${ids});
      DELETE FROM scheduling_chain_run WHERE dag_id IN (${ids});
      DELETE p FROM scheduling_chain_viewport p JOIN scheduling_chain_version v ON v.id=p.dag_version_id WHERE v.dag_id IN (${ids});
      DELETE e FROM scheduling_chain_edge e JOIN scheduling_chain_version v ON v.id=e.dag_version_id WHERE v.dag_id IN (${ids});
      DELETE n FROM scheduling_chain_node n JOIN scheduling_chain_version v ON v.id=n.dag_version_id WHERE v.dag_id IN (${ids});
      DELETE FROM scheduling_chain_version WHERE dag_id IN (${ids}); DELETE FROM scheduling_chain WHERE id IN (${ids});`)
  }
  if(taskIds.length)sql(`DELETE FROM scheduling_task_command WHERE result_id IN (${taskIds.join(',')}) AND owner_key=${identity.activeTenantId ?? 0}; DELETE FROM scheduling_task WHERE id IN (${taskIds.join(',')})`)
  // Audits use exact fixture code in serialized detail; never delete other runs' records.
  sql(`DELETE FROM scheduling_audit WHERE tenant_id IS NULL AND detail LIKE '%${prefix}%'`)
  console.log('Fixture cleanup finished')
  }
}
