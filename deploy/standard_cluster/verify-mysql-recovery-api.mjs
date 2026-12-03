// Local real-link acceptance: real Session, Worker, handlers and MySQL; no state fabrication.
import assert from 'node:assert/strict';
export async function verifyMysqlRecovery({api,until,dataset}) {
  assert.match(dataset,/^e2e_unload_[a-z0-9]{8,40}$/);
  const token=Date.now();
  const task=async(label,executor,params={dataset})=>api('/scheduling/task','POST',{
    code:`${dataset}-${label}-${token}`,name:`恢复验收 ${label}`,executor,params:JSON.stringify(params),
    enabled:true,scheduleType:'NONE',autoScheduleEnabled:false,blockStrategy:'WAIT',routeStrategy:'ROUND',timeoutSec:120,maxRetry:0});
  const prepare=await task('prepare','http:mysqlHttpPrepare');
  const full=await task('full','grpc:mysqlGrpcFullPoll');
  const increment=await task('repair','grpc:mysqlGrpcIncrement');
  async function chain(label,nodes,edges,first,last) {
    const c=await api('/scheduling/chain','POST',{code:`${dataset}-${label}-${token}`,name:`恢复验收 ${label}`,enabled:true,parameterStrategy:'NONE'});
    const definition=JSON.stringify({controlFlow:{version:1,start:{x:0,y:100},end:{x:1000,y:100},edges:[
      {fromNodeCode:'__chain_start__',toNodeCode:first},{fromNodeCode:last,toNodeCode:'__chain_end__'}]}});
    const v=await api(`/scheduling/chain/${c.id}/version`,'POST',{status:'ACTIVE',definition,graphNodes:nodes,graphEdges:edges.map(([fromNodeCode,toNodeCode])=>({fromNodeCode,toNodeCode}))});
    const r=await api(`/scheduling/chain/${c.id}/trigger`,'POST');
    return {c,v,r,path:`/scheduling/chain/${c.id}/run/${r.id}`};
  }
  const terminal=async p=>until(async()=>{const r=await api(p);return ['SUCCESS','FAILED','PARTIAL_FAILED','CANCELLED'].includes(r.status)&&r;},p,180000);
  const node=(nodeCode,taskId)=>({nodeCode,nodeType:'TASK',taskId,name:nodeCode,maxRetry:0});
  const retry=await chain('retry',[node('prepare',prepare.id),node('full',full.id)],[['prepare','full']],'prepare','full');
  const failed=await terminal(retry.path);assert(['FAILED','PARTIAL_FAILED'].includes(failed.status));
  const before=await api(`${retry.path}/nodes`), first=before.find(n=>n.nodeCode==='prepare'), old=before.find(n=>n.nodeCode==='full');
  assert.equal(first.status,'SUCCESS');assert.equal(old.status,'FAILED');
  console.log(`PASS expected missing-increment failure chain=${retry.c.id} run=${retry.r.id} failedInstance=${old.id}`);
  // Correct a real business prerequisite, not the scheduler status or frozen version.
  const repair=await api(`/scheduling/task/${increment.id}/trigger`,'POST');
  await until(async()=>{const rows=await api(`/scheduling/task/${increment.id}/runs?page=0&size=50`);return rows.content.find(n=>n.id===repair.id&&n.status==='SUCCESS');},'repair increment');
  const definitions=await api(`/scheduling/chain/${retry.c.id}/version/${retry.v.id}/nodes`);
  await api(`${retry.path}/node/${definitions.find(n=>n.nodeCode==='full').id}/retry`,'POST');
  await until(async()=>{
    const rows=await api(`${retry.path}/nodes`);
    return rows.some(n=>n.nodeCode==='full'&&Number(n.attemptNo)===2&&['SUCCESS','FAILED'].includes(n.status));
  },'manual retry second attempt terminal');
  assert.equal((await terminal(retry.path)).status,'SUCCESS');
  const after=await api(`${retry.path}/nodes`), predecessors=after.filter(n=>n.nodeCode==='prepare'), attempts=after.filter(n=>n.nodeCode==='full');
  assert.equal(predecessors.length,1);assert.equal(predecessors[0].id,first.id);
  assert.equal(attempts.length,2);assert.equal(attempts.find(n=>n.id===old.id).status,'FAILED');
  const success=attempts.find(n=>n.status==='SUCCESS');assert(success);assert.equal(Number(success.attemptNo),2);
  const result=JSON.parse(success.result);assert.equal(result.rows,100);assert.equal(result.amountCent,110000);
  console.log(`PASS corrected business prerequisite + manual retry chain=${retry.c.id} run=${retry.r.id} predecessor=${first.id} attempts=${old.id},${success.id}`);
  const other=await task('full-other','grpc:mysqlGrpcFullCallback');
  const tail=await task('tail','delayTaskExecutor',{delayMs:500});
  const fork=await chain('parallel',[node('prepare',prepare.id),node('left',full.id),node('right',other.id),
    {nodeCode:'join',nodeType:'JOIN',name:'等待两个全量结果'},node('tail',tail.id)],
    [['prepare','left'],['prepare','right'],['left','join'],['right','join'],['join','tail']],'prepare','tail');
  assert.equal((await terminal(fork.path)).status,'SUCCESS');
  const records=await api(`${fork.path}/nodes`);
  for(const code of ['prepare','left','right','join','tail']) {
    const matches=records.filter(n=>n.nodeCode===code);assert.equal(matches.length,1);assert.equal(matches[0].status,'SUCCESS');
  }
  const join=records.find(n=>n.nodeCode==='join'), ending=records.find(n=>n.nodeCode==='tail');
  const joinLog=await api(`/scheduling/execution-log/${join.id}`);
  const joinTime=joinLog.events.find(e=>e.event==='CONTROL_SUCCESS')?.time;
  assert(joinTime,'Missing join completion evidence');
  for(const branch of records.filter(n=>['left','right'].includes(n.nodeCode))) {
    const value=JSON.parse(branch.result);assert.equal(value.rows,100);assert.equal(value.amountCent,110000);
    const log=await api(`/scheduling/execution-log/${branch.id}`);
    const end=log.attempts.find(a=>a.status==='SUCCESS')?.endTime;
    assert(end,'Missing branch completion history');
    assert(Date.parse(joinTime)>=Date.parse(end),'Join released before branch completion');
  }
  const tailLog=await api(`/scheduling/execution-log/${ending.id}`);
  const tailStart=tailLog.attempts.find(a=>a.status==='SUCCESS')?.startTime;
  assert(tailStart&&Date.parse(tailStart)>=Date.parse(joinTime),'Tail started before join completion');
  console.log(`PASS parallel full-result branches + join ordering chain=${fork.c.id} run=${fork.r.id} instances=${records.map(n=>n.id).join(',')}`);
}
