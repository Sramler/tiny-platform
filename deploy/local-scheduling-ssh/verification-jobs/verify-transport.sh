#!/bin/sh
# 开发环境链路验收：只验证 SSH ForceCommand -> 脚本 -> JSON 回执，不读取业务数据。
set -eu
request=$(cat)
case "$request" in
  *'"action":"submit"'*) ;;
  *) printf '%s\n' '{"phase":"FAILED","remoteId":null,"result":null,"errorCode":"INVALID_ACTION"}'; exit 0 ;;
esac
printf '%s\n' '{"phase":"SUCCESS","remoteId":null,"result":{"transport":"SSH","verification":"ROUND_TRIP"},"errorCode":null}'
