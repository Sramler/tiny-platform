#!/bin/sh
# 显式执行同镜像滚动重启，连续探测真实 NodePort，不重试失败请求。
# 不登录、不写业务数据；不能替代真实 Session、长请求或新旧版本兼容验收。
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
node_ip=$(k get node tiny-aio -o jsonpath='{.status.addresses[?(@.type=="InternalIP")].address}')
run=$(mktemp -d "$base/.local/rollout.XXXXXX")
sampler=
cleanup() { touch "$run/stop"; if [ -n "$sampler" ]; then wait "$sampler" || true; fi; }
trap cleanup 0
trap 'exit 130' INT
trap 'exit 143' TERM
test "$(k -n tiny-platform get deploy tiny-platform -o jsonpath='{.status.readyReplicas}')" = 2
(
  while [ ! -e "$run/stop" ]; do
    for route in login readyz sys/users/current; do
      accept=application/json; expected=200
      case $route in login) accept=text/html;; sys/users/current) expected=401;; esac
      code=$(curl --silent --show-error --connect-timeout 3 --max-time 5 \
        --cacert "$base/.local/tls.crt" -H "Accept: $accept" -o /dev/null -w '%{http_code}' \
        "https://$node_ip:30443/$route" 2>> "$run/errors.log") || code=000
      printf '%s %s %s %s\n' "$(date -u +%FT%TZ)" "$route" "$expected" "$code" >> "$run/requests.log"
    done
    sleep 0.3
  done
) &
sampler=$!
sleep 2
k -n tiny-platform rollout restart deployment/tiny-platform > "$run/rollout.log"
k -n tiny-platform rollout status deployment/tiny-platform --timeout=300s >> "$run/rollout.log"
sleep 5
touch "$run/stop"
wait "$sampler"
sampler=
awk '{n++; if ($3 != $4) bad++} END {printf "requests=%d failures=%d\n", n, bad; if (n == 0 || bad > 0) exit 1}' "$run/requests.log"
echo "Evidence: $run"
