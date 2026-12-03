#!/bin/sh
# 汇总两个 kubelet 的公开 CA 链；不复制私钥、不关闭 TLS 校验。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
. "$base/cluster.conf"
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
mkdir -p "$base/.local"
run=$(mktemp -d "$base/.local/metrics.XXXXXX")
for node in "$CONTROL_NODE" "$WORKER_NODE"; do
    container exec "$node" cat /var/lib/kubelet/pki/kubelet.crt > "$run/$node-chain.pem"
    awk '/BEGIN CERTIFICATE/{n++} n>1{print}' "$run/$node-chain.pem" > "$run/$node-ca.pem"
    openssl verify -CAfile "$run/$node-ca.pem" -verify_hostname "$node" "$run/$node-chain.pem"
done
cat "$run/$CONTROL_NODE-ca.pem" "$run/$WORKER_NODE-ca.pem" > "$run/ca.crt"
k -n kube-system create configmap metrics-server-cluster-kubelet-ca --from-file="ca.crt=$run/ca.crt" --dry-run=client -o yaml | k apply -f -
worker_ip=$(k get node "$WORKER_NODE" -o jsonpath='{.status.addresses[?(@.type=="InternalIP")].address}')
control_ip=$(k get node "$CONTROL_NODE" -o jsonpath='{.status.addresses[?(@.type=="InternalIP")].address}')
jq -n --arg a "$CONTROL_NODE" --arg b "$WORKER_NODE" --arg ai "$control_ip" --arg bi "$worker_ip" \
    '{spec:{template:{spec:{nodeSelector:{"kubernetes.io/hostname":$a},hostAliases:[{ip:$ai,hostnames:[$a]},{ip:$bi,hostnames:[$b]}],volumes:[{name:"kubelet-ca",configMap:{name:"metrics-server-cluster-kubelet-ca"}}]}}}}' > "$run/patch.json"
k -n kube-system patch deployment metrics-server --type strategic --patch-file "$run/patch.json"
k -n kube-system rollout status deployment/metrics-server --timeout=180s
echo 'Wait for next metrics sampling interval, then run kubectl top nodes.'
