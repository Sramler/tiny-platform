"""Resolve the actual business database from the live, explicitly selected deployment.

Never read Secrets, print datasource URLs, or fall back to a historic database.
"""
import hashlib
import json
import re


def resolve_business_database(cluster, requested=None):
    deployment = json.loads(cluster.k('get', 'deployment', 'tiny-platform', '-o', 'json'))
    metadata = deployment.get('metadata', {})
    containers = deployment['spec']['template']['spec']['containers']
    applications = [item for item in containers if item.get('name') == 'app']
    if len(applications) != 1:
        raise ValueError('Exactly one authoritative application container required')
    urls = [item for item in applications[0].get('env', []) if item.get('name') == 'SPRING_DATASOURCE_URL']
    if len(urls) != 1 or not isinstance(urls[0].get('value'), str) or 'valueFrom' in urls[0]:
        raise ValueError('Explicit deployment datasource URL required; no historic database fallback')
    match = re.fullmatch(r'jdbc:mysql://([a-z0-9.-]+):([0-9]{1,5})/([a-z][a-z0-9_]{0,63})(?:\?[^\r\n]*)?', urls[0]['value'])
    if not match:
        raise ValueError('Unsupported authoritative datasource address; URL suppressed')
    host, port, database = match.groups()
    if host not in ('mysql', 'mysql.tiny-platform', 'mysql.tiny-platform.svc', 'mysql.tiny-platform.svc.cluster.local') or port != '3306':
        raise ValueError('Snapshot SQL transport does not match the authoritative datasource')
    if metadata.get('namespace') != 'tiny-platform' or not metadata.get('uid'):
        raise ValueError('Exact business deployment identity required')
    if requested is not None and requested != database:
        raise ValueError('Requested database differs from the live business deployment')
    identity = dict(database=database, deploymentName='tiny-platform', deploymentUid=metadata['uid'],
                    namespace='tiny-platform', sourceField='spec.template.spec.containers[app].env.SPRING_DATASOURCE_URL',
                    host=host, port=int(port),
                    datasourceValueSha256=hashlib.sha256(urls[0]['value'].encode()).hexdigest())
    source_digest = hashlib.sha256(json.dumps(identity, sort_keys=True, separators=(',', ':')).encode()).hexdigest()
    return dict(identity, resourceVersion=metadata.get('resourceVersion'), sourceDigest=source_digest)
