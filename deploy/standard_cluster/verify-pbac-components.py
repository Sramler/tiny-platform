#!/usr/bin/env python3
"""Two-node PBAC component acceptance; does not switch the business deployment.

Requires current Maven test-compile outputs and the boot JAR for third-party jars.
Creates only uniquely owned pods, a secret, database and least-privilege database user.
Finally removes them. No production business tables, deployment or policies are changed.
"""
import hashlib
import io
import json
from pathlib import Path
import secrets
import subprocess
import tarfile
import time
import zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
KUBE = ['kubectl', '--kubeconfig', str(ROOT / 'deploy/standard/.local/kubeconfig'), '-n', 'tiny-platform']
RUN = secrets.token_hex(8)
NAME = 'pbac-probe-' + RUN
DATABASE = 'tp_pbac_' + RUN
USER = 'pbac_' + RUN
PASSWORD = secrets.token_hex(32)
NODES = ['tiny-aio', 'tiny-worker-01']


def k(*args, data=None, timeout=60):
    result = subprocess.run(KUBE + list(args), input=data, capture_output=True, timeout=timeout)
    if result.returncode:
        # Do not echo request bodies (SQL and Secret bodies include temporary credentials).
        raise RuntimeError('kubectl operation failed: ' + result.stderr.decode(errors='replace').replace(PASSWORD, '[redacted]'))
    return result.stdout


def sql(statement):
    return k('exec', '-i', 'mysql-0', '--', 'sh', '-ec',
             'MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; '
             'exec mysql -uroot --batch --skip-column-names', data=statement.encode())


def archive():
    files = {}
    # Use current compiled first-party code, never the older copies inside the boot JAR.
    def reactor_modules(directory):
        yield directory
        pom = directory / 'pom.xml'
        if not pom.is_file():
            raise ValueError('Reactor module has no POM: ' + str(directory))
        document = ET.parse(pom)
        for module in document.findall('./{*}modules/{*}module'):
            child = (directory / module.text.strip()).resolve()
            if not child.is_relative_to(ROOT):
                raise ValueError('Reactor module escapes workspace')
            yield from reactor_modules(child)
    owners = {}
    for module in reactor_modules(ROOT):
        folder = module / 'target/classes'
        for path in folder.rglob('*.class'):
            relative = str(path.relative_to(folder))
            if relative in owners:
                raise ValueError('Duplicate compiled first-party class: ' + relative)
            owners[relative] = module
            files['pbac/classes/' + relative] = path.read_bytes()
    test = ROOT / 'tiny-access-control-jpa/target/test-classes'
    for path in test.glob('com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/PbacClusterProbe*.class'):
        files['pbac/classes/' + str(path.relative_to(test))] = path.read_bytes()
    oauth_tests = ROOT / 'tiny-platform-boot/target/test-classes'
    for path in oauth_tests.glob('com/tiny/platform/core/oauth/security/MfaClusterProbe*.class'):
        files['pbac/classes/' + str(path.relative_to(oauth_tests))] = path.read_bytes()
    assert any('MfaClusterProbe.class' in name for name in files), 'Compile OAuth test classes first'
    assert any('PbacClusterProbe.class' in name for name in files), 'Run Maven test-compile first'
    with zipfile.ZipFile(ROOT / 'tiny-platform-boot/target/tiny-platform-boot-1.0.0.jar') as boot:
        for name in boot.namelist():
            if name.startswith('BOOT-INF/lib/') and name.endswith('.jar') and not Path(name).name.startswith('tiny-'):
                files['pbac/lib/' + Path(name).name] = boot.read(name)
    migration = ROOT / 'tiny-platform-boot/src/main/resources/db/changelog/279-pbac-policy-release.yaml'
    files['pbac/279-pbac-policy-release.yaml'] = migration.read_bytes()
    files['pbac/297-pbac-policy-consumer.yaml'] = (ROOT / 'tiny-platform-boot/src/main/resources/db/changelog/297-pbac-policy-consumer.yaml').read_bytes()
    output = io.BytesIO()
    with tarfile.open(fileobj=output, mode='w:gz') as tar:
        for name, content in sorted(files.items()):
            item = tarfile.TarInfo(name)
            item.size = len(content)
            item.mode = 0o600
            tar.addfile(item, io.BytesIO(content))
    payload = output.getvalue()
    print('payloadSha256=' + hashlib.sha256(payload).hexdigest(), flush=True)
    return payload


def probe(pod, operation):
    output = k('exec', pod, '--', 'java', '-Xmx192m', '-cp', '/tmp/pbac/classes:/tmp/pbac/lib/*',
               'com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PbacClusterProbe', operation)
    # Emit only probe result markers, not migration/library logs.
    for line in output.decode().splitlines():
        if line.startswith(('PASS ', 'DECISION ')):
            print(line, flush=True)
    if ('PASS ' + operation + ' ') not in output.decode():
        raise AssertionError('Missing probe success marker')


