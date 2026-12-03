#!/usr/bin/env bash
# Run a private copy, never a mutable Maven target JAR. Does not build or stop other processes.
# Retain the digest and exit receipt, remove the staged JAR after its JVM exits.
# Set KEEP_RUNTIME_JAR=1 to explicitly retain a diagnostic artifact.
set -euo pipefail
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SOURCE_JAR="${ROOT_DIR}/tiny-platform-boot/target/tiny-platform-boot-1.0.0.jar"
JAVA_BIN="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
if [[ ! -f "$SOURCE_JAR" ]]; then
  echo "缺少 boot 制品，请先完成 mvn -pl tiny-platform-boot -am -DskipTests package" >&2
  exit 2
fi
umask 077
RUNTIME_DIR="$(mktemp -d /private/tmp/tiny-platform-runtime.XXXXXXXX)"
JAVA_PID=""
cleanup_runtime() {
  local status=$?
  trap - EXIT
  if [[ -n "$JAVA_PID" ]] && kill -0 "$JAVA_PID" 2>/dev/null; then
    printf 'exitCode=%s\nartifactRetained=JVM_ALIVE\n' "$status" > "$RUNTIME_DIR/runtime-result.txt"
    return
  fi
  printf 'exitCode=%s\n' "$status" > "$RUNTIME_DIR/runtime-result.txt"
  if [[ "${KEEP_RUNTIME_JAR:-0}" != 1 ]]; then
    rm -f "$RUNTIME_DIR/application.jar"
  fi
}
forward_signal() {
  local signal=$1 status=$2
  if [[ -n "$JAVA_PID" ]]; then
    kill -"$signal" "$JAVA_PID" 2>/dev/null || true
    wait "$JAVA_PID" 2>/dev/null || true
  fi
  exit "$status"
}
trap cleanup_runtime EXIT
trap 'forward_signal INT 130' INT
trap 'forward_signal TERM 143' TERM
cp "$SOURCE_JAR" "$RUNTIME_DIR/application.jar"
# Detect a build racing with staging; do not start a partially replaced artifact.
if ! cmp -s "$SOURCE_JAR" "$RUNTIME_DIR/application.jar"; then
  echo "制品在复制期间发生变化；未启动。诊断目录：$RUNTIME_DIR" >&2
  exit 1
fi
chmod 400 "$RUNTIME_DIR/application.jar"
echo "运行制品：$RUNTIME_DIR/application.jar"
shasum -a 256 "$RUNTIME_DIR/application.jar" | tee "$RUNTIME_DIR/artifact.sha256"
"$JAVA_BIN" -jar "$RUNTIME_DIR/application.jar" "$@" <&0 &
JAVA_PID=$!
wait "$JAVA_PID"
