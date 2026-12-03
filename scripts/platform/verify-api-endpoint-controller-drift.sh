#!/usr/bin/env bash
# 真实 MySQL 下比较 Spring MVC Controller 映射与 api_endpoint 载体，并检查：
#   1) 真实 method+template 具有原生 PBAC scope 绑定或精确认证协议，未知业务默认拒绝；
#   2) 同一 scope 下不存在运行时等价模板重复；
#   3) 载体独立治理，不作为运行时授权 fallback。
#
# VERIFY_WORKFLOW_CONTROLLER=1 additionally enables Camunda mappings, with engine jobs and schema DDL disabled.
# 退出码：0 通过；1 漂移/测试失败；2 环境前置不足。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WEBAPP_ENV_FILE="${ROOT_DIR}/tiny-platform-ui/.env.e2e.local"
cd "${ROOT_DIR}"

if [[ -f "${WEBAPP_ENV_FILE}" && -z "${E2E_DB_PASSWORD:-}" ]]; then
  set -a
  # shellcheck disable=SC1090
  source "${WEBAPP_ENV_FILE}"
  set +a
fi

required_env=(E2E_DB_HOST E2E_DB_PORT E2E_DB_NAME E2E_DB_USER E2E_DB_PASSWORD)
missing_env=()
for name in "${required_env[@]}"; do
  if [[ -z "${!name:-}" ]]; then
    missing_env+=("${name}")
  fi
done
if (( ${#missing_env[@]} > 0 )); then
  echo "verify-api-endpoint-controller-drift: missing ${missing_env[*]} -> exit 2" >&2
  exit 2
fi

if ! command -v mvn >/dev/null 2>&1; then
  echo "verify-api-endpoint-controller-drift: mvn unavailable -> exit 2" >&2
  exit 2
fi

# The e2e profile intentionally does not import application-dev.yaml. Supply only
# the existing local service prerequisites, with private disposable export paths.
# These properties do not grant permissions or enable workers.
drift_tmp_parent="$(cd -- "${TMPDIR:-/tmp}" && pwd -P)"
drift_runtime_dir="$(mktemp -d "${drift_tmp_parent}/tiny-controller-drift.XXXXXX")"
chmod 700 "${drift_runtime_dir}"
mkdir "${drift_runtime_dir}/staging" "${drift_runtime_dir}/scratch"
chmod 700 "${drift_runtime_dir}/staging" "${drift_runtime_dir}/scratch"
cleanup() {
  rmdir "${drift_runtime_dir}/staging" "${drift_runtime_dir}/scratch" "${drift_runtime_dir}" 2>/dev/null || true
}
trap cleanup EXIT
maven_command=(mvn
  "-Dtiny.export.native.staging-directory=${drift_runtime_dir}/staging"
  "-Dtiny.export.native.scratch-directory=${drift_runtime_dir}/scratch"
  -Dsecurity.authentication.absolute-lifetime=PT8H
  -Dsecurity.authentication.totp-enrollment-lifetime=PT10M
  -Dtiny.scheduling.workload-principal=scheduling-worker)
if [[ "${VERIFY_WORKFLOW_CONTROLLER:-0}" == "1" ]]; then
  maven_command+=(-Dcamunda.bpm.enabled=true -Dcamunda.bpm.job-execution.enabled=false -Dcamunda.bpm.database.schema-update=false)
fi

echo "==> Controller/api_endpoint real-DB drift gate (workflow=${VERIFY_WORKFLOW_CONTROLLER:-0})"
"${maven_command[@]}" -pl tiny-platform-boot -am \
  -Dtest=com.tiny.platform.core.oauth.security.ApiEndpointControllerMappingDriftIT \
  -Dsurefire.failIfNoSpecifiedTests=false \
  test

echo "==> verify-api-endpoint-controller-drift: OK"
