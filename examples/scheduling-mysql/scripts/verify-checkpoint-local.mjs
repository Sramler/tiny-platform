#!/usr/bin/env node
// 真 MySQL / 独立 JVM。只操作本脚本创建的随机示例库、账号，finally 对称清理。
import { spawnSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { resolve, delimiter } from 'node:path';
import { fileURLToPath } from 'node:url';

// Only after explicitly agreeing the isolated fault-injection scope; never dev business acceptance.
if (process.env.ALLOW_ISOLATED_COMPONENT_TEST !== '1') {
  console.error('Isolated fault probe disabled by default. Use IDEA DEBUG/dev tiny_web for local business acceptance; agree isolated fault testing before enabling ALLOW_ISOLATED_COMPONENT_TEST=1.');
  process.exit(2);
}

const root=resolve(fileURLToPath(new URL('../../..',import.meta.url)));
process.loadEnvFile(resolve(root,'tiny-platform-ui/.env.e2e.local'));
const password=process.env.DB_PASSWORD||process.env.E2E_DB_PASSWORD;
if(!password) throw new Error('Missing local DB credentials');
const mysql=process.env.MYSQL_BIN||'/Users/bliu/software/mysql/3306/bin/mysql';
const java=resolve(process.env.JAVA_HOME||'/Users/bliu/software/java/jdk-21.0.5.jdk/Contents/Home','bin/java');
const suffix=randomBytes(6).toString('hex');
const database='tp_example_'+suffix, user='ex_'+suffix, secret=randomBytes(24).toString('hex');
function sql(statement) {
  const result=spawnSync(mysql,['--no-defaults','-h127.0.0.1','-P3306','-u'+(process.env.DB_USER||process.env.E2E_DB_USER||'root'),'-N','-B'],
    {input:statement,encoding:'utf8',timeout:30000,env:{...process.env,MYSQL_PWD:password}});
  if(result.status!==0) throw new Error('Isolated database operation failed (credentials suppressed)');
  return result.stdout.trim();
}
const module=resolve(root,'examples/scheduling-mysql');
const cp=[resolve(module,'target/test-classes'),resolve(module,'target/classes'),
  // 当前工作区适配器优先，避免 dependency:build-classpath 指向本地仓库旧制品而漏验本轮修改。
  resolve(root,'tiny-scheduling/tiny-scheduling-executors/target/classes'),
  resolve(root,'tiny-scheduling/tiny-scheduling-api/target/classes'),
  readFileSync(resolve(module,'target/checkpoint-classpath.txt'),'utf8').trim()].join(delimiter);
const env={...process.env,PROBE_URL:`jdbc:mysql://127.0.0.1:3306/${database}?useSSL=false&allowPublicKeyRetrieval=true`,PROBE_USER:user,PROBE_PASSWORD:secret};
function probe(operation,expected=0) {
  const result=spawnSync(java,['-cp',cp,'com.tiny.platform.examples.mysql.CheckpointCrashProbe',operation],
    {env,encoding:'utf8',timeout:90000,maxBuffer:4*1024*1024});
  if(result.status!==expected) throw new Error(`Probe ${operation} failed: ${result.stderr?.replaceAll(secret,'[redacted]').slice(-2500)}`);
  if(operation==='pause-crash' && !result.stdout.includes('CHECKPOINT_COMMITTED rows=30')) throw new Error('Crash occurred before checkpoint');
  if(operation==='batch-crash' && !result.stdout.includes('UNCOMMITTED_BATCH rows=50')) throw new Error('Crash occurred before transaction write');
  console.log(result.stdout.split('\n').filter(line=>line.startsWith('PASS')||line.startsWith('CHECKPOINT_')||line.startsWith('UNCOMMITTED_')).join('\n'));
}
let createdDb=false,createdUser=false;
try {
  sql(`CREATE DATABASE ${database} CHARACTER SET utf8mb4;`); createdDb=true;
  sql(`CREATE USER '${user}'@'127.0.0.1' IDENTIFIED BY '${secret}';`); createdUser=true;
  sql(`GRANT ALL ON ${database}.* TO '${user}'@'127.0.0.1';`);
  probe('migrate'); probe('migrate');
  sql(`REVOKE ALL PRIVILEGES ON ${database}.* FROM '${user}'@'127.0.0.1'; GRANT SELECT,INSERT,UPDATE,DELETE ON ${database}.* TO '${user}'@'127.0.0.1';`);
  probe('pause-crash',73); probe('batch-crash',74); probe('resume');
  for(const mode of ['bean','http','grpc']) probe(mode);
} finally {
  try {
    if(createdUser) sql(`DROP USER '${user}'@'127.0.0.1';`);
  } finally {
    if(createdDb) sql(`DROP DATABASE ${database};`);
  }
  console.log('CLEANUP isolated database and dedicated account');
}
