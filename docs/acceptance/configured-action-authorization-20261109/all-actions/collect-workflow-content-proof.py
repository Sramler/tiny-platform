"""Read-only workflow-content baseline or post-fix audit proof; never writes to MySQL."""
import argparse
import datetime
import json
import os
import pathlib
import subprocess

HERE = pathlib.Path(__file__).resolve().parent
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--output', type=pathlib.Path, required=True)
parser.add_argument('--baseline', type=pathlib.Path, help='Omit only for the fresh pre-request capture')
parser.add_argument('--live', type=pathlib.Path, help='Required with --baseline for post-request assertions')
args = parser.parse_args()
if args.output.exists():
    parser.error('Output already exists; historical evidence cannot be overwritten')
if bool(args.baseline) != bool(args.live):
    parser.error('--baseline and --live must be supplied together')
before = json.loads(args.baseline.read_text()) if args.baseline else None
live = json.loads(args.live.read_text()) if args.live else None
base_capture = next(row for row in before['rows'] if row['kind'] == 'capture') if before else None
watermarks = {'__AUDIT_AFTER__': base_capture['maxAuditId'] if before else 2**63 - 1,
              '__HTTP_AFTER__': base_capture['maxHttpId'] if before else 2**63 - 1}
sql = (HERE / 'workflow-content-readback.sql').read_text()
for marker, value in watermarks.items():
    if not isinstance(value, int) or value < 0:
        raise ValueError('Evidence watermark must be a nonnegative integer')
    sql = sql.replace(marker, str(value))
password = os.environ.get('DB_PASSWORD') or os.environ.get('E2E_DB_PASSWORD') or os.environ.get('MYSQL_PWD')
if not password:
    raise SystemExit('No whitelisted local DB credential is available')
env = os.environ.copy()
env['MYSQL_PWD'] = password
command = ['mysql', '--host=' + os.environ.get('DB_HOST', '127.0.0.1'),
           '--port=' + os.environ.get('DB_PORT', '3306'), '--user=' + os.environ.get('DB_USER', 'root'),
           '--database=tiny_web', '--batch', '--raw', '--skip-column-names']
result = subprocess.run(command, input=sql, text=True, capture_output=True, env=env)
if result.returncode:
    raise SystemExit('Read-only capture failed: ' + result.stderr)
rows = [json.loads(line) for line in result.stdout.splitlines() if line]
capture = next(row for row in rows if row['kind'] == 'capture')
sources = [row for row in rows if row['kind'] == 'source']
source_checks = ('bindingGenerationValid', 'conditionGenerationValid', 'conditionRevisionValid',
                 'conditionDigestValid', 'authorizationDigestValid', 'receiptMatches')
actions = {'workflow:content:validate', 'workflow:content:normalize'}
checks = {
    'intendedDatabase': capture['database'] == 'tiny_web',
    'adminHasBothCurrentSources': {row['action'] for row in sources if row['actor'] == 1481} == actions,
    'sourceProofsValid': bool(sources) and all(all(row.get(key) == 1 for key in source_checks)
                                           and row['cycle'] == 0 and row['depth'] < 32
                                           and row['scopeKind'] == 'PLATFORM' and row['scopeId'] == 'platform'
                                           and row['resourceType'] == 'workflow-content' for row in sources),
    'reviewerHasNoContentSource': not any(row['actor'] == 3289 for row in sources),
    'dedicatedModelAndDefinitionAbsent': capture['testModels'] == 0 and capture['testDefinitions'] == 0,
}
document = {'capturedAt': datetime.datetime.now().astimezone().isoformat(), 'readOnly': True,
            'query': 'workflow-content-readback.sql', 'rows': rows, 'checks': checks}
