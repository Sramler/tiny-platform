#!/bin/sh
# IDEA 前置任务：只管理 Apple container SSH 介质，不启动应用、不实现业务协议。
set -eu
umask 077

STATE_DIR=/private/tmp/tiny-scheduling-ssh-medium
SECRET_DIR=$STATE_DIR/server-identity
PORT=12224
CONTAINER=/usr/local/bin/container

usage() {
  echo 'Usage: ssh-medium.sh start [--image <existing-image>] [--scripts-dir <absolute-directory>] | status | stop' >&2
  exit 2
}

cleanup_files() {
  rm -f "$STATE_DIR/name" "$STATE_DIR/image" "$STATE_DIR/scripts-dir" "$STATE_DIR/fingerprint" \
    "$STATE_DIR/connection.properties" "$STATE_DIR/client" "$STATE_DIR/client.pub" \
    "$STATE_DIR/scan.pub" "$STATE_DIR/scan.first"
  rm -f "$SECRET_DIR/host" "$SECRET_DIR/host.pub" \
    "$SECRET_DIR/host_key" "$SECRET_DIR/authorized_keys"
  retry=0
  while [ "$retry" -lt 20 ]; do
    rm -d "$SECRET_DIR" || true
    rm -d "$STATE_DIR" || true
    [ ! -e "$STATE_DIR" ] && break
    retry=$((retry + 1))
    sleep 0.1
  done
}

valid_name() {
  case "$1" in
    tiny-scheduling-ssh-????????????)
      suffix=${1#tiny-scheduling-ssh-}
      case "$suffix" in *[!0123456789abcdef]*) return 1 ;; esac
      return 0 ;;
  esac
  return 1
}

status() {
  if [ ! -f "$STATE_DIR/name" ]; then echo STOPPED; return; fi
  name=$(sed -n '1p' "$STATE_DIR/name")
  valid_name "$name" || { echo 'Invalid saved container identity' >&2; exit 1; }
  if "$CONTAINER" inspect "$name" >/dev/null 2>&1 &&
      ssh-keyscan -T 1 -p "$PORT" 127.0.0.1 >/dev/null 2>&1; then
    echo "RUNNING name=$name ssh=127.0.0.1:$PORT connection=$STATE_DIR/connection.properties"
  else
    echo "STOPPED container unavailable; use stop to remove saved local keys: $name"
  fi
}

stop() {
  if [ ! -f "$STATE_DIR/name" ]; then echo STOPPED; return; fi
  name=$(sed -n '1p' "$STATE_DIR/name")
  valid_name "$name" || { echo 'Invalid saved container identity' >&2; exit 1; }
  if "$CONTAINER" inspect "$name" >/dev/null 2>&1; then
    "$CONTAINER" stop "$name" >/dev/null
  fi
  cleanup_files
  echo 'STOPPED owned SSH medium and removed temporary keys'
}

fingerprint() {
  ssh-keygen -l -E sha256 -f "$1" | awk '{ print $2 }'
}

