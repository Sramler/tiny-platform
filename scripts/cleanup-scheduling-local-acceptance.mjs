// Exact local fixture teardown, not an operational force-terminate facility.
// Default is read-only. UNKNOWN/active work and external references always block apply.
import {execFileSync} from 'node:child_process';
import {loadEnvFile} from 'node:process';
import assert from 'node:assert/strict';
loadEnvFile(new URL('../tiny-platform-ui/.env.e2e.local',import.meta.url));
const args=process.argv.slice(2), prefix=args.find(v=>/^e2e_unload_[0-9a-f]{12}$/.test(v));
assert(prefix,'Exact e2e_unload_<12 hex> fixture prefix required');
assert.notEqual(prefix,'e2e_unload_b515337c683d','User-approved UNKNOWN quarantine: never clean');
const apply=args.includes('--apply'), db='tp_example_'+prefix.slice('e2e_unload_'.length), user='ex_'+prefix.slice('e2e_unload_'.length);
const env={...process.env,MYSQL_PWD:process.env.DB_PASSWORD||process.env.E2E_DB_PASSWORD};
assert(env.MYSQL_PWD,'Local database credential required');
const mysql=process.env.MYSQL_BIN||'/Users/bliu/software/mysql/3306/bin/mysql';
function sql(input){return execFileSync(mysql,['--no-defaults','--connect-timeout=5','-h127.0.0.1','-uroot','-N','-B','tiny_web'],{input,env,encoding:'utf8',timeout:30000});}
if(apply) {
  assert(args.includes('--offline'),'Apply requires --offline and no local backend listener');
  try {const listening=execFileSync('/usr/sbin/lsof',['-nP','-iTCP:9000','-sTCP:LISTEN'],{encoding:'utf8'});assert(!listening.trim(),'Stop local backend before fixture cleanup');}
  catch(error){if(error.status!==1)throw error;}
}
const targets={
  tasks:`SELECT id FROM scheduling_task WHERE tenant_id IS NULL AND LEFT(code,${prefix.length})='${prefix}' AND (code='${prefix}' OR SUBSTRING(code,${prefix.length+1},1)='-')`,
  chains:`SELECT id FROM scheduling_chain WHERE tenant_id IS NULL AND LEFT(code,${prefix.length})='${prefix}' AND (code='${prefix}' OR SUBSTRING(code,${prefix.length+1},1)='-')`,
  versions:'SELECT id FROM scheduling_chain_version WHERE chain_id IN (SELECT id FROM clean_chains)',
  nodes:'SELECT id FROM scheduling_chain_node WHERE chain_version_id IN (SELECT id FROM clean_versions)',
  edges:'SELECT id FROM scheduling_chain_edge WHERE chain_version_id IN (SELECT id FROM clean_versions)',
  runs:'SELECT id FROM scheduling_chain_run WHERE chain_id IN (SELECT id FROM clean_chains)',
  instances:'SELECT id FROM scheduling_task_instance WHERE task_id IN (SELECT id FROM clean_tasks) OR chain_id IN (SELECT id FROM clean_chains)'
};
let setup='SET SESSION TRANSACTION ISOLATION LEVEL SERIALIZABLE; START TRANSACTION;\n';
for(const [name,query] of Object.entries(targets))setup+=`CREATE TEMPORARY TABLE clean_${name}(id BIGINT PRIMARY KEY); INSERT INTO clean_${name} ${query};\n`;
const guards={
  automatic_tasks:'SELECT id FROM scheduling_task WHERE id IN (SELECT id FROM clean_tasks) AND (auto_schedule_enabled=1 OR schedule_type<>\'NONE\')',
  automatic_chains:"SELECT id FROM scheduling_chain WHERE id IN (SELECT id FROM clean_chains) AND (NULLIF(cron_expression,'') IS NOT NULL OR fixed_rate_seconds IS NOT NULL)",
  active_instances:"SELECT id FROM scheduling_task_instance WHERE id IN (SELECT id FROM clean_instances) AND (status NOT IN ('SUCCESS','FAILED','CANCELLED','SKIPPED') OR execution_active=1)",
  uncertain_handlers:"SELECT instance_id FROM scheduling_handler_execution WHERE instance_id IN (SELECT id FROM clean_instances) AND (phase NOT IN ('SUCCESS','FAILED','CANCELLED') OR consumed=0 OR local_exited=0)",
  active_runs:"SELECT id FROM scheduling_chain_run WHERE id IN (SELECT id FROM clean_runs) AND status NOT IN ('SUCCESS','FAILED','PARTIAL_FAILED','CANCELLED')",
  external_task_reference:'SELECT id FROM scheduling_chain_node WHERE task_id IN (SELECT id FROM clean_tasks) AND chain_version_id NOT IN (SELECT id FROM clean_versions)',
  external_child_reference:'SELECT id FROM scheduling_chain_node WHERE child_version_id IN (SELECT id FROM clean_versions) AND id NOT IN (SELECT id FROM clean_nodes)',
  external_run_reference:'SELECT id FROM scheduling_chain_run WHERE parent_instance_id IN (SELECT id FROM clean_instances) AND id NOT IN (SELECT id FROM clean_runs)',
  external_instance_reference:'SELECT id FROM scheduling_task_instance WHERE id IN (SELECT id FROM clean_instances) AND chain_id IS NOT NULL AND chain_id NOT IN (SELECT id FROM clean_chains)'
};
for(const [label,query] of Object.entries(guards))setup+=`SELECT '${label}',COUNT(*) FROM (${query}) checked;\n`;
for(const name of Object.keys(targets))setup+=`SELECT '${name}',COUNT(*) FROM clean_${name};\n`;
const audit=sql(setup+'ROLLBACK;');console.log(audit.trim());
for(const line of audit.trim().split('\n')){const [label,count]=line.split('\t');if(label in guards)assert.equal(Number(count),0,'Cleanup blocked: '+label);}
if(!apply){if(args.includes('--fail-on-stale'))assert(audit.split('\n').filter(l=>/^(tasks|chains)\t/.test(l)).every(l=>l.endsWith('\t0')),'Owned fixture remains');process.exit(0);}
// Repeat guards inside the same serializable transaction used by deletes.
let mutation=setup+'CREATE TEMPORARY TABLE clean_guard(n INT CHECK(n=0));\n';
for(const query of Object.values(guards))mutation+=`INSERT INTO clean_guard SELECT COUNT(*) FROM (${query}) checked;\n`;
const remove=(table,column,target)=>{mutation+=`DELETE FROM ${table} WHERE ${column} IN (SELECT id FROM clean_${target});\n`;};
for(const [kind,target] of Object.entries({task:'tasks',chain:'chains',chain_version:'versions',chain_node:'nodes',chain_edge:'edges',chain_run:'runs'}))
  mutation+=`DELETE FROM scheduling_audit WHERE tenant_id IS NULL AND object_type='${kind}' AND BINARY object_id IN (SELECT BINARY CAST(id AS CHAR) FROM clean_${target});\n`;
