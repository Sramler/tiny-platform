#!/bin/sh
# IDEA Before Launch：准备 801 验收所需的开发 SSH 介质，并验证白名单脚本真正可执行。
set -eu
umask 077

here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
medium=$here/ssh-medium.sh
jobs=$here/verification-jobs
state=/private/tmp/tiny-scheduling-ssh-medium
image=${TINY_SCHEDULING_SSH_IMAGE:-tiny-scheduling-ssh:local-dev-1}

[ -f "$jobs/verify-transport.sh" ] && [ ! -L "$jobs/verify-transport.sh" ] || {
  echo '缺少受控验收脚本 verify-transport.sh，拒绝启动应用' >&2
  exit 1
}

# 仅迁移此前由同一镜像创建、但没有挂载任何业务脚本的开发介质。
# 其他挂载/镜像不一致由 ssh-medium.sh 拒绝，避免重启 IDEA 时误停正在运行的任务。
if [ -f "$state/name" ] && [ -f "$state/image" ] && [ -f "$state/scripts-dir" ] &&
    [ "$(sed -n '1p' "$state/image")" = "$image" ] &&
    [ -z "$(sed -n '1p' "$state/scripts-dir")" ]; then
  echo '替换未挂载脚本的旧开发 SSH 介质'
  sh "$medium" stop
fi

sh "$medium" start --image "$image" --scripts-dir "$jobs"

connection=$state/connection.properties
[ -f "$connection" ] || { echo 'SSH 连接配置缺失，拒绝启动应用' >&2; exit 1; }
property() { sed -n "s/^$1=//p" "$connection" | sed -n '1p'; }
host=$(property host)
port=$(property port)
username=$(property username)
key=$(property privateKey)
expected=$(property fingerprint)
[ "$host" = '127.0.0.1' ] && [ "$username" = 'scheduler' ] &&
    [ -n "$port" ] && [ -f "$key" ] && [ -n "$expected" ] || {
  echo 'SSH 连接配置不符合开发介质约束，拒绝启动应用' >&2
  exit 1
}

known_hosts=$(mktemp /private/tmp/tiny-scheduling-known-hosts.XXXXXXXX)
trap 'rm -f "$known_hosts"' EXIT HUP INT TERM
ssh-keyscan -T 5 -t rsa -p "$port" "$host" >"$known_hosts" 2>/dev/null
observed=$(ssh-keygen -l -E sha256 -f "$known_hosts" | awk 'NR==1 { print $2 }')
[ "$observed" = "$expected" ] || {
  echo 'SSH 主机指纹不匹配，拒绝启动应用' >&2
  exit 1
}

reply=$(printf '%s\n' '{"action":"submit"}' |
  ssh -F /dev/null -i "$key" -p "$port" -o IdentitiesOnly=yes -o BatchMode=yes \
    -o StrictHostKeyChecking=yes -o UserKnownHostsFile="$known_hosts" \
    -o ConnectTimeout=5 "$username@$host" tiny-job-verify-transport) || {
  echo 'SSH 白名单任务执行失败，拒绝启动应用' >&2
  exit 1
}
[ "$reply" = '{"phase":"SUCCESS","remoteId":null,"result":{"transport":"SSH","verification":"ROUND_TRIP"},"errorCode":null}' ] || {
  echo 'SSH 白名单任务回执不符合预期，拒绝启动应用' >&2
  exit 1
}
echo 'READY SSH 介质、脚本挂载与协议回执均已验证'
