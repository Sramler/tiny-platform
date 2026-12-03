#!/usr/bin/env python3
"""Explicit retained synthetic dataset; runtime DML credentials, no scheduling state writes."""
import argparse
import importlib.util
import json
import re
from pathlib import Path

spec = importlib.util.spec_from_file_location('example_probe', Path(__file__).with_name('verify-mysql-example.py'))
probe = importlib.util.module_from_spec(spec)
spec.loader.exec_module(probe)

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('dataset')
    args = parser.parse_args()
    if not re.fullmatch(r'e2e_unload_[a-z0-9]{8,40}', args.dataset):
        parser.error('Dedicated synthetic dataset key required')
    k = probe.cluster.k
    name = 'example-seed-' + probe.cluster.RUN
    image = k('get', 'deployment', 'tiny-platform', '-o', 'jsonpath={.spec.template.spec.containers[?(@.name=="app")].image}').decode()
    env = [{'name': 'PROBE_' + target, 'valueFrom': {'secretKeyRef': {
        'name': 'mysql-business-example', 'key': 'TINY_SCHEDULING_MYSQL_EXAMPLE_' + source}}}
        for target, source in [('URL', 'JDBC_URL'), ('USER', 'USERNAME'), ('PASSWORD', 'PASSWORD')]]
    pod = {'apiVersion': 'v1', 'kind': 'Pod', 'metadata': {'name': name, 'labels': {'access': 'mysql'}},
        'spec': {'nodeName': 'tiny-aio', 'restartPolicy': 'Never', 'activeDeadlineSeconds': 300,
            'automountServiceAccountToken': False,
            'securityContext': {'runAsNonRoot': True, 'runAsUser': 10001, 'runAsGroup': 10001, 'fsGroup': 10001,
                'seccompProfile': {'type': 'RuntimeDefault'}},
            'containers': [{'name': 'seed', 'image': image, 'imagePullPolicy': 'Never', 'command': ['sleep', '300'],
                'env': env, 'resources': {'limits': {'memory': '512Mi', 'cpu': '1'}},
                'securityContext': {'allowPrivilegeEscalation': False, 'readOnlyRootFilesystem': True,
                    'capabilities': {'drop': ['ALL']}}, 'volumeMounts': [{'name': 'tmp', 'mountPath': '/tmp'}]}],
            'volumes': [{'name': 'tmp', 'emptyDir': {}}]}}
    k('create', '-f', '-', data=json.dumps(pod).encode())
    try:
        k('wait', '--for=condition=Ready', 'pod/' + name, '--timeout=60s', timeout=65)
        k('exec', '-i', name, '--', 'tar', 'xzf', '-', '-C', '/tmp', data=probe.payload(), timeout=120)
        result = k('exec', name, '--', 'java', '-Xmx320m', '-cp', '/tmp/example/classes:/tmp/example/lib/*',
            'com.tiny.platform.examples.mysql.ExampleDatabaseProbe', 'seed-platform', args.dataset)
        assert b'PASS retained platform fixture' in result
        print('PASS retained platform fixture ' + args.dataset)
    finally:
        k('delete', 'pod', name, '--wait=false')

if __name__ == '__main__':
    main()
