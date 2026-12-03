#!/bin/sh
# 在已经配置好网关/数据库的 standard_extend 上启用跨节点调度；不重建镜像、不迁移数据库。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
. "$base/cluster.conf"
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
bash "$base/verify-chain-integrity.sh"
for node in "$CONTROL_NODE" "$WORKER_NODE"; do
    test "$(k get node "$node" -o jsonpath='{.status.conditions[?(@.type=="Ready")].status}')" = True
done
test "$(k get ippool default-ipv4-ippool -o jsonpath='{.spec.vxlanMode}')" = Always
# 不隐式替换发布制品；两个运行时必须已导入当前应用镜像。
image=$(k -n tiny-platform get deploy tiny-platform -o jsonpath='{.spec.template.spec.containers[?(@.name=="app")].image}')
case $image in tiny-platform-app:*) image="docker.io/library/$image";; esac
for node in "$CONTROL_NODE" "$WORKER_NODE"; do
    container exec "$node" ctr -n k8s.io images list -q | grep -Fx "$image" >/dev/null
done
k -n tiny-platform patch envoyproxy tiny-platform --type merge --patch-file "$base/gateway-patch.yaml" --dry-run=server -o name
k -n tiny-platform patch deployment tiny-platform --type strategic --patch-file "$base/app-patch.yaml" --dry-run=server -o name
k -n tiny-platform patch envoyproxy tiny-platform --type merge --patch-file "$base/gateway-patch.yaml"
k -n tiny-platform patch deployment tiny-platform --type strategic --patch-file "$base/app-patch.yaml"
sh "$base/gateway-failover.sh" apply
k -n tiny-platform rollout status deployment/tiny-platform --timeout=600s
sh "$base/verify.sh"
