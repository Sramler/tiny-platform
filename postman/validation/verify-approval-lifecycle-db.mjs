import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';

const password = process.env.DB_PASSWORD || process.env.E2E_DB_PASSWORD;
const login = process.env.DB_USER || process.env.E2E_DB_USER || 'root';
const host = process.env.DB_HOST || process.env.E2E_DB_HOST || '127.0.0.1';
assert.ok(password,'需要本机 dev 数据库凭据');
assert.ok(['127.0.0.1','localhost','::1'].includes(host),'仅支持本机 dev');
const reason = process.argv[2];
assert.ok(!reason || /^Postman dev approval [\da-f-]{36}$/i.test(reason),'本轮标识格式错误');

const runQueries = sql => {
  const result = spawnSync(process.env.MYSQL_BIN || 'mysql',[
    '--protocol=TCP','--connect-timeout=5','-N','-B','-h',host,
    '-P',process.env.DB_PORT || process.env.E2E_DB_PORT || '3306','-u',login,
    '-D',process.env.DB_NAME || process.env.E2E_DB_NAME || 'tiny_web',
    '-e','START TRANSACTION READ ONLY; ' + sql + '; ROLLBACK;',
  ],{encoding:'utf8',timeout:10000,env:{...process.env,MYSQL_PWD:password}});
  assert.equal(result.status,0,'本机 MySQL 只读查询失败');
  return result.stdout.trim().split('\n').map(line=>line.split('\t'));
};

const [[active], [pending]] = runQueries(`
  SELECT COUNT(*) FROM role_assignment
    WHERE principal_id=3290 AND role_id=4093 AND status='ACTIVE'
      AND start_time<=CURRENT_TIMESTAMP AND (end_time IS NULL OR end_time>CURRENT_TIMESTAMP);
  SELECT COUNT(*) FROM platform_role_assignment_request
    WHERE target_user_id=3290 AND role_id=4093 AND status='PENDING'
`);
assert.equal(active,'0','dev 测试分配仍生效');
assert.equal(pending,'0','dev 测试申请仍待处理');
if (reason) {
  const rows = runQueries(`
    SELECT action_type,status,requested_by,reviewed_by,
           IFNULL(target_assignment_id,''),IFNULL(target_assignment_revision,'')
    FROM platform_role_assignment_request
    WHERE target_user_id=3290 AND role_id=4093
      AND reason IN ('${reason}','${reason} revoke')
    ORDER BY id
  `);
  assert.equal(rows.length,2,'应有本轮 GRANT 和 REVOKE 各一条');
  assert.deepEqual(rows.map(row=>row.slice(0,4)),[
    ['GRANT','APPLIED','1481','3289'],['REVOKE','APPLIED','1481','3289'],
  ]);
  const assignmentId = rows[1][4];
  assert.match(assignmentId,/^[1-9]\d*$/);
  assert.match(rows[1][5],/^[1-9]\d*$/);
  const [[remaining]] = runQueries(`SELECT COUNT(*) FROM role_assignment
    WHERE id=${assignmentId} AND principal_id=3290 AND role_id=4093`);
  assert.equal(remaining,'0','被正式撤销的精确分配仍存在');
  console.log('本轮申请、独立审批、精确撤销及来源终态核对通过');
}
console.log('专用目标无有效分配、无待处理申请');
