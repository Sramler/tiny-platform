#!/usr/bin/env python3
"""Isolated two-node DRAIN and full SpringLiquibase probe; never alters the business deployment."""
import hashlib
import argparse
import io
import json
from pathlib import Path
import secrets
import subprocess
import tarfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
KUBE = ['kubectl', '--kubeconfig', str(ROOT / 'deploy/standard/.local/kubeconfig'), '-n', 'tiny-platform']
RUN = secrets.token_hex(8)
NAME = 'chain-control-' + RUN
DATABASE = 'tp_control_' + RUN
USER = 'ctrl_' + RUN
PASSWORD = secrets.token_hex(32)


def k(*args, data=None, timeout=60):
    result = subprocess.run(KUBE + list(args), input=data, capture_output=True, timeout=timeout)
    if result.returncode:
        raise RuntimeError(result.stderr.decode(errors='replace').replace(PASSWORD, '[redacted]')[-3000:])
    return result.stdout


def sql(statement):
    return k('exec', '-i', 'mysql-0', '--', 'sh', '-ec',
             'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; exec mysql -uroot -N -B',
             data=statement.encode())


def archive():
    files = {}
    with zipfile.ZipFile(ROOT / 'tiny-platform-boot/target/tiny-platform-boot-1.0.0.jar') as jar:
        for name in jar.namelist():
            if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
                if Path(name).name.startswith(('tiny-oauth-server-', 'tiny-scheduling-api-')):
                    continue
                files['control/lib/' + Path(name).name] = jar.read(name)
    # Explicitly overlay current compiled host classes and resources, not the previous JAR copy.
    for module in ['tiny-platform-boot', 'tiny-scheduling/tiny-scheduling-api']:
        directory = ROOT / module / 'target/classes'
        for path in directory.rglob('*'):
            if path.is_file() and (path.suffix in ('.class', '.sql') or 'db/changelog/' in str(path)):
                files['control/classes/' + str(path.relative_to(directory))] = path.read_bytes()
    tests = ROOT / 'tiny-platform-boot/target/test-classes'
    for path in tests.glob('com/tiny/platform/infrastructure/scheduling/service/ChainRunControlClusterProbe*.class'):
        files['control/classes/' + str(path.relative_to(tests))] = path.read_bytes()
    assert any(n.endswith('ChainRunControlClusterProbe.class') for n in files), 'Compile probe first'
    output = io.BytesIO()
    with tarfile.open(fileobj=output, mode='w:gz') as tar:
        for name, content in sorted(files.items()):
            entry = tarfile.TarInfo(name)
            entry.size = len(content)
            entry.mode = 0o600
            tar.addfile(entry, io.BytesIO(content))
    data = output.getvalue()
    print('payloadSha256=' + hashlib.sha256(data).hexdigest(), flush=True)
    return data


