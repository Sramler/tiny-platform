"""Dedicated native strong/session invalidation; shares exact frozen-runtime integrity checks."""
from run_forward_ddl_maintenance import main

if __name__=='__main__':
    try:raise SystemExit(main(session_cutover=True))
    except Exception:
        print('Native session cutover not confirmed; reconcile exact command receipt; credentials suppressed')
        raise SystemExit(1)
