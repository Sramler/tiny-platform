#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
# Dependencies come from the configured local runtime cache; never resolve Maven concurrently.
find_jar() {
  local pattern="$1" supplied="$2"
  if [[ -n "$supplied" && -f "$supplied" ]]; then printf '%s' "$supplied"; return; fi
  local base result
  for base in "${HOME}/.m2/repository" /usr/local/data/repo; do
    [[ -d "$base" ]] || continue
    result="$(find "$base" -path "$pattern" -type f | sort | tail -1)"
    if [[ -n "$result" ]]; then printf '%s' "$result"; return; fi
  done
  echo "Missing cached bootstrap dependency; provide explicit jar path." >&2; return 2
}
crypto="$(find_jar '*/spring-security-crypto/*/spring-security-crypto-*.jar' "${BOOTSTRAP_SECURITY_CRYPTO_JAR:-}")"
logging="$(find_jar '*/commons-logging/*/commons-logging-*.jar' "${BOOTSTRAP_COMMONS_LOGGING_JAR:-}")"
core="$(find_jar '*/spring-core/*/spring-core-*.jar' "${BOOTSTRAP_SPRING_CORE_JAR:-}")"
mysql="$(find_jar '*/mysql-connector-j/*/mysql-connector-j-*.jar' "${BOOTSTRAP_MYSQL_JAR:-}")"
exec java --class-path "${crypto}:${logging}:${core}:${mysql}" "${root}/scripts/platform/bootstrap/NativeAuthenticationBootstrap.java"
