"""Dedicated all-writer/connection fence for reviewed old-session invalidation."""
import argparse
import hashlib
import json
import sys
from pathlib import Path
from ddl_maintenance_authority import private
from live_cutover_authority import build_authority

def main():
    parser=argparse.ArgumentParser();parser.add_argument('--intent',type=Path,required=True);parser.add_argument('--freeze',type=Path,required=True)
    args=parser.parse_args();intent=json.loads(private(args.intent));raw=private(args.freeze)
    if intent.get('environment')!='standard_cluster' or hashlib.sha256(raw).hexdigest()!=intent.get('writerFreezeSha256'):
        raise ValueError('Exact reviewed live maintenance freeze required')
    binding,fence=build_authority(intent['database'],json.loads(raw),intent,ticket_kind='PBAC_SESSION_CUTOVER_CHANGE_TICKET')
    if binding['serverUuid']!=intent['serverUuid']:raise ValueError('Reviewed session database server changed')
    fence();print(json.dumps({'event':'READY','serverUuid':binding['serverUuid']}),flush=True);bound=False
    for line in sys.stdin:
        request=json.loads(line)
        if request.get('operation')=='BIND'and not bound:fence.bind_conversion_connection(request['connectionId'],request['serverUuid']);bound=True
        elif request.get('operation')!='CHECK'or not bound:raise ValueError('One exact connection binding before checks required')
        fence();print(json.dumps({'event':'VERIFIED','serverUuid':binding['serverUuid']}),flush=True)

if __name__=='__main__':
    try:main()
    except Exception:
        print(json.dumps({'event':'REJECTED','reason':'Session cutover authority rejected'}),flush=True);sys.exit(1)
