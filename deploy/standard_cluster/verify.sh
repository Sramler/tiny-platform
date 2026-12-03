#!/bin/sh
# 只读运行态检查；不能替代真实登录、任务和故障演练。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
. "$base/cluster.conf"
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
for node in "$CONTROL_NODE" "$WORKER_NODE"; do
    test "$(k get node "$node" -o jsonpath='{.status.conditions[?(@.type=="Ready")].status}')" = True
    container exec "$node" uname -r
done
k -n tiny-platform get pods -l app=tiny-platform -o json | jq -e --arg a "$CONTROL_NODE" --arg b "$WORKER_NODE" '
  [.items[] | select(.metadata.deletionTimestamp == null)] as $p |
  ($p|length)==2 and ([$p[].spec.nodeName]|sort)==([$a,$b]|sort) and
  ([$p[].status.containerStatuses[] | select(.name=="app") | .imageID]|unique|length)==1 and
  all($p[]; any(.status.conditions[]?; .type=="Ready" and .status=="True"))' >/dev/null
test "$(k get ippool default-ipv4-ippool -o jsonpath='{.spec.vxlanMode}')" = Always
k -n tiny-platform get backendtrafficpolicy tiny-platform-failover -o json | jq -e '
  .metadata.generation as $g |
  .spec.timeout.tcp.connectTimeout=="1s" and .spec.healthCheck.panicThreshold==0 and
  .spec.retry==null and
  any(.status.ancestors[]?.conditions[]?; .type=="Accepted" and .status=="True" and .observedGeneration==$g)' >/dev/null
test "$(k -n tiny-platform get sts mysql -o jsonpath='{.status.readyReplicas}')" = 1
k get nodes -o wide
k -n tiny-platform get pods -o wide
k top nodes
control_ip=$(container inspect "$CONTROL_NODE" | jq -r \
    '.[0].status.networks[]? | select(.network == "default") | .ipv4Address' | cut -d/ -f1)
test -n "$control_ip"
# Existing local certificate covers localhost, not a DHCP-reassigned node IP.
# --resolve preserves TLS verification while connecting to the current node address.
curl -fsS --max-time 10 --cacert "$base/../gateway/.local/tls.crt" \
    --resolve "localhost:30443:$control_ip" \
    -H 'Accept: text/html' 'https://localhost:30443/login' -o /dev/null
echo 'Two-node baseline verified; login/rolling/failure evidence is recorded separately.'
