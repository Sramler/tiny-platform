#!/bin/sh
set -eu
umask 077

identity=/run/tiny-scheduling-ssh
runtime=/tmp/tiny-scheduling-ssh
ssh_home=/home/scheduler/.ssh
[ -r "$identity/host_key" ] && [ -r "$identity/authorized_keys" ] || {
  echo 'SSH identity mount is missing' >&2
  exit 1
}
[ ! -e "$runtime" ] && [ ! -L "$runtime" ] || {
  echo 'SSH runtime path already exists' >&2
  exit 1
}
mkdir -m 700 "$runtime"
mkdir -m 700 "$ssh_home"
cp "$identity/host_key" "$runtime/host_key"
cp "$identity/authorized_keys" "$ssh_home/authorized_keys"
chmod 600 "$runtime/host_key" "$ssh_home/authorized_keys"
exec /usr/sbin/sshd -D -e -f /opt/tiny-scheduling/sshd_config
