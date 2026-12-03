#!/bin/sh
# 管理面板：不使用 Helm，不创建长期令牌，不操作平台业务数据。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
case ${1:-status} in
  deploy)
    k create namespace headlamp --dry-run=client -o yaml | k apply -f -
    k apply --dry-run=server -f "$base/workload.yaml" >/dev/null
    k apply -f "$base/workload.yaml"
    k -n headlamp rollout status deployment/headlamp --timeout=300s
    ;;
  access) k -n headlamp port-forward --address=127.0.0.1 service/headlamp 18080:80 ;;
  token) k -n headlamp create token viewer --duration=1h ;;
  status) k -n headlamp get deploy,pods,svc ;;
  *) echo 'Usage: headlamp.sh deploy|access|token|status' >&2; exit 1 ;;
esac
