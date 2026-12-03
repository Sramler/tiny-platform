#!/bin/sh
# 原标准扩展配置 + 网关可信代理补丁一次性发布，避免两次滚动。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
version=${1:?Usage: release.sh IMAGE_VERSION}
case $version in *[!a-zA-Z0-9_.-]*|'') exit 1;; esac
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
bash "$base/../standard_cluster/verify-chain-integrity.sh"
mkdir -p "$base/.local/release"
sed "s/__VERSION__/$version/g" "$base/../standard_extend/workload.yaml" > "$base/.local/release/workload.yaml"
cp "$base/app-patch.yaml" "$base/.local/release/app-patch.yaml"
cp "$base/kustomization.yaml" "$base/.local/release/kustomization.yaml"
k apply --dry-run=server -k "$base/.local/release" >/dev/null
k apply -k "$base/.local/release"
k -n tiny-platform rollout status deployment/tiny-platform --timeout=600s
bash "$base/../standard_cluster/verify-chain-integrity.sh"
