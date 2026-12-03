#!/bin/sh
# 只读门禁。显式注入 E2E_DB_*；不加载账号文件、不打印密码、不自动修复。
# 0=无缺口，1=发现缺口，2=连接/环境前置不满足。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
if [ -z "${E2E_DB_HOST:-}" ] || [ -z "${E2E_DB_PORT:-}" ] ||
   [ -z "${E2E_DB_USER:-}" ] || [ -z "${E2E_DB_PASSWORD:-}" ] ||
   [ -z "${E2E_DB_NAME:-}" ] || ! command -v mysql >/dev/null; then
  echo 'Missing mysql or E2E_DB_* connection variables' >&2; exit 2
fi
if ! gaps=$(MYSQL_PWD="$E2E_DB_PASSWORD" mysql --connect-timeout=5 \
  -h "$E2E_DB_HOST" -P "$E2E_DB_PORT" -u "$E2E_DB_USER" "$E2E_DB_NAME" \
  --batch --skip-column-names < "$base/verify-tenant-foundation-carriers.sql"); then
  exit 2
fi
if [ -n "$gaps" ]; then
  printf '%s\n' 'FAIL: tenant / method / URI / permission gaps:' "$gaps"
  exit 1
fi
echo 'PASS: tenant foundation carrier requirements'
