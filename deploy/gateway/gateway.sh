#!/bin/sh
# 固定版本、只新增网关资源；不重建节点、不执行数据库迁移。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
mkdir -p "$base/.local"
case ${1:-status} in
  install)
    file=$base/.local/envoy-v1.8.4-install.yaml
    test -s "$file" || curl -fL https://github.com/envoyproxy/gateway/releases/download/v1.8.4/install.yaml -o "$file"
    k apply --server-side -f "$file"
    k -n envoy-gateway-system rollout status deployment/envoy-gateway --timeout=300s
    ;;
  configure)
    node_ip=$(k get node tiny-aio -o jsonpath='{.status.addresses[?(@.type=="InternalIP")].address}')
    test -n "$node_ip"
    if [ ! -s "$base/.local/tls.crt" ]; then
      openssl req -x509 -newkey rsa:3072 -nodes -days 90 -subj /CN=tiny-platform-gateway \
        -addext "subjectAltName=IP:$node_ip,DNS:localhost" \
        -keyout "$base/.local/tls.key" -out "$base/.local/tls.crt" 2>/dev/null
    fi
    openssl x509 -in "$base/.local/tls.crt" -noout -checkip "$node_ip" | grep -q 'does match'
    k -n tiny-platform create secret tls tiny-gateway-tls --cert="$base/.local/tls.crt" --key="$base/.local/tls.key" --dry-run=client -o yaml | k apply -f -
    k -n tiny-platform create configmap tiny-backend-ca --from-file=ca.crt="$base/../standard/.local/tls/tls.crt" --dry-run=client -o yaml | k apply -f -
    k apply --dry-run=server -f "$base/gateway.yaml" >/dev/null
    k apply -f "$base/gateway.yaml"
    echo "Candidate URL: https://$node_ip:30443"
    ;;
  status)
    k -n envoy-gateway-system get deploy,pods,svc
    k -n tiny-platform get gateway,httproute,backendtlspolicy
    ;;
  *) echo 'Usage: gateway.sh install|configure|status' >&2; exit 1 ;;
esac
