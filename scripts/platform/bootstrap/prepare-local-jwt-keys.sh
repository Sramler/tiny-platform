#!/usr/bin/env bash
# Spring Boot's local defaults use this gitignored key pair. Deployments supply mounted keys.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
keys="$root/tiny-platform-boot/src/main/resources/keys"
if [[ -s "$keys/private.pem" && -s "$keys/public.pem" ]]; then exit 0; fi
if [[ -e "$keys/private.pem" || -e "$keys/public.pem" ]]; then
  echo "Incomplete local JWT key pair in $keys" >&2
  exit 1
fi
mkdir -p "$keys"
umask 077
temporary_keys="$(mktemp -d "$keys/.generate.XXXXXX")"
trap 'rm -rf "$temporary_keys"' EXIT
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$temporary_keys/private.pem" 2>/dev/null
openssl pkey -in "$temporary_keys/private.pem" -pubout -out "$temporary_keys/public.pem"
mv -n "$temporary_keys/private.pem" "$temporary_keys/public.pem" "$keys/"
