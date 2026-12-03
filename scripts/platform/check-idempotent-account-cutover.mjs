#!/usr/bin/env node
import {createHash} from 'node:crypto';
import {spawnSync} from 'node:child_process';
import {readFileSync} from 'node:fs';
import {parseArgs} from 'node:util';
import {pathToFileURL} from 'node:url';

const id = /^[1-9][0-9]{0,18}$/;
const operation = /^(GET|HEAD|POST|PUT|PATCH|DELETE|OPTIONS|TRACE) \/[^\r\n]*:[A-Za-z0-9._:-]{8,128}$/;
const validId = value => typeof value === 'string' && id.test(value) && BigInt(value) <= 9223372036854775807n;

export function reviewedReservations(document) {
  const aliases = document.tiny?.idempotent?.['legacy-actor-aliases'] ?? {};
  const approved = new Map();
  for (const entry of document.idempotentCutover?.reviewedKeys ?? []) {
    const {sha256, accountId, alias, tenantId} = entry;
    if (typeof sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(sha256) || !validId(accountId)
        || (tenantId !== null && !validId(tenantId))
        || typeof alias !== 'string' || !alias || /[|\r\n]/.test(alias) || approved.has(sha256)) {
      throw new Error('Invalid or duplicate reviewed key');
    }
    if (alias !== accountId && !(Array.isArray(aliases[accountId]) && aliases[accountId].includes(alias))) {
      throw new Error('Reviewed actor spelling is absent from the deployed account alias configuration');
    }
    approved.set(sha256, 'http:' + (tenantId === null ? '' : tenantId + '|') + alias + '|');
  }
  return approved;
}

export function matchesReview(key, approved) {
  const prefix = approved.get(createHash('sha256').update(key, 'utf8').digest('hex'));
  return prefix !== undefined && key.startsWith(prefix) && operation.test(key.slice(prefix.length));
}

function output(command, args) {
  const run = spawnSync(command, args, {encoding:'utf8', timeout:30000, maxBuffer:32 * 1024 * 1024});
  if (run.error || run.status !== 0) throw new Error(command + ' read failed; verify the target and read-only connection');
  return run.stdout;
}

function mysqlRows(options, visit) {
  const sql = "SELECT @@server_uuid, DATABASE(), @@session.time_zone; "
    + 'SELECT HEX(id), CEIL(TIMESTAMPDIFF(MICROSECOND,CURRENT_TIMESTAMP(6),expire_time)/1000) '
    + "FROM sys_idempotent_token WHERE id LIKE 'http:%' AND expire_time > CURRENT_TIMESTAMP(6)";
  const args = options['login-path'] ? ['--login-path=' + options['login-path']] : [];
  if (options.host) args.push('--host=' + options.host);
  if (options.port) args.push('--port=' + options.port);
  if (options.user) args.push('--user=' + options.user);
  args.push('--batch','--skip-column-names','--database=' + options.database,'--execute',sql);
  const lines = output('mysql',args).trimEnd().split('\n');
  const [serverUuid,database,sessionTimeZone] = lines.shift().split('\t');
  if (!/^[a-f0-9-]{36}$/i.test(serverUuid) || database !== options.database || !sessionTimeZone) {
    throw new Error('MySQL did not return the selected database and server identity');
  }
  for (const line of lines) {
    const [hex, remaining] = line.split('\t');
    if (!/^(?:[0-9A-Fa-f]{2})+$/.test(hex) || !/^[0-9]+$/.test(remaining)) throw new Error('Invalid MySQL result');
    visit(Buffer.from(hex,'hex').toString('utf8'), Number(remaining));
  }
  return {serverUuid,database,sessionTimeZone};
}

function redisRows(options, visit) {
  const args = ['--json','-h',options.host ?? '127.0.0.1','-p',options.port ?? '6379','-n',options.db];
  if (options.tls) args.push('--tls');
  const command = (...parts) => JSON.parse(output('redis-cli',[...args,...parts]));
  let cursor = '0';
  do {
    const [next, keys] = command('SCAN',cursor,'MATCH','idempotent:http:*','COUNT','256');
    if (!Array.isArray(keys) || !/^\d+$/.test(next)) throw new Error('Invalid Redis SCAN result');
    for (const key of keys) {
      const ttl = command('PTTL',key);
      if (!Number.isSafeInteger(ttl) || ttl < -2) throw new Error('Invalid Redis PTTL result');
      if (ttl !== -2) visit(key.slice('idempotent:'.length), ttl);
    }
    cursor = String(next);
  } while (cursor !== '0');
  return {host:options.host ?? '127.0.0.1',port:options.port ?? '6379',db:options.db};
}

function main() {
  const {values:options, positionals} = parseArgs({allowPositionals:true, options:{
    review:{type:'string'}, database:{type:'string'}, 'login-path':{type:'string'},
    host:{type:'string'},port:{type:'string'},user:{type:'string'},db:{type:'string',default:'0'},
    tls:{type:'boolean',default:false},
  }});
  const store = positionals[0];
  if (positionals.length !== 1 || !['mysql','redis'].includes(store) || (store === 'mysql' && !options.database)) {
    throw new Error('Use mysql --database NAME [--login-path NAME] or redis [--host HOST --port PORT --db N --tls], optionally --review FILE');
  }
  const approved = reviewedReservations(options.review ? JSON.parse(readFileSync(options.review,'utf8')) : {});
  let active = 0, covered = 0, unbounded = 0, waitMs = 0;
  const visit = (key, ttl) => {
    active++;
    if (ttl < 0) { unbounded++; return; }
    if (matchesReview(key,approved)) { covered++; return; }
    waitMs = Math.max(waitMs,ttl);
  };
  const target = store === 'mysql' ? mysqlRows(options, visit) : redisRows(options, visit);
  const unknown = active - covered;
  console.log(JSON.stringify({store,target,active,covered,unknown,unbounded,waitMs,ready:unknown === 0}));
  if (unknown !== 0) process.exitCode = 2;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try { main(); } catch (error) { console.error(error.message); process.exitCode = 1; }
}
