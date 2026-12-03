#!/bin/sh
# 用途：将平台标准版 HTTPS 服务转发到宿主 https://localhost:9443。
# 用法：sh deploy/standard/access.sh（前台运行，Ctrl+C 停止）。
# 前置：应用已就绪，.local/kubeconfig 可用，宿主 9443 未被占用。
# 仅监听回环地址，不对局域网开放；Pod 重建后可能需要重新运行。
# exec 让当前进程直接成为 kubectl，退出终端即结束转发，不安装后台服务。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
exec kubectl --kubeconfig "$base/.local/kubeconfig" -n tiny-platform port-forward --address=127.0.0.1 service/tiny-platform 9443:443
