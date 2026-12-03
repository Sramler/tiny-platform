#!/bin/sh
# Opt-in packaged example. No eval, arbitrary path, command or credentials.
set -eu
printf '%s\n' "$((DEMO_LEFT + DEMO_RIGHT))"
