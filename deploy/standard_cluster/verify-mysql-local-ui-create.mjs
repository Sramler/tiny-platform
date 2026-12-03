// Shared-env real-link: all writes use visible UI; GET is only a persistence assertion.
import assert from 'node:assert/strict';
export async function verifyCreate(page, dataset) {
  const code=dataset+'-ui-'+Date.now(), taskName='UI验收 '+code;
  async function select(label,text) {
    await page.getByLabel(label,{exact:true}).click();
    await page.locator('.ant-select-dropdown:visible .ant-select-item-option').filter({hasText:text}).first().click();
  }
  await page.getByRole('tab',{name:'任务管理',exact:true}).click();
  await page.getByRole('button',{name:/新建/}).click();
  let dialog=page.getByRole('dialog');
  await dialog.getByPlaceholder('请输入编码（可选）',{exact:true}).fill(code);
  await dialog.getByPlaceholder('请输入名称',{exact:true}).fill(taskName);
  await select('调度类型','无');
  await select('JobHandler','delayTaskExecutor');
  await page.getByLabel('JSON 参数源码',{exact:true}).fill('{"delayMs":500}');
  const taskSaved=page.waitForResponse(r=>r.request().method()==='POST'&&new URL(r.url()).pathname==='/scheduling/task');
  await dialog.getByRole('button',{name:/保\s*存/}).click();
  assert((await taskSaved).ok(),'UI task create failed');
  await dialog.waitFor({state:'hidden'});
  console.log('PASS browser-created task '+code);
  await page.getByRole('tab',{name:'任务链管理',exact:true}).click();
  await page.getByRole('button',{name:/新建/}).click();
  dialog=page.getByRole('dialog');
  await dialog.getByPlaceholder('请输入编码（可选）',{exact:true}).fill(code);
  await dialog.getByPlaceholder('请输入名称',{exact:true}).fill('UI编排 '+dataset);
  await select('任务链调度类型','无');
  await dialog.getByRole('switch').click();
  const chainSaved=page.waitForResponse(r=>r.request().method()==='POST'&&new URL(r.url()).pathname==='/scheduling/chain');
  await dialog.getByRole('button',{name:/保\s*存/}).click();
  const response=await chainSaved;assert(response.ok());const chain=await response.json();
  await dialog.waitFor({state:'hidden'});
  await page.getByPlaceholder('请输入编码',{exact:true}).fill(code);
  await page.getByRole('button',{name:/搜\s*索/}).click();
  await page.getByRole('row').filter({hasText:code}).getByRole('button',{name:'节点编排',exact:true}).click();
  await page.getByRole('button',{name:'新建草稿',exact:true}).click();
  await page.getByRole('button',{name:'开始节点',exact:true}).waitFor();
  await page.getByRole('button',{name:'开始节点',exact:true}).click();
  await page.getByRole('button',{name:'添加后续任务',exact:true}).click();
  await page.getByLabel('节点名称',{exact:true}).fill('页面创建的任务');
  const binding=page.getByLabel('节点绑定任务',{exact:true});
  await binding.locator('input').fill(taskName);
  await page.locator('.ant-select-dropdown:visible .ant-select-item-option').filter({hasText:taskName}).click();
  await page.getByRole('button',{name:/^收\s*起$/}).click();
  const task=page.locator('.djs-shape').filter({hasText:'页面创建的任务'});
  if(!(await task.getAttribute('class')).split(' ').includes('selected')) await task.click();
  await page.getByRole('button',{name:'添加后续结束',exact:true}).click();
  const box=await task.boundingBox();assert(box);
  await page.mouse.move(box.x+box.width/2,box.y+box.height/2);
  await page.mouse.down();await page.mouse.move(box.x+box.width/2+80,box.y+box.height/2+80,{steps:12});await page.mouse.up();
  const saved=page.waitForResponse(r=>r.request().method()==='PUT'&&/\/version\/\d+$/.test(new URL(r.url()).pathname)&&r.request().postDataJSON()?.status==='DRAFT');
  await page.getByRole('button',{name:'保存编排',exact:true}).click();
  assert((await saved).ok());
  await page.getByRole('button',{name:'保存并发布',exact:true}).click();
  const published=page.waitForResponse(r=>r.request().method()==='PUT'&&/\/version\/\d+$/.test(new URL(r.url()).pathname)&&r.request().postDataJSON()?.status==='ACTIVE');
  await page.locator('.ant-popover:visible').getByRole('button',{name:/确\s*定|Yes|OK/}).click();
  assert((await published).ok());
  await page.getByRole('button',{name:'编辑编排',exact:true}).waitFor();
  const versionsResponse=await page.request.get(`http://localhost:5173/scheduling/chain/${chain.id}/version/list`);
  assert(versionsResponse.ok());const versions=await versionsResponse.json();
  assert(versions.some(v=>v.status==='ACTIVE'));
  console.log(`PASS browser task, chain, append, bind, drag, save and publish chain=${chain.id}`);
  await page.screenshot({path:'output/playwright/mysql-local-ui-created.png',fullPage:true});
  await page.getByRole('button',{name:'关闭节点编排',exact:true}).click();
  const row=page.getByRole('row').filter({hasText:code});
  const triggered=page.waitForResponse(r=>r.request().method()==='POST'&&new URL(r.url()).pathname===`/scheduling/chain/${chain.id}/trigger`);
  await row.getByRole('button',{name:'执行一次',exact:true}).click();
  await page.getByRole('button',{name:'确认触发',exact:true}).click();
  const trigger=await triggered;assert(trigger.ok());const run=await trigger.json();
  let succeeded=false;
  for(let i=0;i<30;i++) {
    const state=await page.request.get(`http://localhost:5173/scheduling/chain/${chain.id}/run/${run.id}`);
    assert(state.ok());const current=await state.json();
    if(current.status==='SUCCESS'){succeeded=true;break;}
    assert(!['FAILED','PARTIAL_FAILED','CANCELLED'].includes(current.status));
    await page.waitForTimeout(1000);
  }
  assert(succeeded,'UI-created chain did not succeed');
  console.log(`PASS browser-created/published chain executed run=${run.id}`);
}