for(const [table,column,target] of [
  ['scheduling_execution_log','instance_id','instances'],['scheduling_handler_execution','instance_id','instances'],
  ['scheduling_task_history','task_instance_id','instances'],['scheduling_task_history','chain_run_id','runs'],
  ['scheduling_task_history','task_id','tasks'],['scheduling_run_control','chain_run_id','runs'],
  ['scheduling_task_instance','id','instances'],['scheduling_chain_run','id','runs'],
  ['scheduling_chain_viewport','chain_version_id','versions'],['scheduling_chain_edge','id','edges'],
  ['scheduling_chain_node','id','nodes'],['scheduling_chain_version','id','versions'],['scheduling_chain','id','chains'],
  ['scheduling_route_stat','task_id','tasks'],['scheduling_task_param','task_id','tasks'],['scheduling_task','id','tasks']])remove(table,column,target);
mutation+='COMMIT;';sql(mutation);
console.log('PASS exact scheduling fixture removed; no execution states rewritten');
// Database drop is separately explicit, after proving this is the one owned dataset and terminal work.
if(args.includes('--drop-example-db')) {
  const existing=sql(`SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='${db}';`).trim();
  if(existing==='1') {
    const check=sql(`SELECT COUNT(*) FROM ${db}.example_dataset WHERE tenant_id IS NOT NULL OR dataset_key<>'${prefix}';
      SELECT COUNT(*) FROM ${db}.example_remote_job WHERE phase NOT IN ('SUCCESS','FAILED','CANCELLED');
      SELECT COUNT(*) FROM ${db}.example_callback_outbox WHERE state<>'ACKNOWLEDGED';
      SELECT COUNT(*) FROM ${db}.example_export_batch WHERE state='EXPORTING';`);
    assert(check.trim().split('\n').every(n=>n==='0'),'Example DB contains foreign or uncertain work; retained');
    sql(`DROP DATABASE ${db}; DROP USER IF EXISTS '${user}'@'127.0.0.1','${user}'@'localhost';`);
    console.log(`PASS owned synthetic database/accounts removed: ${db}`);
  }
}