def probe(pod, action):
    output = k('exec', pod, '--', 'java', '-Xmx320m', '-cp', '/tmp/control/classes:/tmp/control/lib/*',
               'com.tiny.platform.infrastructure.scheduling.service.ChainRunControlClusterProbe', action, timeout=300)
    marker = 'PASS ' + action
    if marker not in output.decode():
        raise AssertionError('Missing result: ' + action)
    print(marker, flush=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--allow-temporary-super', action='store_true',
                        help='Explicit approval required: grant SUPER only during isolated migration')
    parser.add_argument('--migrate-business', action='store_true',
                        help='Explicit deployment approval required: migrate existing tiny_web only; no fixtures or database deletion')
    options = parser.parse_args()
    if options.migrate_business and options.allow_temporary_super:
        parser.error('Business migration does not permit global SUPER')
    target_database = 'tiny_web' if options.migrate_business else DATABASE
    payload = archive()
    image = k('get', 'deployment', 'tiny-platform', '-o',
              'jsonpath={.spec.template.spec.containers[?(@.name=="app")].image}').decode()
    pods = []
    db_created = user_created = secret_created = False
    try:
        if not options.migrate_business:
            sql('CREATE DATABASE `' + DATABASE + '` CHARACTER SET utf8mb4;')
            db_created = True
        else:
            print('Business migration target: tiny_web; fixtures and database deletion disabled', flush=True)
        sql("CREATE USER '" + USER + "'@'%' IDENTIFIED BY '" + PASSWORD + "';")
        user_created = True
        sql("GRANT ALL PRIVILEGES ON `" + target_database + "`.* TO '" + USER + "'@'%';")
        secret = {'apiVersion': 'v1', 'kind': 'Secret', 'metadata': {'name': NAME}, 'stringData': {
            'PROBE_URL': 'jdbc:mysql://mysql:3306/' + target_database + '?allowPublicKeyRetrieval=true&useSSL=false',
            'PROBE_USER': USER, 'PROBE_PASSWORD': PASSWORD}}
        k('create', '-f', '-', data=json.dumps(secret).encode())
        secret_created = True
        for index, node in enumerate(['tiny-aio', 'tiny-worker-01']):
            pod = NAME + '-' + str(index)
            spec = {'apiVersion': 'v1', 'kind': 'Pod',
                    'metadata': {'name': pod, 'labels': {'app': 'chain-control-probe', 'access': 'mysql'}},
                    'spec': {'nodeName': node, 'restartPolicy': 'Never', 'activeDeadlineSeconds': 900,
                             'automountServiceAccountToken': False,
                             'securityContext': {'runAsNonRoot': True, 'runAsUser': 10001, 'runAsGroup': 10001,
                                                 'fsGroup': 10001, 'seccompProfile': {'type': 'RuntimeDefault'}},
                             'containers': [{'name': 'probe', 'image': image, 'imagePullPolicy': 'Never',
                                             'command': ['sh', '-ec', 'sleep 900'],
                                             'envFrom': [{'secretRef': {'name': NAME}}],
                                             'securityContext': {'allowPrivilegeEscalation': False,
                                                                 'readOnlyRootFilesystem': True,
                                                                 'capabilities': {'drop': ['ALL']}},
                                             'resources': {'requests': {'cpu': '100m', 'memory': '128Mi'},
                                                           'limits': {'cpu': '1', 'memory': '512Mi'}},
                                             'volumeMounts': [{'name': 'tmp', 'mountPath': '/tmp'}]}],
                             'volumes': [{'name': 'tmp', 'emptyDir': {}}]}}
            k('create', '-f', '-', data=json.dumps(spec).encode())
            pods.append(pod)
            k('wait', '--for=condition=Ready', 'pod/' + pod, '--timeout=90s', timeout=100)
            k('exec', '-i', pod, '--', 'tar', 'xzf', '-', '-C', '/tmp', data=payload, timeout=120)
        a, b = pods
        try:
            if options.allow_temporary_super:
                sql("GRANT SUPER ON *.* TO '" + USER + "'@'%';")
                print('Temporary migration privilege granted to isolated account', flush=True)
            probe(a, 'migrate')
            probe(b, 'migrate')
        finally:
            if options.allow_temporary_super:
                sql("REVOKE SUPER ON *.* FROM '" + USER + "'@'%';")
                remaining = sql("SELECT Super_priv FROM mysql.user WHERE User='" + USER + "' AND Host='%';")
                if remaining.strip() != b'N':
                    raise RuntimeError('Temporary migration privilege was not revoked')
                print('PASS temporary SUPER revoked before runtime verification', flush=True)
        if options.migrate_business:
            print('PASS business incremental migration and repeat migration; no fixtures executed', flush=True)
            return
        probe(a, 'fixture')
        probe(a, 'pause')
        probe(b, 'blocked')
        probe(b, 'tenant-deny')
        probe(b, 'exit')
        probe(a, 'resume')
        probe(b, 'stale-snapshot')
        print('PASS two-node DRAIN component verification; not full business UI acceptance', flush=True)
    finally:
        errors = []
        def clean(action):
            try:
                action()
            except Exception as error:
                errors.append(str(error))
        for pod in pods:
            clean(lambda p=pod: k('delete', 'pod', p, '--ignore-not-found', '--wait=true', '--timeout=40s'))
        if secret_created:
            clean(lambda: k('delete', 'secret', NAME, '--ignore-not-found'))
        if user_created:
            clean(lambda: sql("DROP USER '" + USER + "'@'%';"))
        if db_created:
            clean(lambda: sql('DROP DATABASE `' + DATABASE + '`;'))
        if errors:
            raise RuntimeError('Owned resource cleanup failed: ' + '; '.join(errors))
        print('PASS owned temporary resources cleaned', flush=True)


if __name__ == '__main__':
    main()
