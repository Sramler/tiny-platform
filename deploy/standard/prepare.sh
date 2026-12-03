#!/bin/sh
# 用途：准备本次部署的密钥、TLS 证书、JAR 构建上下文和独立 kubeconfig。
# 用法：sh deploy/standard/prepare.sh；前置：JAR 已构建，tiny-aio 正在运行。
# 依赖：OpenSSL、Apple container、kubectl；所有输出位于受限的 .local/。
# 密钥存在时复用；JAR 和专用 kubeconfig 每次更新。不会执行数据库操作。
# .local 含管理员 kubeconfig 和私钥，禁止提交、分享或作为镜像构建上下文。
# Prepare only this deployment's files. Never read personal login/test credentials.
set -eu
umask 077
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
root=$(CDPATH= cd -- "$base/../.." && pwd)
local_dir=$base/.local
mkdir -p "$local_dir/keys" "$local_dir/tls" "$local_dir/app"
chmod 700 "$local_dir" "$local_dir/keys" "$local_dir/tls"
if [ ! -e "$local_dir/keys/private.pem" ]; then
    openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out "$local_dir/keys/private.pem" 2>/dev/null
    openssl pkey -in "$local_dir/keys/private.pem" -pubout -out "$local_dir/keys/public.pem"
fi
test -s "$local_dir/keys/public.pem"
if [ ! -e "$local_dir/tls/tls.key" ]; then
# 生成仅用于 localhost 的 90 天自签名证书；不修改系统信任库，也不自动续期。
    openssl req -x509 -newkey rsa:3072 -nodes -days 90 -subj /CN=localhost \
        -addext 'subjectAltName=DNS:localhost,IP:127.0.0.1' \
        -keyout "$local_dir/tls/tls.key" -out "$local_dir/tls/tls.crt" 2>/dev/null
fi
test -s "$local_dir/tls/tls.crt"
cp "$root/tiny-platform-boot/target/tiny-platform-boot-1.0.0.jar" "$local_dir/app/app.jar"
# Do not modify the user's default kubeconfig.
container exec tiny-aio cat /etc/kubernetes/admin.conf > "$local_dir/kubeconfig"
kubectl --kubeconfig "$local_dir/kubeconfig" config set-cluster kubernetes --server=https://127.0.0.1:16443
echo 'Prepared private configuration and build contexts under deploy/standard/.local.'
