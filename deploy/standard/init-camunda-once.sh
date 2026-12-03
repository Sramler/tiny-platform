#!/bin/sh
# 用途：历史初始环境的一次性 Camunda schema 初始化，不是日常启动步骤。
# 用法：sh deploy/standard/init-camunda-once.sh；先明确批准并将应用缩容为 0。
# 警告：备份固定为 tiny_platform，但建表作用于 Deployment 当前连接的数据库。
# 因此禁止直接用于当前连接 tiny_web 的标准版，须先核对目标与备份一致性。
# 初始化使用应用账号（备份使用 root），临时允许 schema-update 并关闭 Camunda JobExecutor。
# 这不等于关闭所有后台任务，也不提供 DDL 回滚；不得使用 create-drop。
# Explicit operator action: initialize the deployed engine's schema, then restore
# normal schema-update=false. Never use create-drop or privileged DB credentials.
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
local_dir=$base/.local
k() { kubectl --kubeconfig "$local_dir/kubeconfig" -n tiny-platform "$@"; }
test "$(k get deployment tiny-platform -o jsonpath='{.spec.replicas}')" = 0 || {
    echo 'Pause the application before schema initialization.' >&2; exit 1;
}
mkdir -p "$local_dir/backups"
backup=$local_dir/backups/before-camunda-$(date +%Y%m%d%H%M%S).sql
k exec mysql-0 -- sh -ec 'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysqldump -uroot --single-transaction --routines --triggers --no-tablespaces --set-gtid-purged=OFF tiny_platform' > "$backup"
grep -q 'Dump completed' "$backup"
echo "Database backup saved: $backup"
cleanup() {
# 退出时暂停应用并移除两个临时变量，不会自动恢复原副本数或先前的同名变量值。
# trap 不覆盖 SIGKILL/断电；异常中断须核对部署环境变量，不可盲目重复执行。
    result=$?
    trap - 0
    k scale deployment/tiny-platform --replicas=0 || result=1
    k set env deployment/tiny-platform CAMUNDA_BPM_DATABASE_SCHEMA_UPDATE- CAMUNDA_BPM_JOB_EXECUTION_ENABLED- || result=1
    exit "$result"
}
trap cleanup 0
trap 'exit 130' INT
trap 'exit 143' TERM
k set env deployment/tiny-platform CAMUNDA_BPM_DATABASE_SCHEMA_UPDATE=true CAMUNDA_BPM_JOB_EXECUTION_ENABLED=false
k scale deployment/tiny-platform --replicas=1
k rollout status deployment/tiny-platform --timeout=180s
echo 'Initialization startup passed; restoring the normal paused configuration.'
