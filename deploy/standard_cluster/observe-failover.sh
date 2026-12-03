#!/bin/sh
# 只读采集：Envoy 管理端口必须仅 port-forward 到 localhost:19090。
# 用法：sh observe-failover.sh OUTPUT_DIRECTORY [SECONDS]
# 不停止节点、不写业务数据、不保存请求头/Cookie/完整配置。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
out=${1:?output directory required}
seconds=${2:-100}
case $seconds in *[!0-9]*|'') exit 1;; esac
mkdir -p "$out"
k() { kubectl --request-timeout=3s --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
end=$(($(date +%s) + seconds))
while [ "$(date +%s)" -lt "$end" ]; do
    if k get node tiny-worker-01 -o json > "$out/node.tmp" 2>> "$out/errors.log"; then
        jq -c '{observed:now,kind:"node",ready:[.status.conditions[]|select(.type=="Ready")],addresses:.status.addresses}' "$out/node.tmp" >> "$out/timeline.jsonl"
    fi
    if k -n tiny-platform get endpointslice -l kubernetes.io/service-name=tiny-platform -o json > "$out/endpoints.tmp" 2>> "$out/errors.log"; then
        jq -c '{observed:now,kind:"endpoints",endpoints:[.items[].endpoints[]|{addresses,nodeName,conditions}]}' "$out/endpoints.tmp" >> "$out/timeline.jsonl"
    fi
    if curl -fsS --max-time 3 'http://127.0.0.1:19090/clusters?format=json' > "$out/envoy.tmp" 2>> "$out/errors.log"; then
        jq -c '{observed:now,kind:"envoy",clusters:[.cluster_statuses[]|select(.name|startswith("httproute/tiny-platform/tiny-platform/"))|{name,host_statuses}]}' "$out/envoy.tmp" >> "$out/timeline.jsonl"
    fi
    sleep 1
done
