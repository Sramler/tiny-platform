#!/bin/sh
# 用途：将已审核的本地 mysqldump 快照导入集群中尚不存在的 tiny_web。
# 用法：sh deploy/standard/clone-local-db.sh /绝对路径/备份.sql
# 这是一次性数据变更，不是日常部署步骤；运行前核对快照来源、大小和目标容量。
# 依赖：kubectl、sed、mkfifo；SQL 在 mysql-0 中执行，宿主源库不被连接或修改。
# “Dump completed”只检查结束标记，不是备份真实性或兼容性校验。
# 失败会保留部分目标库供检查，不自动删库、覆盖重试、授予权限或切换应用。
# Restore an approved snapshot into a NEW cluster database. Never touch source.
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
snapshot=${1:?Usage: clone-local-db.sh SNAPSHOT.sql}
test -s "$snapshot"
tail -n 5 "$snapshot" | grep -q 'Dump completed'
k() { kubectl --kubeconfig "$base/.local/kubeconfig" -n tiny-platform "$@"; }
sql() {
    k exec -i mysql-0 -- sh -ec 'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysql -uroot --batch --skip-column-names'
}
test "$(printf "%s\n" "SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='tiny_web';" | sql)" = 0 || {
    echo 'Target tiny_web already exists; refusing to overwrite or resume blindly.' >&2; exit 1;
}
printf '%s\n' 'CREATE DATABASE tiny_web CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;' | sql
# Only rewrite mysqldump executable-comment DEFINER declarations. Data INSERT
# lines are untouched. Preserve the source root security context using the
# existing destination root@localhost, not a new login or extra app privilege.
scratch=$(mktemp -d "$base/.local/clone-stream.XXXXXX")
trap 'rm -f "$scratch/input"; rmdir "$scratch"' 0
mkfifo "$scratch/input"
# 通过命名管道流式导入大文件，不再生成一份完整 SQL 副本。
LC_ALL=C sed '/^\/\*![0-9].*DEFINER=/s/DEFINER=`root`@`127\.0\.0\.1`/DEFINER=`root`@`localhost`/g' "$snapshot" > "$scratch/input" &
producer=$!
if ! k exec -i mysql-0 -- sh -ec 'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysql -uroot tiny_web' < "$scratch/input" > "$base/.local/clone-import.log" 2>&1; then
    kill "$producer" 2>/dev/null || true
    wait "$producer" 2>/dev/null || true
    echo 'Import failed; partial target retained for inspection. Application NOT switched.' >&2
    exit 1
fi
wait "$producer"
# 必须同时确认导入进程和 sed 生产进程成功；详细日志可能敏感，禁止分享原文。
echo 'Snapshot imported. Application NOT switched; case compatibility and worker isolation still require validation.'
