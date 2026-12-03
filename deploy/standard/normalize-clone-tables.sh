#!/bin/sh
# 用途：将克隆库 tiny_web 中的 ACT_* 和 Liquibase 框架表名统一为大写。
# 用法：sh deploy/standard/normalize-clone-tables.sh（仅在完整导入后执行）。
# 背景：macOS 源库不区分大小写，Linux 目标库区分；先备份并停止访问目标库的应用。
# 只重命名匹配的表，不修改业务行、不授权；生成 SQL 保留在 .local/clone-normalize.sql。
# 这是 DDL 操作，不提供事务回滚；已有目标同名表会报错，须人工核对后处理。
# Only rename framework-owned tables in the isolated clone; data is unchanged.
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
sql() {
    kubectl --kubeconfig "$base/.local/kubeconfig" -n tiny-platform exec -i mysql-0 -- sh -ec 'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysql -uroot --batch --skip-column-names'
}
sql > "$base/.local/clone-normalize.sql" <<'SQL'
SELECT CONCAT('RENAME TABLE `tiny_web`.`',TABLE_NAME,'` TO `tiny_web`.`',UPPER(TABLE_NAME),'`;')
FROM information_schema.tables
WHERE TABLE_SCHEMA='tiny_web' AND TABLE_TYPE='BASE TABLE'
AND (LEFT(TABLE_NAME,4)='act_' OR TABLE_NAME IN ('databasechangelog','databasechangeloglock'))
AND BINARY TABLE_NAME <> BINARY UPPER(TABLE_NAME);
SQL
sql < "$base/.local/clone-normalize.sql"
echo 'Clone framework table names normalized. No database permissions changed.'
