#!/bin/sh
# 只管理专用后端健康策略；不修改心跳、不更换镜像、不新增请求重试。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" -n tiny-platform "$@"; }
case ${1:-status} in
apply)
    k apply --dry-run=server -f "$base/backend-traffic-policy.yaml" >/dev/null
    k apply -f "$base/backend-traffic-policy.yaml"
    i=0
    until k get backendtrafficpolicy tiny-platform-failover -o json | jq -e '
      .metadata.generation as $g |
      [.status.ancestors[]?.conditions[]? | select(.type=="Accepted" and .observedGeneration==$g)] as $c |
      ($c|length)>0 and all($c[]; .status=="True")' >/dev/null; do
        i=$((i+1)); test "$i" -lt 30 || { echo 'Policy not accepted; inspect status before proceeding.' >&2; exit 1; }
        sleep 1
    done
    ;;
status) k get backendtrafficpolicy tiny-platform-failover -o yaml ;;
rollback)
    # 删除本脚本创建的单个策略，恢复此前无主动检查/默认连接超时；影响故障保护。
    k delete backendtrafficpolicy tiny-platform-failover
    ;;
*) echo 'Usage: gateway-failover.sh apply|status|rollback' >&2; exit 1 ;;
esac
