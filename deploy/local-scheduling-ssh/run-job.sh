#!/bin/sh
# SSH ForceCommand: only run a pre-mounted .sh or .pl file selected by a fixed command token.
set -eu
umask 077

command=${SSH_ORIGINAL_COMMAND:-}
case "$command" in
  tiny-job-[A-Za-z0-9_]*) ;;
  *) echo 'SSH command is not allowlisted' >&2; exit 126 ;;
esac
name=${command#tiny-job-}
case "$name" in
  ''|*[!A-Za-z0-9_-]*) echo 'Invalid job name' >&2; exit 126 ;;
esac
[ "${#name}" -le 64 ] || { echo 'Job name too long' >&2; exit 126; }

base=/run/tiny-scheduling-jobs
if [ -f "$base/$name.sh" ] && [ ! -L "$base/$name.sh" ]; then
  exec /bin/sh "$base/$name.sh"
fi
if [ -f "$base/$name.pl" ] && [ ! -L "$base/$name.pl" ]; then
  exec /usr/bin/perl "$base/$name.pl"
fi
echo 'Allowlisted job script is unavailable' >&2
exit 127
