#!/bin/sh
# 只读双实例 HTTP 冒烟：逐 Pod 验证探针与安全边界，不登录、不修改业务数据。
# 本机 18443/28443 须空闲；短暂转发仅绑定回环，退出时关闭本脚本的转发进程。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" -n tiny-platform "$@"; }
mkdir -p "$base/.local"
scratch=$(mktemp -d "$base/.local/verify.XXXXXX")
pids=
cleanup() { for pid in $pids; do kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; done; }
trap cleanup 0
trap 'exit 130' INT
trap 'exit 143' TERM
pods=$(k get pods -l app=tiny-platform -o jsonpath='{range .items[*]}{.metadata.name}{"\n"}{end}')
test "$(printf '%s\n' "$pods" | wc -l | tr -d ' ')" = 2
port=18443
for pod in $pods; do
    k port-forward --address=127.0.0.1 "pod/$pod" "$port:9443" > "$scratch/$pod.log" 2>&1 &
    pid=$!; pids="$pids $pid"
    attempt=0
    until grep -q 'Forwarding from' "$scratch/$pod.log"; do
        kill -0 "$pid"; attempt=$((attempt + 1)); test "$attempt" -lt 20; sleep 1
    done
    for route in livez readyz; do
        status=$(curl --silent --show-error --max-time 5 --cacert "$base/../standard/.local/tls/tls.crt" -o /dev/null -w '%{http_code}' "https://localhost:$port/$route")
        test "$status" = 200
    done
    status=$(curl --silent --show-error --max-time 5 --cacert "$base/../standard/.local/tls/tls.crt" -X POST -o /dev/null -w '%{http_code}' "https://localhost:$port/readyz")
    test "$status" = 403
    status=$(curl --silent --show-error --max-time 5 --cacert "$base/../standard/.local/tls/tls.crt" -H 'Accept: application/json' -o /dev/null -w '%{http_code}' "https://localhost:$port/sys/users/current")
    test "$status" = 401
    echo "$pod: readiness/liveness=200, POST probe=403, unauthenticated API=401"
    port=28443
done
echo 'Two-Pod HTTP checks passed; this is not authenticated Session or zero-downtime acceptance.'