start() {
  image=$1
  scripts_dir=$2
  case "$image" in
    ''|*[!A-Za-z0-9._/:@-]*) echo 'Specify a safe existing image with --image' >&2; exit 2 ;;
  esac
  if [ -n "$scripts_dir" ]; then
    case "$scripts_dir" in /*) ;; *) echo 'Scripts directory must be absolute' >&2; exit 2 ;; esac
    [ -d "$scripts_dir" ] && [ ! -L "$scripts_dir" ] || {
      echo 'Scripts directory is missing or a symlink' >&2; exit 2;
    }
  fi
  if [ -e "$STATE_DIR" ] || [ -L "$STATE_DIR" ]; then
    if [ ! -f "$STATE_DIR/name" ] || [ ! -f "$STATE_DIR/image" ]; then
      cleanup_files
    else
      name=$(sed -n '1p' "$STATE_DIR/name")
      valid_name "$name" || { echo 'Invalid saved container identity' >&2; exit 1; }
      saved_image=$(sed -n '1p' "$STATE_DIR/image")
      saved_scripts_dir=$(sed -n '1p' "$STATE_DIR/scripts-dir" 2>/dev/null || true)
      if [ "$saved_image" = "$image" ] && [ "$saved_scripts_dir" = "$scripts_dir" ] \
          && "$CONTAINER" inspect "$name" >/dev/null 2>&1 \
          && ssh-keyscan -T 1 -p "$PORT" 127.0.0.1 >"$STATE_DIR/scan.pub" 2>/dev/null; then
        awk 'NF >= 3 && $1 !~ /^#/ { print; exit }' "$STATE_DIR/scan.pub" >"$STATE_DIR/scan.first"
        if [ -s "$STATE_DIR/scan.first" ] \
            && [ "$(fingerprint "$STATE_DIR/scan.first")" = "$(sed -n '1p' "$STATE_DIR/fingerprint")" ]; then
          rm -f "$STATE_DIR/scan.pub" "$STATE_DIR/scan.first"
          echo "READY existing name=$name ssh=127.0.0.1:$PORT connection=$STATE_DIR/connection.properties"
          return
        fi
      fi
      echo "SSH state does not match this request; run status/stop first: $STATE_DIR" >&2
      exit 1
    fi
  fi
  if nc -z -G 1 127.0.0.1 "$PORT" >/dev/null 2>&1; then
    echo "Loopback port $PORT is already in use" >&2; exit 1
  fi
  if ! "$CONTAINER" image list >/dev/null 2>&1; then
    "$CONTAINER" system start --disable-kernel-install --timeout 90 >/dev/null
  fi
  "$CONTAINER" image inspect "$image" >/dev/null 2>&1 || {
    echo 'SSH execution image is not present locally; no implicit pull' >&2; exit 1;
  }
  mkdir -m 700 "$STATE_DIR"
  mkdir -m 700 "$SECRET_DIR"
  name="tiny-scheduling-ssh-$(openssl rand -hex 6)"
  started=0
  on_failure() {
    if [ "$started" -eq 1 ]; then "$CONTAINER" stop "$name" >/dev/null 2>&1 || true; fi
    cleanup_files
  }
  trap 'on_failure' 0
  trap 'exit 1' 1 2 3 15
  ssh-keygen -q -t rsa -b 3072 -m PEM -N '' -f "$SECRET_DIR/host"
  ssh-keygen -q -t rsa -b 3072 -m PEM -N '' -f "$STATE_DIR/client"
  cp "$SECRET_DIR/host" "$SECRET_DIR/host_key"
  cp "$STATE_DIR/client.pub" "$SECRET_DIR/authorized_keys"
  chmod 600 "$SECRET_DIR/host_key" "$SECRET_DIR/authorized_keys"
  expected=$(fingerprint "$SECRET_DIR/host.pub")
  set -- -d --rm --name "$name" \
    --label tiny.scheduling.ssh-medium=idea \
    -p "127.0.0.1:$PORT:2222" \
    --mount "type=bind,source=$SECRET_DIR,target=/run/tiny-scheduling-ssh,readonly"
  if [ -n "$scripts_dir" ]; then
    set -- "$@" --mount "type=bind,source=$scripts_dir,target=/run/tiny-scheduling-jobs,readonly"
  fi
  "$CONTAINER" run "$@" "$image" >/dev/null
  started=1
  observed=
  count=0
  while [ "$count" -lt 40 ]; do
    if ssh-keyscan -T 1 -p "$PORT" 127.0.0.1 >"$STATE_DIR/scan.pub" 2>/dev/null; then
      awk 'NF >= 3 && $1 !~ /^#/ { print; exit }' "$STATE_DIR/scan.pub" >"$STATE_DIR/scan.first"
      if [ -s "$STATE_DIR/scan.first" ]; then
        observed=$(fingerprint "$STATE_DIR/scan.first")
        break
      fi
    fi
    count=$((count + 1))
    sleep 0.25
  done
  [ "$observed" = "$expected" ] || {
    echo 'SSH endpoint not ready or host fingerprint mismatch' >&2; exit 1;
  }
  printf '%s\n' "$name" >"$STATE_DIR/name"
  printf '%s\n' "$image" >"$STATE_DIR/image"
  printf '%s\n' "$scripts_dir" >"$STATE_DIR/scripts-dir"
  printf '%s\n' "$expected" >"$STATE_DIR/fingerprint"
  {
    printf 'host=127.0.0.1\nport=%s\nusername=scheduler\nauthentication=PRIVATE_KEY\n' "$PORT"
    printf 'privateKey=%s\nfingerprint=%s\n' "$STATE_DIR/client" "$expected"
  } >"$STATE_DIR/connection.properties"
  chmod 600 "$STATE_DIR/name" "$STATE_DIR/image" "$STATE_DIR/scripts-dir" "$STATE_DIR/fingerprint" \
    "$STATE_DIR/connection.properties"
  rm -f "$STATE_DIR/scan.pub" "$STATE_DIR/scan.first"
  trap - 0 1 2 3 15
  echo "READY name=$name ssh=127.0.0.1:$PORT connection=$STATE_DIR/connection.properties"
}

[ "$#" -ge 1 ] || usage
action=$1
shift
case "$action" in
  start)
    # 兼容已由 IDEA 缓存的无参数 Before Launch 命令。此入口必须执行
    # 完整的开发介质检查，不能仅凭容器/SSH 端口存活就允许启动应用。
    if [ "$#" -eq 0 ] && [ -z "${TINY_SCHEDULING_SSH_SCRIPTS_DIR:-}" ]; then
      script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
      exec sh "$script_dir/idea-before-launch.sh"
    fi
    image=${TINY_SCHEDULING_SSH_IMAGE:-tiny-scheduling-ssh:local-dev-1}
    scripts_dir=${TINY_SCHEDULING_SSH_SCRIPTS_DIR:-}
    while [ "$#" -gt 0 ]; do
      case "$1" in
        --image) [ "$#" -ge 2 ] || usage; image=$2; shift 2 ;;
        --scripts-dir) [ "$#" -ge 2 ] || usage; scripts_dir=$2; shift 2 ;;
        *) usage ;;
      esac
    done
    start "$image" "$scripts_dir" ;;
  status|stop) [ "$#" -eq 0 ] || usage; "$action" ;;
  *) usage ;;
esac
