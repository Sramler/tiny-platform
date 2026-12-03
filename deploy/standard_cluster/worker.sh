#!/bin/sh
# 仅管理新增 Worker，绝不复制控制平面的 rootfs、etcd 或证书私钥。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
. "$base/cluster.conf"
case ${1:-status} in
up)
    test -s "$KERNEL_PATH"
    if container list --all | awk '{print $1}' | grep -qx "$WORKER_NODE"; then
        echo 'Worker exists; use start or status.'; exit 0
    fi
    if ! container volume list | awk '{print $1}' | grep -qx "$WORKER_VOLUME"; then
        container volume create -s 12g "$WORKER_VOLUME"
    fi
    container run -d --name "$WORKER_NODE" --kernel "$KERNEL_PATH" \
        --cpus "$WORKER_CPUS" --memory "$WORKER_MEMORY" --cap-add ALL \
        --masked-path NONE --read-only-path NONE \
        --network "default,mtu=1280,mac=$WORKER_MAC" -e container=container \
        --mount "type=volume,source=$WORKER_VOLUME,target=/var/lib/containerd" "$NODE_IMAGE"
    ;;
start)
    container start "$WORKER_NODE"
    # Wait for the guest's boot network unit before overriding its saved next hop.
    # Otherwise that unit can overwrite the fresh DHCP route after this script sets it.
    count=0
    until container exec "$WORKER_NODE" systemctl is-active --quiet tiny-worker-network.service; do
        count=$((count + 1))
        test "$count" -lt 30 || { echo 'Worker network boot unit not ready.' >&2; exit 1; }
        sleep 2
    done
    # vmnet DHCP 可能改变 A 的地址；先修复 B 到稳定 API SAN 地址的下一跳。
    control_ip=$(container inspect "$CONTROL_NODE" | jq -r --arg network default \
        '.[0].status.networks[]? | select(.network == $network) | .ipv4Address' | cut -d/ -f1)
    case $control_ip in
        *.*.*.*) container exec "$WORKER_NODE" ip route replace "$API_ADDRESS/32" via "$control_ip" ;;
        *) echo 'Control node has no IPv4 address; worker API route not changed.' >&2; exit 1 ;;
    esac
    # 固定 MAC 不保证 DHCP 地址不变；待节点恢复后同步指标服务解析。
    kubectl --kubeconfig "$base/../standard/.local/kubeconfig" wait "node/$WORKER_NODE" --for=condition=Ready --timeout=120s
    # 快速重启时旧 Ready 状态可能尚未失效；同时等待 NodeInternalIP 更新。
    current_ip=$(container exec "$WORKER_NODE" sh -c "ip -4 -o address show dev eth0 | awk '{print \$4}' | cut -d/ -f1")
    count=0
    while [ "$(kubectl --kubeconfig "$base/../standard/.local/kubeconfig" get node "$WORKER_NODE" -o jsonpath='{.status.addresses[?(@.type=="InternalIP")].address}')" != "$current_ip" ]; do
        count=$((count + 1))
        test "$count" -lt 60 || { echo 'NodeInternalIP not refreshed; metrics sync stopped.' >&2; exit 1; }
        sleep 2
    done
    sh "$base/metrics.sh"
    ;;
stop) container stop --time 90 "$WORKER_NODE" ;;
status) container list --all ;;
exec) shift; container exec -i "$WORKER_NODE" "$@" ;;
*) echo 'Usage: worker.sh up|start|stop|status|exec ...' >&2; exit 1 ;;
esac
