#!/bin/sh
# 单节点本地集群指标：固定官方版本，两个 TLS 链路均校验证书。
# 依赖：kubectl、container、curl、openssl、jq；不启用 HPA。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
local_dir="$base/.local"
case ${1:-status} in
  install)
    mkdir -p "$local_dir"
    if [ ! -s "$local_dir/components.yaml" ]; then
      curl -fL --connect-timeout 10 --max-time 120 https://github.com/kubernetes-sigs/metrics-server/releases/download/v0.9.0/components.yaml -o "$local_dir/components.yaml.part"
      mv "$local_dir/components.yaml.part" "$local_dir/components.yaml"
    fi
    # 从节点现有公开证书链提取 CA，不读取或复制 kubelet 私钥。
    container exec tiny-aio cat /var/lib/kubelet/pki/kubelet.crt > "$local_dir/kubelet-chain.pem"
    awk '/BEGIN CERTIFICATE/{n++} n>1{print}' "$local_dir/kubelet-chain.pem" > "$local_dir/kubelet-ca.crt"
    openssl verify -CAfile "$local_dir/kubelet-ca.crt" -verify_hostname tiny-aio "$local_dir/kubelet-chain.pem"
    node_ip=$(k get node tiny-aio -o jsonpath='{.status.addresses[?(@.type=="InternalIP")].address}')
    test -n "$node_ip"
    # 独立的本地聚合 API 服务证书；私钥仅保存在忽略目录及集群 Secret。
    if [ ! -s "$local_dir/tls.crt" ]; then
      (umask 077; openssl req -x509 -newkey rsa:3072 -nodes -days 365 \
        -subj /CN=metrics-server.kube-system.svc \
        -addext 'subjectAltName=DNS:metrics-server.kube-system.svc' \
        -keyout "$local_dir/tls.key" -out "$local_dir/tls.crt")
    fi
    openssl x509 -checkend 86400 -noout -in "$local_dir/tls.crt"
    cp "$base/kustomization.yaml" "$base/deployment-patch.yaml" "$local_dir/"
    ca_bundle=$(openssl base64 -A -in "$local_dir/tls.crt")
    jq -n --arg ca "$ca_bundle" '{apiVersion:"apiregistration.k8s.io/v1",kind:"APIService",metadata:{name:"v1beta1.metrics.k8s.io"},spec:{insecureSkipTLSVerify:false,caBundle:$ca}}' > "$local_dir/api-patch.json"
    jq -n --arg ip "$node_ip" '{apiVersion:"apps/v1",kind:"Deployment",metadata:{name:"metrics-server",namespace:"kube-system"},spec:{template:{spec:{hostAliases:[{ip:$ip,hostnames:["tiny-aio"]}]}}}}' > "$local_dir/node-patch.json"
    k apply --dry-run=server -k "$local_dir" >/dev/null
    k apply -k "$local_dir"
    k -n kube-system rollout status deployment/metrics-server --timeout=180s
    k wait apiservice/v1beta1.metrics.k8s.io --for=condition=Available --timeout=90s
    ;;
  status)
    k -n kube-system get deployment,pods -l k8s-app=metrics-server
    k get apiservice v1beta1.metrics.k8s.io
    k top nodes
    k top pods -A
    ;;
  *) echo 'Usage: metrics-server.sh install|status' >&2; exit 1 ;;
esac
