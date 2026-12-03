#!/bin/sh
# 用途：一次性创建 tiny_web 专用账号 tiny_clone，并生成 Kubernetes Secret。
# 用法：sh deploy/standard/prepare-clone-account.sh；必须先明确批准账号创建。
# 来源固定为已核实的 Calico 10.244.0.0/16；迁移到其他集群前必须重新核对网段。
# 仅授权 SELECT/INSERT/UPDATE/DELETE，不含 DDL、SUPER 或 GRANT OPTION。
# 账号或密码文件存在时拒绝覆盖；失败后可能留下账号/文件，须检查后再处理。
# 密码保留在受限 .local/clone-auth/app-password 和 tiny-clone-auth Secret，禁止输出。
# User-approved clone-only DML account, restricted to the verified Calico pool.
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/.local/kubeconfig" -n tiny-platform "$@"; }
sql() { k exec -i mysql-0 -- sh -ec 'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysql -uroot --batch --skip-column-names'; }
test "$(printf '%s\n' "SELECT COUNT(*) FROM mysql.user WHERE user='tiny_clone';" | sql)" = 0 || {
    echo 'Account exists; refusing to overwrite credentials or permissions.' >&2; exit 1;
}
mkdir -p "$base/.local/clone-auth"
test ! -e "$base/.local/clone-auth/app-password"
openssl rand -hex -out "$base/.local/clone-auth/app-password" 32
password=$(cat "$base/.local/clone-auth/app-password")
case $password in *[!0-9a-f]*|'') exit 1;; esac
printf "CREATE USER 'tiny_clone'@'10.244.0.0/255.255.0.0' IDENTIFIED BY '%s';\n" "$password" | sql
unset password
printf '%s\n' "GRANT SELECT, INSERT, UPDATE, DELETE ON tiny_web.* TO 'tiny_clone'@'10.244.0.0/255.255.0.0';" | sql
k create secret generic tiny-clone-auth --from-file="$base/.local/clone-auth/app-password" --dry-run=client -o yaml > "$base/.local/clone-auth/secret.yaml"
k apply -f "$base/.local/clone-auth/secret.yaml"
rm -f "$base/.local/clone-auth/secret.yaml"
echo 'Created clone DML account restricted to Calico 10.244.0.0/16.'
