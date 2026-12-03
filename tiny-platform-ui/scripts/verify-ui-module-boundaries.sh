#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/../.." && pwd)"
module_roots=(
  "$repo_root/tiny-numbering/tiny-numbering-ui"
  "$repo_root/tiny-scheduling/tiny-scheduling-ui"
  "$repo_root/tiny-workflow/tiny-workflow-ui"
  "$repo_root/tiny-platform-ui/src/modules"
  "$repo_root/tiny-platform-ui/packages"
)

pattern="(from[[:space:]]+|import\([[:space:]]*|vi\.mock\([[:space:]]*)['\"]@/"
violations="$(grep -RInE --include='*.ts' --include='*.tsx' --include='*.vue' "$pattern" "${module_roots[@]}" || true)"
if [[ -n "$violations" ]]; then
  echo "UI module boundary violations:" >&2
  echo "$violations" >&2
  exit 1
fi
echo "UI module boundary verification passed."
