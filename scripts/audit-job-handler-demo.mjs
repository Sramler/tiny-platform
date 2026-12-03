// Read-only module residual gate. Retained demo_handler_* assets are an explicit keep namespace.
import { execFileSync } from 'node:child_process'
const password = process.env.DB_PASSWORD || process.env.E2E_DB_PASSWORD || process.env.MYSQL_ROOT_PASSWORD
if (!password) { console.error('JobHandler residual audit: DB password missing'); process.exit(2) }
try {
  const rows = execFileSync(process.env.MYSQL_BIN || 'mysql', [
    '-h', process.env.DB_HOST || process.env.E2E_DB_HOST || '127.0.0.1',
    '-P', process.env.DB_PORT || process.env.E2E_DB_PORT || '3306',
    '-u', process.env.DB_USER || process.env.E2E_DB_USER || 'root',
    '-D', process.env.DB_NAME || process.env.E2E_DB_NAME || 'tiny_web', '-N', '-B', '-e',
    "SELECT id,code FROM scheduling_task WHERE tenant_id IS NULL AND code REGEXP '^e2e_handler_demo_[0-9a-f]{8}_(BEAN|SHELL|HTTP|GRPC)_(sync|async)$' ORDER BY id",
  ], { env: { ...process.env, MYSQL_PWD: password }, encoding: 'utf8' }).trim()
  if (rows) {
    console.log('JobHandler temporary task residuals (no automatic force-unlock/delete):\n' + rows)
    if (process.argv.includes('--fail-on-stale')) process.exit(1)
  } else console.log('JobHandler temporary task residuals: 0')
} catch { console.error('JobHandler residual audit: DB/client unavailable'); process.exit(2) }