if before:
    audits = [row for row in rows if row['kind'] == 'authorizationEvent']
    http = [row for row in rows if row['kind'] == 'httpRequest']
    allows = [row for row in audits if row['actorId'] == 1481]
    rejected = [row for row in audits if row['actorId'] == 3289]
    actor_names = {1481: 'platform_admin', 3289: 'platform_governance_reviewer'}
    document['baseline'] = args.baseline.name
    document['liveRequests'] = args.live.name
    checks.update({
        'sameDatabase': capture['serverUuid'] == base_capture['serverUuid'] and capture['database'] == base_capture['database'],
        'modelCountUnchanged': capture['models'] == base_capture['models'],
        'deploymentCountUnchanged': capture['deployments'] == base_capture['deployments'],
        'policyEpochUnchanged': capture['policyEpoch'] == base_capture['policyEpoch'],
        'formalSourcesUnchanged': sources == [row for row in before['rows'] if row['kind'] == 'source'],
        'fourExpectedHttpStatuses': live.get('allFourExpectedStatuses') is True,
        'twoCompleteAllowDecisions': len(allows) == 2 and {row['action'] for row in allows} == actions
            and all(row['eventType'] == 'PBAC_DECISION' and row['result'] == 'ALLOW'
                    and row['reason'] == 'COMPLETE_AUTHORIZATION' and row['scopeType'] == 'PLATFORM'
                    and row['detail'].get('contentSha256') == live['payloadSha256']
                    and int(row['detail'].get('policyEpoch', -1)) == base_capture['policyEpoch'] for row in allows),
        'twoDurableSourcePreconditionRejections': len(rejected) == 2 and {row['action'] for row in rejected} == actions
            and all(row['eventType'] == 'PBAC_SOURCE_PRECONDITION' and row['module'] == 'workflow-content'
                    and row['result'] == 'NOT_APPLICABLE' and row['reason'] == 'SOURCE_PRECONDITION_REJECTED'
                    and row['scopeType'] == 'PLATFORM' and row['scopeId'] is None
                    and str(row['detail'].get('actor')) == '3289'
                    and row['detail'].get('scope') == {'kind': 'PLATFORM', 'id': 'platform'}
                    and row['detail'].get('action') == row['action']
                    and int(row['detail'].get('policyEpoch', -1)) == base_capture['policyEpoch']
                    and bool(row['detail'].get('occurredAt')) and bool(row['detail'].get('sourceReason'))
                    and row['detail'].get('objectDecisionStarted') is False
                    for row in rejected),
        'noFabricatedFinalDeny': not any(row['actorId'] == 3289 and row['eventType'] == 'PBAC_DECISION' for row in audits),
        'exactFourHttpRecords': len(http) == 4,
        'responseTraceRequestIdsMatch': all(len([row for row in http
            if row['requestId'] == event['responseCorrelation']['requestId']
            and row['traceId'] == event['responseCorrelation']['traceId']
            and row['actor'] == actor_names[event['actorId']] and row['method'] == event['method']
            and row['path'] == event['path'] and row['status'] == event['status']
            and row['tenantId'] is None]) == 1 for event in live['events']),
    })
    links = []
    for event in live['events']:
        decisions = [row for row in audits if row['actorId'] == event['actorId'] and row['action'] == event['action']]
        requests = [row for row in http if row['requestId'] == event['responseCorrelation']['requestId']]
        link = {'actorId': event['actorId'], 'action': event['action'], 'method': event['method'],
                'path': event['path'], 'auditIds': [row['id'] for row in decisions],
                'httpIds': [row['id'] for row in requests], **event['responseCorrelation']}
        if len(decisions) == len(requests) == 1:
            audit_at = datetime.datetime.fromisoformat(decisions[0]['at'])
            request_at = datetime.datetime.fromisoformat(requests[0]['at'])
            link['withinTenSeconds'] = abs((audit_at - request_at).total_seconds()) <= 10
        else:
            link['withinTenSeconds'] = False
        links.append(link)
    checks['uniqueActorActionAndTimeCorrelation'] = all(link['withinTenSeconds'] for link in links)
    document['auditHttpCorrelation'] = links
    document['auditBoundary'] = ('Source precondition rejection is NOT_APPLICABLE, not a final PDP DENY. '
        'Authorization audit has no requestId/traceId fields; linkage uses fresh ID watermarks, unique actor/action '
        'and adjacent server times. HTTP rows correlate exactly to response requestId/traceId. '
        'This does not prove UI, object-range, deployment or revocation behavior.')
document['allChecksPassed'] = all(checks.values())
with args.output.open('x') as stream:
    stream.write(json.dumps(document, ensure_ascii=False, indent=2) + '\n')
print(json.dumps({'output': str(args.output), 'allChecksPassed': document['allChecksPassed'], 'checks': checks}, ensure_ascii=False))
raise SystemExit(0 if document['allChecksPassed'] else 1)
