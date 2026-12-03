"""Offline plan/journal only. Never performs HTTP, SQL, grants or subprocesses.
A request intent is not permission and a recorded receipt is not independently verified.
Formal transports must independently authenticate and verify every receipt.
"""
import argparse
import datetime as dt
import hashlib
import json
from pathlib import Path
import uuid

STEPS = ('execution_role', 'reservation', 'governance_provision', 'service_source',
         'prepare', 'commit', 'data_cleanup', 'service_revoke',
         'execution_revoke', 'governance_revoke')
CLOSED = frozenset(('call_29585d25c23345d6b7d28c580dd0a0dc',
 'call_47e5372e930147ddb913c584cd6f8148', 'call_d663f4db74a043aeaffe5b81255989d1'))

def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(',', ':')).encode()).hexdigest()

def instant(value):
    result = dt.datetime.fromisoformat(value.replace('Z', '+00:00'))
    if result.tzinfo is None:
        raise ValueError('Timezone required')
    return result

def plan(run_id, starts_at, ends_at):
    uuid.UUID(run_id)
    start, end = instant(starts_at), instant(ends_at)
    if not dt.timedelta(0) < end-start <= dt.timedelta(minutes=30):
        raise ValueError('One fixed total window, at most 30 minutes')
    return {'kind':'GENERATION_RUN_PLAN', 'runId':run_id, 'startsAt':starts_at,
      'endsAt':ends_at, 'actors':{'executor':'1481','reviewer':'3289'},
      'principalId':'demo-generator', 'productCode':'RV20261031DEMOAUTH',
      'maxJobs':1, 'maxRows':2, 'steps':list(STEPS),
      'authority':'NONE', 'reservationOrigin':'FORMAL_RESERVE_RESPONSE',
      'cleanupOrder':list(STEPS[6:])}

class Journal:
    """Append-only local evidence; no execution adapter intentionally supplied."""
    def __init__(self, directory, reviewed_plan, approval, now):
        if approval.get('status') != 'APPROVED' or approval.get('reference') in CLOSED:
            raise ValueError('New explicit permission required; old permission remains closed')
        if not approval.get('reference') or approval.get('planSha256') != digest(reviewed_plan):
            raise ValueError('Permission must bind exact reviewed plan')
        self.plan = reviewed_plan
        self.now = now
        self.directory = Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True)
        self.path = self.directory / 'generation-run.jsonl'
        # Exclusive creation: existing/unknown runs must not be silently restarted.
        with self.path.open('x') as stream:
            stream.write(json.dumps({'plan':reviewed_plan,'approval':approval})+'\n')
        self.states = {}
        self.head = digest({'plan':reviewed_plan,'approval':approval})

    def append(self, event):
        record = {'previousSha256':self.head, 'event':event}
        raw = json.dumps(record, sort_keys=True, separators=(',', ':'))
        import os
        with self.path.open('a') as stream:
            stream.write(raw+'\n'); stream.flush(); os.fsync(stream.fileno())
        self.head = hashlib.sha256(raw.encode()).hexdigest()

    def intent(self, step, exact_request):
        if step not in STEPS or step in self.states:
            raise ValueError('Unknown step or replay forbidden; reconcile original result')
        index = STEPS.index(step)
        if index and self.states.get(STEPS[index-1], {}).get('status') != 'CONFIRMED':
            raise ValueError('Previous exact result must be confirmed')
        if step not in STEPS[6:] and not instant(self.plan['startsAt']) <= self.now() < instant(self.plan['endsAt']):
            raise ValueError('Original total window not active; never extend')
        # This records intent ONLY; caller must not treat it as permission to send.
        entry = {'step':step,'status':'UNKNOWN','request':exact_request,
                 'requestSha256':digest(exact_request)}
        self.append(entry); self.states[step] = entry
        return entry

    def reconcile(self, step, request_sha256, independently_verified_receipt):
        prior = self.states.get(step)
        if not prior or prior['status'] != 'UNKNOWN' or prior['requestSha256'] != request_sha256:
            raise ValueError('Only original unknown request may be reconciled')
        if not independently_verified_receipt:
            raise ValueError('Missing receipt; preserve UNKNOWN')
        entry = {**prior,'status':'CONFIRMED','receipt':independently_verified_receipt}
        self.append(entry); self.states[step] = entry

    def cleanup_report(self):
        # Failure path is a report, not an unconditional cleanup mutation.
        return [{'step':s, 'required':prerequisite in self.states,
                 'blockedByUnknown':self.states.get(prerequisite, {}).get('status') == 'UNKNOWN',
                 'instruction':'Read and reconcile exact original identifiers before formal cleanup'}
                for s, prerequisite in zip(STEPS[6:], ('reservation','service_source','execution_role','governance_provision'))]

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run-id', required=True)
    parser.add_argument('--starts-at', required=True)
    parser.add_argument('--ends-at', required=True)
    args = parser.parse_args()
    value = plan(args.run_id, args.starts_at, args.ends_at)
    print(json.dumps({'plan':value,'planSha256':digest(value),'executable':False}, indent=2))
