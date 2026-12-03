#!/bin/sh
# Apple vmnet 下实测 IPIP 无接收；使用内核已有 VXLAN，不关闭 NetworkPolicy。
# 切换封装可能影响在途连接。rollback 仅用于应用已全部回到 A 的情形。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
k() { kubectl --kubeconfig "$base/../standard/.local/kubeconfig" "$@"; }
case ${1:-apply} in
apply) mtu=1230; ipip=Never; vxlan=Always ;;
rollback) mtu=1260; ipip=Always; vxlan=Never ;;
*) exit 1 ;;
esac
k -n kube-system patch cm calico-config --type merge -p "{\"data\":{\"veth_mtu\":\"$mtu\"}}"
k -n kube-system set env ds/calico-node "CALICO_IPV4POOL_IPIP=$ipip" "CALICO_IPV4POOL_VXLAN=$vxlan"
k patch ippool default-ipv4-ippool --type merge -p "{\"spec\":{\"ipipMode\":\"$ipip\",\"vxlanMode\":\"$vxlan\"}}"
k -n kube-system rollout status ds/calico-node --timeout=180s
