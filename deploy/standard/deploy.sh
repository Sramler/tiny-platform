#!/bin/sh
# 用途：更新应用 Secret、Deployment 和 Service，等待滚动状态就绪。
# 用法：sh deploy/standard/deploy.sh IMAGE_VERSION [standard|fresh|clone]
# 前置：prepare.sh 已完成；对应版本镜像已由 build.sh 导入节点。
# standard（默认）：平台标准版，使用 tiny_web / tiny_clone，正常执行后台任务。
# clone：同一 tiny_web 和账号，但启用 clone-paused 暂停自动后台任务。
# fresh：使用原 tiny_platform / tiny 账号；不会创建新库或清空已有数据。
# standard/clone 需要预先准备 tiny-clone-auth Secret；本脚本不授予数据库权限。
# 部署会替换应用 Pod；失败不会自动回滚。旧镜像回退不等同于数据库回滚。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
version=${1:?Usage: deploy.sh IMAGE_VERSION}
# Platform Standard Edition: normal execution using the migrated database.
mode=${2:-standard}
case $mode in standard|fresh|clone) ;; *) echo 'Mode must be standard, fresh or clone (paused)' >&2; exit 1;; esac
case $version in *[!a-zA-Z0-9_.-]*|'') echo 'Invalid image version' >&2; exit 1;; esac
local_dir=$base/.local
# 所有 Kubernetes 操作固定使用项目 kubeconfig 与 tiny-platform 命名空间。
k() { kubectl --kubeconfig "$local_dir/kubeconfig" -n tiny-platform "$@"; }
# Key files are generated once by prepare.sh, not on each rollout.
k create secret generic tiny-platform-keys --from-file="$local_dir/keys/private.pem" --from-file="$local_dir/keys/public.pem" --dry-run=client -o yaml > "$local_dir/keys.yaml"
k apply -f "$local_dir/keys.yaml"
rm -f "$local_dir/keys.yaml"
k create secret tls tiny-platform-tls --cert="$local_dir/tls/tls.crt" --key="$local_dir/tls/tls.key" --dry-run=client -o yaml > "$local_dir/tls.yaml"
k apply -f "$local_dir/tls.yaml"
rm -f "$local_dir/tls.yaml"
sed "s/__VERSION__/$version/g" "$base/workload.yaml" > "$local_dir/workload.yaml"
# 只渲染 .local 下的清单，不改写 workload.yaml 模板；数据库模式与暂停模式分开处理。
if [ "$mode" != fresh ]; then
    sed -e 's@mysql:3306/tiny_platform?@mysql:3306/tiny_web?@' \
        -e 's/SPRING_DATASOURCE_USERNAME, value: tiny}/SPRING_DATASOURCE_USERNAME, value: tiny_clone}/' \
        -e 's/secretName: mysql-auth/secretName: tiny-clone-auth/' \
        "$local_dir/workload.yaml" > "$local_dir/workload-clone.yaml"
    mv "$local_dir/workload-clone.yaml" "$local_dir/workload.yaml"
fi
if [ "$mode" = clone ]; then
    sed 's/prod,all-in-one/prod,all-in-one,clone-paused/' "$local_dir/workload.yaml" > "$local_dir/workload-clone.yaml"
    mv "$local_dir/workload-clone.yaml" "$local_dir/workload.yaml"
fi
k apply -f "$local_dir/workload.yaml"
k rollout status deployment/tiny-platform --timeout=600s
# 就绪仅代表探针通过；真实登录、MFA 和业务流程仍需单独验收。
