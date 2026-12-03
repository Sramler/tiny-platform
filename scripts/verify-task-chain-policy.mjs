// Shared-local real-link: authentic Session, real DB/Quartz/Workers; only self-owned records are cleaned.
import {readFile} from 'node:fs/promises'
import {execFileSync} from 'node:child_process'
import {randomUUID} from 'node:crypto'
import assert from 'node:assert/strict'
const base='http://localhost:5173', password=process.env.DB_PASSWORD||process.env.E2E_DB_PASSWORD
assert.ok(password && process.argv[2])
const sql=s=>execFileSync('mysql',['-h','127.0.0.1','-u',process.env.DB_USER||'root','-D',process.env.DB_NAME||'tiny_web','-N','-B','-e',s],{env:{...process.env,MYSQL_PWD:password},encoding:'utf8'}).trim()
sql('SELECT 1')
const state=JSON.parse(await readFile(process.argv[2],'utf8'))
const Cookie=state.cookies.filter(c=>c.domain.replace(/^\./,'')==='localhost').map(c=>`${c.name}=${c.value}`).join('; ')
async function api(path,method='GET',body,expected=200) {
 const headers={Cookie,Accept:'application/json'}
 if(method!=='GET'){const c=await api('/csrf');headers[c.headerName]=c.token;headers['Content-Type']='application/json';headers['X-Idempotency-Key']=randomUUID()}
 const r=await fetch(base+path,{method,headers,body:body==null?undefined:JSON.stringify(body),signal:AbortSignal.timeout(15000)})
 const t=await r.text();assert.equal(r.status,expected,`${path}: ${t.slice(0,200)}`);return t?JSON.parse(t):null
}
const pause=ms=>new Promise(r=>setTimeout(r,ms))
async function until(check){for(let n=0;n<120;n++){const r=await check();if(r)return r;await pause(500)}throw Error('Timed out')}
const prefix='e2e-chain-'+randomUUID();const tasks=[],nodes=[],edges=[];let dag,version
try {
 dag=await api('/scheduling/dag','POST',{name:prefix,code:prefix,cronEnabled:false,executionStrategy:'RESUME_LATEST',failureScheduleStrategy:'STOP',chainParams:'{"x":2}',batchDateOffset:-1,cronTimezone:'Asia/Shanghai'})
 version=await api(`/scheduling/dag/${dag.id}/version`,'POST',{status:'DRAFT',definition:'{}'})
 for(const [code,params] of [['a','{"x":3}'],['b','{"fail":true}'],['c','{}']]) {
  const task=await api('/scheduling/task','POST',{code:prefix+'-'+code,name:code,executor:'delayTaskExecutor',params:'{"delayMs":20,"x":1}',maxRetry:0});tasks.push(task)
  nodes.push(await api(`/scheduling/dag/${dag.id}/version/${version.id}/node`,'POST',{nodeCode:code,taskId:task.id,name:code,overrideParams:params}))
 }
 for(const from of ['a','b']) edges.push(await api(`/scheduling/dag/${dag.id}/version/${version.id}/edge`,'POST',{fromNodeCode:from,toNodeCode:'c'}))
 if(process.env.GRAPH_SMOKE==='1') {
  const graphNodes=nodes.map(n=>({...n,meta:'{"diagram":{"x":100,"y":100}}'})),graphEdges=edges.map(e=>({...e}))
  const definition='{"editor":"diagram-js","revision":"smoke"}'
  version=await api(`/scheduling/dag/${dag.id}/version/${version.id}`,'PUT',{status:'DRAFT',expectedDefinition:version.definition,definition,graphNodes,graphEdges})
  const savedNodes=await api(`/scheduling/dag/${dag.id}/version/${version.id}/nodes`)
  const savedEdges=await api(`/scheduling/dag/${dag.id}/version/${version.id}/edges`)
  nodes.push(...savedNodes);edges.push(...savedEdges)
  assert.equal(savedNodes.length,3);assert.equal(savedEdges.length,2)
  assert.equal(JSON.parse(savedNodes[0].meta).diagram.x,100)
  await api(`/scheduling/dag/${dag.id}/version/${version.id}`,'PUT',{status:'DRAFT',expectedDefinition:version.definition,definition:'{}',graphNodes,graphEdges:[...graphEdges,{fromNodeCode:'c',toNodeCode:'a'}]},400)
  assert.deepEqual((await api(`/scheduling/dag/${dag.id}/version/${version.id}/nodes`)).map(n=>n.id),savedNodes.map(n=>n.id))
  console.log(`PASS: atomic graph save, layout round-trip and cyclic-save rollback; UI dagId=${dag.id}`)
  if(process.env.GRAPH_UI_WAIT==='1') await pause(300000)
 }
 await api(`/scheduling/dag/${dag.id}/version/${version.id}`,'PUT',{status:'ACTIVE',versionNo:version.versionNo})
 const fixedRate = process.env.FIXED_RATE_SMOKE === '1'
 await api(`/scheduling/dag/${dag.id}`,'PUT',{name:prefix,cronExpression:fixedRate?'':'0 0 0 * * ?',fixedRateSeconds:fixedRate?20:0,cronEnabled:true,misfireStrategy:'DO_NOTHING'})
 const run=fixedRate ? {id:await until(()=>sql(`SELECT id FROM scheduling_chain_run WHERE dag_id=${dag.id} ORDER BY id LIMIT 1`))} : await api(`/scheduling/dag/${dag.id}/trigger`,'POST')
 if(fixedRate) {
  assert.equal(sql(`SELECT trigger_type FROM scheduling_chain_run WHERE id=${run.id}`),'SCHEDULE')
  console.log('PASS: fixed-speed Quartz trigger created the batch automatically')
 }
 await until(()=>sql(`SELECT status FROM scheduling_chain_run WHERE id=${run.id}`)==='PARTIAL_FAILED')
 await until(()=>sql(`SELECT cron_enabled+0 FROM scheduling_chain WHERE id=${dag.id}`)==='0')
 const before=sql(`SELECT chain_params_snapshot FROM scheduling_chain_run WHERE id=${run.id}`)
 assert.equal(JSON.parse(before).x,2)
 assert.equal(sql(`SELECT JSON_UNQUOTE(JSON_EXTRACT(params,'$.x')) FROM scheduling_task_instance WHERE dag_run_id=${run.id} AND node_code='a'`),'3')
 assert.equal(sql(`SELECT status FROM scheduling_task_instance WHERE dag_run_id=${run.id} AND node_code='c'`),'SKIPPED')
 const successAttempts=sql(`SELECT COUNT(*) FROM scheduling_task_history WHERE dag_run_id=${run.id} AND task_id=${tasks[0].id}`)
 await api(`/scheduling/dag/${dag.id}`,'PUT',{name:prefix,chainParams:'{"x":999}',batchDateOffset:10})
 const resumed=await api(`/scheduling/dag/${dag.id}/trigger`,'POST');assert.equal(resumed.id,run.id)
 await until(()=>sql(`SELECT status FROM scheduling_chain_run WHERE id=${run.id}`)==='PARTIAL_FAILED')
 assert.equal(sql(`SELECT chain_params_snapshot FROM scheduling_chain_run WHERE id=${run.id}`),before)
 assert.equal(sql(`SELECT COUNT(*) FROM scheduling_task_history WHERE dag_run_id=${run.id} AND task_id=${tasks[0].id}`),successAttempts)
 assert.equal(sql(`SELECT attempt_no FROM scheduling_task_instance WHERE dag_run_id=${run.id} AND node_code='b'`),'2')
 console.log('PASS: fork/join failure, STOP future schedule, same-run resume, successful node not replayed, original params/date retained')
} finally {
 if(dag){
  if(version && process.env.GRAPH_SMOKE==='1') {
   nodes.push(...await api(`/scheduling/dag/${dag.id}/version/${version.id}/nodes`))
   edges.push(...await api(`/scheduling/dag/${dag.id}/version/${version.id}/edges`))
  }
  await api(`/scheduling/dag/${dag.id}`,'PUT',{name:prefix,cronEnabled:false,enabled:false})
  await until(()=>sql(`SELECT COUNT(*) FROM scheduling_task_instance WHERE dag_id=${dag.id} AND (execution_active=TRUE OR status IN ('RUNNING','RESERVED','PENDING','PAUSED'))`)==='0')
  assert.equal(sql(`SELECT code FROM scheduling_chain WHERE id=${dag.id}`),prefix)
  const audit=[['dag',[dag.id]],['dag_version',version?[version.id]:[]],['dag_node',nodes.map(n=>n.id)],['dag_edge',edges.map(e=>e.id)],['task',tasks.map(t=>t.id)]]
  for(const [type,ids] of audit) if(ids.length){ids.forEach(id=>assert.match(String(id),/^\d+$/));sql(`DELETE FROM scheduling_audit WHERE object_type='${type}' AND object_id IN (${ids.map(id=>`'${id}'`).join(',')})`)}
  sql(`DELETE FROM scheduling_task_history WHERE dag_id=${dag.id}; DELETE FROM scheduling_task_instance WHERE dag_id=${dag.id}; DELETE FROM scheduling_chain_run WHERE dag_id=${dag.id}; DELETE FROM scheduling_chain_edge WHERE dag_version_id IN (SELECT id FROM scheduling_chain_version WHERE dag_id=${dag.id}); DELETE FROM scheduling_chain_node WHERE dag_version_id IN (SELECT id FROM scheduling_chain_version WHERE dag_id=${dag.id}); DELETE FROM scheduling_chain_version WHERE dag_id=${dag.id}; DELETE FROM scheduling_chain WHERE id=${dag.id};`)
 }
 for(const task of tasks) sql(`DELETE FROM scheduling_task WHERE id=${task.id}`)
 console.log('Cleanup PASS: owned chain, versions, nodes, edges, runs, histories, tasks and audit removed')
}
