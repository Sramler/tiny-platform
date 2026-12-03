#!/bin/sh
# 用途：历史初始库 tiny_platform 的一次性 Liquibase 高权限迁移修复。
# 用法：sh deploy/standard/migrate-once.sh；须明确批准临时 SUPER，先暂停应用。
# 不适用于当前标准版 tiny_web，不是每次部署都应运行的脚本。
# 依赖：kubectl、OpenSSL、Maven；先备份，再通过回环 13316 连接集群 MySQL。
# 迁移日志和数据库备份写入 .local/，不得公开；本脚本不连接宿主数据库。
# Explicitly approved, one-time repair of the initial cluster migration.
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
root=$(CDPATH= cd -- "$base/../.." && pwd)
local_dir=$base/.local
k() { kubectl --kubeconfig "$local_dir/kubeconfig" -n tiny-platform "$@"; }
sql() {
    k exec -i mysql-0 -- sh -ec 'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysql -uroot --batch --skip-column-names'
}
test "$(printf "SELECT COUNT(*) FROM mysql.user WHERE user='tiny_migrate_243';" | sql)" = 0 || {
    echo 'Migration account already exists; refusing to reuse/unlock it.' >&2; exit 1;
}
mkdir -p "$local_dir/backups"
backup=$local_dir/backups/before-243-$(date +%Y%m%d%H%M%S).sql
k exec mysql-0 -- sh -ec 'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysqldump -uroot --single-transaction --routines --triggers --no-tablespaces --set-gtid-purged=OFF tiny_platform' > "$backup"
test -s "$backup"
grep -q 'Dump completed' "$backup"
echo "Database backup saved: $backup"
account_created=0
forward_pid=
cleanup() {
# 成功或失败都尝试撤销高权限、锁定账号、停止转发、删除临时密码文件。
# 保留审计表 TRIGGER 权限，因为触发器依赖 DEFINER；不能直接删除该账号。
# SIGKILL/主机断电无法触发 trap；异常中断后必须人工核验权限与转发状态。
    result=$?
    trap - 0
    if [ "$account_created" = 1 ]; then
        if ! printf '%s\n' "REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'tiny_migrate_243'@'127.0.0.1'; GRANT TRIGGER ON tiny_platform.numbering_regulatory_audit TO 'tiny_migrate_243'@'127.0.0.1'; ALTER USER 'tiny_migrate_243'@'127.0.0.1' ACCOUNT LOCK;" | sql; then
            echo 'CRITICAL: migration privilege cleanup failed; operator action required.' >&2
            result=1
        fi
    fi
    if [ -n "$forward_pid" ]; then kill "$forward_pid" 2>/dev/null || true; wait "$forward_pid" 2>/dev/null || true; fi
    rm -f "$local_dir/migration-password"
    exit "$result"
}
trap cleanup 0
trap 'exit 130' INT
trap 'exit 143' TERM
openssl rand -hex -out "$local_dir/migration-password" 32
password=$(cat "$local_dir/migration-password")
case $password in *[!0-9a-f]*|'') exit 1;; esac
printf "CREATE USER 'tiny_migrate_243'@'127.0.0.1' IDENTIFIED BY '%s';\n" "$password" | sql
account_created=1
printf '%s\n' "GRANT ALL PRIVILEGES ON tiny_platform.* TO 'tiny_migrate_243'@'127.0.0.1'; GRANT SUPER ON *.* TO 'tiny_migrate_243'@'127.0.0.1';" | sql
k port-forward --address=127.0.0.1 service/mysql 13316:3306 > "$local_dir/migration-forward.log" 2>&1 &
forward_pid=$!
attempt=0
until grep -q 'Forwarding from' "$local_dir/migration-forward.log"; do
    kill -0 "$forward_pid"
    attempt=$((attempt + 1)); [ "$attempt" -lt 20 ]; sleep 1
done
export E2E_DB_HOST=127.0.0.1 E2E_DB_PORT=13316 E2E_DB_NAME=tiny_platform E2E_DB_USER=tiny_migrate_243
E2E_DB_PASSWORD=$password; export E2E_DB_PASSWORD
unset password
mvn -B -f "$root/tiny-platform-boot/pom.xml" liquibase:update > "$local_dir/migration.log" 2>&1
unset E2E_DB_PASSWORD
echo 'Liquibase update succeeded; revoking temporary privileges.'
