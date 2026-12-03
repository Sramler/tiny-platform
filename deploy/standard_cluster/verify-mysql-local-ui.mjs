// Real browser, real Session and MFA. No request mocking or injected storage state.
import {chromium} from '../../tiny-platform-ui/node_modules/playwright/index.mjs';
import {loadEnvFile} from 'node:process';
import {createHmac} from 'node:crypto';
import {mkdir} from 'node:fs/promises';
import assert from 'node:assert/strict';
import {verifyCreate} from './verify-mysql-local-ui-create.mjs';
loadEnvFile(new URL('../../tiny-platform-ui/.env.e2e.local',import.meta.url));
function totp(secret) {
  const alphabet='ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  const bits=[...secret.toUpperCase().replace(/[=\s]/g,'')].map(c=>alphabet.indexOf(c).toString(2).padStart(5,'0')).join('');
  const key=Buffer.from(bits.match(/.{8}/g).map(b=>parseInt(b,2)));
  const counter=Buffer.alloc(8);counter.writeBigUInt64BE(BigInt(Math.floor(Date.now()/30000)));
  const hash=createHmac('sha1',key).update(counter).digest(),offset=hash[19]&15;
  return String((hash.readUInt32BE(offset)&0x7fffffff)%1000000).padStart(6,'0');
}
const browser=await chromium.launch({headless:true});
const page=await browser.newPage({viewport:{width:1600,height:1000}});
const errors=[];page.on('pageerror',error=>errors.push(error.message));
try {
  await page.goto('http://localhost:5173/login');
  await page.getByRole('heading',{name:'欢迎登录'}).waitFor();
  const initial=await page.locator('body').ariaSnapshot();
  assert(initial.includes('平台登录'));
  await page.getByRole('button',{name:'平台登录',exact:true}).click();
  await page.getByLabel('用户名',{exact:true}).fill(process.env.E2E_PLATFORM_USERNAME);
  await page.getByLabel('密码',{exact:true}).fill(process.env.E2E_PLATFORM_PASSWORD);
  await page.getByRole('button',{name:'登录平台',exact:true}).click();
  await page.getByLabel('动态验证码').waitFor({timeout:30000});
  await page.getByLabel('动态验证码').fill(totp(process.env.E2E_PLATFORM_TOTP_SECRET));
  await page.locator('form[action$="/self/security/totp/check-form"] button[type="submit"]').click();
  await page.waitForURL(url=>!url.pathname.includes('/self/security/')&&!url.pathname.includes('/login'),{timeout:30000});
  await page.waitForTimeout(2000);
  console.log('Authenticated page: '+new URL(page.url()).pathname);
  await page.getByText('高级工具',{exact:true}).click();
  await page.waitForTimeout(500);
  await page.getByText('平台调度管理',{exact:true}).click();
  await page.getByRole('tab',{name:'任务链管理',exact:true}).waitFor({timeout:20000});
  await page.waitForTimeout(1000);
  const dataset=process.env.LOCAL_MYSQL_DATASET;
  assert.match(dataset||'',/^e2e_unload_[a-z0-9]{8,40}$/);
  if(process.env.LOCAL_UI_CREATE_VERIFY==='1') await verifyCreate(page,dataset);
  const chainCode=process.env.LOCAL_UI_CHAIN_CODE||dataset+'-serial';
  assert(chainCode===dataset+'-serial'||chainCode.startsWith(dataset+'-ui-'));
  await page.getByPlaceholder('请输入编码',{exact:true}).fill(chainCode);
  await page.getByRole('button',{name:/搜\s*索/}).click();
  const row=page.getByRole('row').filter({hasText:chainCode});
  await row.waitFor();
  const triggerResponse=page.waitForResponse(r=>r.request().method()==='POST'&&/\/scheduling\/chain\/\d+\/trigger$/.test(new URL(r.url()).pathname));
  await row.getByRole('button',{name:'执行一次',exact:true}).click();
  await page.getByRole('button',{name:'确认触发',exact:true}).click();
  const trigger=await triggerResponse;assert(trigger.ok());
  const run=await trigger.json();
  let success=false;
  for(let i=0;i<90;i++) {
    const response=await page.request.get(`http://localhost:5173/scheduling/chain/${run.chainId}/run/${run.id}`);
    assert(response.ok());const current=await response.json();
    if(current.status==='SUCCESS'){success=true;break;}
    assert(!['FAILED','PARTIAL_FAILED','CANCELLED'].includes(current.status));
    await page.waitForTimeout(1000);
  }
  assert(success,'UI-triggered chain did not complete');
  console.log(`PASS browser-triggered chain=${run.chainId} run=${run.id}`);
  await row.getByRole('button',{name:'运行记录',exact:true}).click();
  await page.waitForTimeout(1500);
  console.log((await page.locator('body').ariaSnapshot()).slice(0,10000));
  await mkdir('output/playwright',{recursive:true});
  await page.screenshot({path:'output/playwright/mysql-local-platform.png',fullPage:true});
  assert(!errors.length,'Browser runtime errors: '+errors.join('; '));
} catch(error) {
  console.log((await page.locator('body').ariaSnapshot()).slice(-10000));
  await mkdir('output/playwright',{recursive:true});
  await page.screenshot({path:'output/playwright/mysql-local-ui-failure.png',fullPage:true});
  throw error;
} finally {await browser.close();}
