#!/usr/bin/env bash
# Static retirement/contract guard. Never starts services or changes databases.
set -euo pipefail
cd "$(dirname "$0")/../.."
for retired in \
  examples/scheduling-mysql/scripts/checkpoint-ui-session.mjs \
  examples/scheduling-mysql/scripts/verify-checkpoint-platform.mjs \
  examples/scheduling-mysql/scripts/verify-checkpoint-ssh-local.py \
  deploy/standard_cluster/verify-mysql-local.py; do
  if [[ -e "$retired" ]]; then
    echo "FAIL: retired local acceptance entry returned: $retired" >&2
    exit 1
  fi
done
for contract in AGENTS.md .agent/src/rules/50-testing.rules.md \
  .agent/src/rules/93-tiny-platform-authorization-model.rules.md \
  docs/TINY_PLATFORM_TESTING_PLAYBOOK.md docs/TINY_PLATFORM_AI_TEST_TASK_TEMPLATE.md; do
  for required in 'IDEA DEBUG' 'tiny_web'; do
    rg -q -F "$required" "$contract" || { echo "FAIL: $contract missing $required" >&2; exit 1; }
  done
done
echo 'PASS: retired local test launchers absent; dev database and IDEA contracts present'
