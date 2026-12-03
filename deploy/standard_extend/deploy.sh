#!/bin/sh
# 标准版扩展：复用标准版镜像/Secret/数据库，更新原 Deployment 为双实例。
# 用法：sh deploy/standard_extend/deploy.sh IMAGE_VERSION
# 前置：镜像支持 standard-extend，已导入节点；数据库迁移已独立完成。
# 不执行备份、迁移或授权，不创建第二套数据库，不默认承诺零中断。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
version=${1:?Usage: deploy.sh IMAGE_VERSION}
case $version in *[!a-zA-Z0-9_.-]*|'') exit 1;; esac
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" -n tiny-platform "$@"; }
mkdir -p "$base/.local"
# 仅确认所需 Secret 存在，不打印内容。
k get secret tiny-clone-auth tiny-platform-keys tiny-platform-tls -o name
sed "s/__VERSION__/$version/g" "$base/workload.yaml" > "$base/.local/workload.yaml"
k apply --dry-run=server -f "$base/.local/workload.yaml" > /dev/null
k apply -f "$base/.local/workload.yaml"
k rollout status deployment/tiny-platform --timeout=600s
k get deployment/tiny-platform statefulset/mysql