def main():
    payload = archive()
    image = k('get', 'deployment', 'tiny-platform', '-o',
              'jsonpath={.spec.template.spec.containers[?(@.name=="app")].image}').decode()
    created_pods = []
    created_secret = False
    created_database = False
    created_user = False
    try:
        sql('CREATE DATABASE `' + DATABASE + '`;')
        created_database = True
        sql("CREATE USER '" + USER + "'@'%' IDENTIFIED BY '" + PASSWORD + "';")
        created_user = True
        sql("GRANT ALL PRIVILEGES ON `" + DATABASE + "`.* TO '" + USER + "'@'%';")
        secret = {'apiVersion': 'v1', 'kind': 'Secret', 'metadata': {'name': NAME},
                  'stringData': {'PBAC_PASSWORD': PASSWORD, 'PBAC_USER': USER, 'PBAC_DATABASE': DATABASE}}
        k('create', '-f', '-', data=json.dumps(secret).encode())
        created_secret = True
        for index, node in enumerate(NODES):
            pod = NAME + '-' + str(index)
            spec = {'apiVersion': 'v1', 'kind': 'Pod',
                    'metadata': {'name': pod, 'labels': {'app': 'pbac-probe', 'access': 'mysql'}},
                    'spec': {'nodeName': node, 'restartPolicy': 'Never', 'activeDeadlineSeconds': 600,
                             'automountServiceAccountToken': False,
                             'securityContext': {'runAsNonRoot': True, 'runAsUser': 10001,
                                                 'runAsGroup': 10001, 'fsGroup': 10001,
                                                 'seccompProfile': {'type': 'RuntimeDefault'}},
                             'containers': [{'name': 'probe', 'image': image, 'imagePullPolicy': 'Never',
                                             'command': ['sh', '-ec', 'sleep 600'],
                                             'envFrom': [{'secretRef': {'name': NAME}}],
                                             'env': [{'name': 'PBAC_NODE', 'value': node}],
                                             'securityContext': {'allowPrivilegeEscalation': False,
                                                                 'readOnlyRootFilesystem': True,
                                                                 'capabilities': {'drop': ['ALL']}},
                                             'resources': {'requests': {'cpu': '100m', 'memory': '128Mi'},
                                                           'limits': {'cpu': '1', 'memory': '512Mi'}},
                                             'volumeMounts': [{'name': 'tmp', 'mountPath': '/tmp'}]}],
                             'volumes': [{'name': 'tmp', 'emptyDir': {}}]}}
            k('create', '-f', '-', data=json.dumps(spec).encode())
            created_pods.append(pod)
            k('wait', '--for=condition=Ready', 'pod/' + pod, '--timeout=90s', timeout=100)
            k('exec', '-i', pod, '--', 'tar', 'xzf', '-', '-C', '/tmp', data=payload, timeout=100)
        a, b = created_pods
        mfa_class = 'com.tiny.platform.core.oauth.security.MfaClusterProbe'
        synthetic = k('exec', a, '--', 'java', '-Xmx192m', '-cp', '/tmp/pbac/classes:/tmp/pbac/lib/*', mfa_class, 'issue')
        result = k('exec', '-i', b, '--', 'java', '-Xmx192m', '-cp', '/tmp/pbac/classes:/tmp/pbac/lib/*',
                   mfa_class, 'verify', data=synthetic)
        if b'PASS MFA cross-node' not in result:
            raise AssertionError('MFA cross-node probe failed')
        print(result.decode().strip(), flush=True)
        probe(a, 'init')
        probe(a, 'consume-first')
        probe(b, 'allow')
        probe(b, 'self-deny')
        probe(a, 'revoke-grant')
        probe(b, 'grant-deny')
        probe(a, 'restore-grant')
        probe(b, 'allow')
        probe(a, 'revoke')
        probe(b, 'consume-next')
        probe(a, 'consume-restart')
        probe(b, 'deny')
        # Remove only the probe's database network entitlement; existing policies stay untouched.
        k('label', 'pod', b, 'access-')
        time.sleep(3)
        probe(b, 'offline')
        k('label', 'pod', b, 'access=mysql')
        time.sleep(3)
        probe(b, 'deny')
        print('PASS two-node component checks (not business HTTP acceptance)', flush=True)
    finally:
        errors = []
        def cleanup(action):
            try:
                action()
            except Exception as error:
                errors.append(str(error))
        for pod in created_pods:
            cleanup(lambda p=pod: k('delete', 'pod', p, '--ignore-not-found', '--wait=true', '--timeout=40s'))
        if created_secret:
            cleanup(lambda: k('delete', 'secret', NAME, '--ignore-not-found'))
        if created_user:
            cleanup(lambda: sql("DROP USER '" + USER + "'@'%';"))
        if created_database:
            cleanup(lambda: sql('DROP DATABASE `' + DATABASE + '`;'))
        if errors:
            raise RuntimeError('Owned resource cleanup failed: ' + '; '.join(errors))
        print('PASS owned pods/secret/database/user cleanup', flush=True)


if __name__ == '__main__':
    main()
