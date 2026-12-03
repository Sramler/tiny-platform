"""Four pure-content requests; credentials are entered privately and never persisted."""
import argparse
import datetime
import getpass
import hashlib
import json
import pathlib
import sys
import urllib.error
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[4]
sys.path.insert(0, str(ROOT / 'docs/acceptance/authorization-product-review-20261105'))
from http_session import Session

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--output', type=pathlib.Path, required=True, help='New evidence file; existing files are never overwritten')
parser.add_argument('--baseline', type=pathlib.Path, required=True, help='Fresh pre-request read-only baseline')
parser.add_argument('--backend-pid', type=int, required=True, help='Observed original dev backend PID after restart')
args = parser.parse_args()
OUT = args.output.resolve()
baseline = args.baseline.resolve()
if OUT.exists():
    parser.error('Output already exists; select a new evidence filename')
if not baseline.is_file() or args.backend_pid <= 0:
    parser.error('A captured baseline and a positive observed backend PID are required')
baseline_document = json.loads(baseline.read_text())
if baseline_document.get('readOnly') is not True:
    parser.error('Baseline must identify its read-only capture')
XML = '''<?xml version="1.0" encoding="UTF-8"?>
<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="urn:tiny:acceptance:workflow-content-20261109">
  <process id="RV20261109_CONTENT_ONLY" name="专用内存内容验收" isExecutable="true">
    <startEvent id="start"/><sequenceFlow id="flow" sourceRef="start" targetRef="end"/><endEvent id="end"/>
  </process>
</definitions>'''
document = {
    'capturedAt': datetime.datetime.now().astimezone().isoformat(),
    'target': 'http://localhost:9000', 'backendPid': args.backend_pid,
    'scope': 'PLATFORM', 'payload': XML,
    'payloadSha256': hashlib.sha256(XML.encode()).hexdigest(),
    'contentType': 'application/xml; charset=UTF-8',
    'businessPersistence': 'NONE: no model save, deployment or process start requested',
    'baseline': str(baseline.relative_to(ROOT)),
    'baselineSha256': hashlib.sha256(baseline.read_bytes()).hexdigest(), 'events': [],
    'evidenceBoundary': 'Pure-content authorization allows/denies only. Does not establish deployment, process execution, data scope or revoke behavior.',
}

def persist():
    OUT.write_text(json.dumps(document, ensure_ascii=False, indent=2) + '\n')

def raw_content(session, path):
    csrf = json.load(session.op.open(session.base + '/csrf', timeout=30))
    request = urllib.request.Request(session.base + path, data=XML.encode(), method='POST', headers={
        'Accept': 'application/json', 'Content-Type': document['contentType'],
        csrf['headerName']: csrf['token'],
    })
    try:
        response = session.op.open(request, timeout=45)
    except urllib.error.HTTPError as denied:
        response = denied
    raw = response.read()
    try:
        body = json.loads(raw) if raw else None
    except ValueError:
        body = {'unexpectedContentSha256': hashlib.sha256(raw).hexdigest()}
    correlation = {key: response.headers.get(header) for key, header in
                   [('requestId', 'X-Request-Id'), ('traceId', 'X-Trace-Id')]}
    return response.status, body, correlation

persist()
for username, actor_id, expected in [('platform_admin', 1481, 200), ('platform_governance_reviewer', 3289, 403)]:
    password = getpass.getpass('Existing credential for ' + username + ': ')
    session = Session(username, password)
    del password
    actor = session.actor
    assert str(actor.get('id')) == str(actor_id), 'Unexpected authenticated actor'
    assert actor.get('activeScopeType') == 'PLATFORM' and actor.get('activeTenantId') is None, 'Unexpected scope'
    for path, point, action in [
        ('/process/validate', 'workflow-content.validate', 'workflow:content:validate'),
        ('/process/fix-validation-errors', 'workflow-content.normalize', 'workflow:content:normalize'),
    ]:
        status, result, correlation = raw_content(session, path)
        event = {'at': datetime.datetime.now().astimezone().isoformat(),
                 'actorId': actor_id, 'scope': 'PLATFORM', 'activeTenantId': None,
                 'authenticationCheck': {'path': '/sys/users/current', 'status': 200, 'actorId': actor_id},
                 'method': 'POST', 'path': path, 'executionPoint': point, 'action': action,
                 'payloadSha256': document['payloadSha256'], 'status': status, 'response': result,
                 'responseCorrelation': correlation,
                 'expectedStatus': expected, 'statusAssertionPassed': status == expected}
        document['events'].append(event)
        persist()
        print(json.dumps({k:event[k] for k in ['actorId','path','status','statusAssertionPassed']}, ensure_ascii=False), flush=True)
        if status >= 500 or status != expected:
            raise SystemExit('Unexpected result; stop without retries or permission changes')
        if status == 200:
            assert result.get('success') is True and result.get('valid') is True, 'Valid content expected'
            if point.endswith('normalize'):
                assert result.get('fixedBpmnXml'), 'Normalized content must be returned'
document['allFourExpectedStatuses'] = len(document['events']) == 4 and all(e['statusAssertionPassed'] for e in document['events'])
document['validPayloadAcceptedByBothOperations'] = all(e['response'].get('valid') is True for e in document['events'] if e['status'] == 200)
persist()
print('Evidence saved without credentials: ' + str(OUT), flush=True)
