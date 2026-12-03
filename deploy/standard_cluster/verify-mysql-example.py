#!/usr/bin/env python3
"""E1 isolated real MySQL probe. No tiny_web writes or application replacement."""
import importlib.util
import hashlib
import argparse
import io
import json
import tarfile
import zipfile

from pathlib import Path

spec = importlib.util.spec_from_file_location('cluster_probe', Path(__file__).with_name('verify-chain-control.py'))
cluster = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cluster)
cluster.DATABASE = 'tp_example_' + cluster.RUN
cluster.USER = 'ex_' + cluster.RUN
cluster.NAME = 'mysql-example-' + cluster.RUN


def payload():
    files = {}
    with zipfile.ZipFile(cluster.ROOT / 'tiny-platform-boot/target/tiny-platform-boot-1.0.0.jar') as jar:
        for name in jar.namelist():
            if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
                if Path(name).name.startswith('tiny-scheduling-mysql-example-'):
                    continue  # Current classes/resources below are the single authoritative copy.
                files['example/lib/' + Path(name).name] = jar.read(name)
    for output in ['classes', 'test-classes']:
        base = cluster.ROOT / 'examples/scheduling-mysql/target' / output
        for path in base.rglob('*'):
            if path.is_file():
                files['example/classes/' + str(path.relative_to(base))] = path.read_bytes()
    for artifact in ['sshd-core','sshd-common']:
        path=Path('/usr/local/data/repo/org/apache/sshd')/artifact/'2.15.0'/(artifact+'-2.15.0.jar')
        files['example/lib/'+path.name]=path.read_bytes()
    assert 'example/classes/com/tiny/platform/examples/mysql/ExampleDatabaseProbe.class' in files
    result = io.BytesIO()
    with tarfile.open(fileobj=result, mode='w:gz') as archive:
        for name, data in files.items():
            entry = tarfile.TarInfo(name)
            entry.size = len(data)
            archive.addfile(entry, io.BytesIO(data))
    return result.getvalue()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--export-image', help='Locally imported non-root Perl acceptance image')
    parser.add_argument('--ssh-image', help='Locally imported SSH runner image on tiny-worker-01')
    parser.add_argument('--ssh-only', action='store_true', help='Run fresh migration and SSH component only')
    options = parser.parse_args()
    if options.ssh_only and not options.ssh_image:
        parser.error('--ssh-only requires --ssh-image')
    data = payload()
    print('payloadSha256=' + hashlib.sha256(data).hexdigest(), flush=True)
    k, sql = cluster.k, cluster.sql
    db, user, name = cluster.DATABASE, cluster.USER, cluster.NAME
    created_db = created_user = created_secret = created_pod = created_export_pod = False
    try:
        sql('CREATE DATABASE `' + db + '` CHARACTER SET utf8mb4;')
        created_db = True
        sql("CREATE USER '" + user + "'@'%' IDENTIFIED BY '" + cluster.PASSWORD + "';")
        created_user = True
        sql("GRANT ALL ON `" + db + "`.* TO '" + user + "'@'%';")
        k('create', '-f', '-', data=json.dumps({'apiVersion': 'v1', 'kind': 'Secret', 'metadata': {'name': name},
            'stringData': {'PROBE_URL': 'jdbc:mysql://mysql:3306/' + db + '?useSSL=false&allowPublicKeyRetrieval=true',
                           'PROBE_USER': user, 'PROBE_PASSWORD': cluster.PASSWORD,
                           'EXAMPLE_DB_NAME': db, 'EXAMPLE_DB_HOST': 'mysql', 'EXAMPLE_DB_USER': user,
                           'EXAMPLE_DB_PASSWORD': cluster.PASSWORD, 'EXAMPLE_EXPORT_ROOT': '/tmp/exports'}}).encode())
        created_secret = True
        image = k('get', 'deployment', 'tiny-platform', '-o',
                  'jsonpath={.spec.template.spec.containers[?(@.name=="app")].image}').decode()
        pod = {'apiVersion': 'v1', 'kind': 'Pod', 'metadata': {'name': name, 'labels': {'access': 'mysql'}},
            'spec': {'nodeName': 'tiny-aio', 'restartPolicy': 'Never', 'activeDeadlineSeconds': 600,
                'automountServiceAccountToken': False,
                'securityContext': {'runAsNonRoot': True, 'runAsUser': 10001, 'runAsGroup': 10001, 'fsGroup': 10001,
                                    'seccompProfile': {'type': 'RuntimeDefault'}},
                'containers': [{'name': 'probe', 'image': image, 'imagePullPolicy': 'Never', 'command': ['sleep', '600'],
                    'envFrom': [{'secretRef': {'name': name}}],
                    'securityContext': {'allowPrivilegeEscalation': False, 'readOnlyRootFilesystem': True,
                                        'capabilities': {'drop': ['ALL']}},
                    'resources': {'limits': {'memory': '512Mi', 'cpu': '1'}},
                    'volumeMounts': [{'name': 'tmp', 'mountPath': '/tmp'}]}],
                'volumes': [{'name': 'tmp', 'emptyDir': {}}]}}
        k('create', '-f', '-', data=json.dumps(pod).encode())
        created_pod = True
        k('wait', '--for=condition=Ready', 'pod/' + name, '--timeout=60s', timeout=65)
        k('exec', '-i', name, '--', 'tar', 'xzf', '-', '-C', '/tmp', data=data, timeout=120)
        command = ['exec', name, '--', 'java', '-Xmx320m', '-cp', '/tmp/example/classes:/tmp/example/lib/*',
                   'com.tiny.platform.examples.mysql.ExampleDatabaseProbe']
        for _ in range(2):
            output = k(*command, 'migrate', timeout=60).decode()
            assert 'PASS migration' in output
        print('PASS fresh/repeat SpringLiquibase', flush=True)
        sql("REVOKE ALL PRIVILEGES ON `" + db + "`.* FROM '" + user + "'@'%';")
        sql("GRANT SELECT, INSERT, UPDATE, DELETE ON `" + db + "`.* TO '" + user + "'@'%';")
        if not options.ssh_only:
            print(k(*command, timeout=60).decode(), flush=True)
            transport_command = command[:-1] + ['com.tiny.platform.examples.mysql.ExampleTransportProbe']
            print(k(*transport_command, timeout=90).decode(), flush=True)
            callback_command = command[:-1] + ['com.tiny.platform.examples.mysql.ExampleCallbackProbe']
            print(k(*callback_command, timeout=90).decode(), flush=True)
            receipt_command = command[:-1] + ['com.tiny.platform.examples.mysql.ExampleReceiptProbe']
            print(k(*receipt_command, timeout=90).decode(), flush=True)
            recovery_command = command[:-1] + ['com.tiny.platform.examples.mysql.ExampleDeliveryRecoveryProbe']
            print(k(*recovery_command, timeout=120).decode(), flush=True)
        if options.ssh_image:
            from ssh_example_probe import verify
            verify(cluster, name, command, options.ssh_image)
        if options.export_image:
            export_command = command[:-1] + ['com.tiny.platform.examples.mysql.ExampleExportProbe']
            print(k(*export_command, 'prepare', timeout=60).decode(), flush=True)
            export_pod = json.loads(json.dumps(pod))
            export_pod['metadata']['name'] = name + '-export'
            export_pod['spec']['containers'][0]['image'] = options.export_image
            k('create', '-f', '-', data=json.dumps(export_pod).encode())
            created_export_pod = True
            k('wait', '--for=condition=Ready', 'pod/' + name + '-export', '--timeout=60s', timeout=65)
            k('exec', name + '-export', '--', 'mkdir', '/tmp/exports')
            for dataset in ['e2e_unload_77778888', 'e2e_unload_88889999']:
                for kind, expected in [('INCREMENT', 20), ('FULL', 100)]:
                    if dataset.endswith('9999'):
                        expected = 0
                    run = ['exec', name + '-export', '--', 'perl', '/opt/tiny-export/export-mysql.pl', dataset, kind]
                    first = json.loads(k(*run, timeout=60))
                    second = json.loads(k(*run, timeout=60))
                    assert first == second and first['rows'] == expected, 'Repeat export changed artifact'
                    artifact = first['artifactId']
                    assert artifact == 'platform/20990911/' + dataset + '/business_data_' + kind.lower() + '.txt'
                    content = k('exec', name + '-export', '--', 'cat', '/tmp/exports/' + artifact)
                    manifest = k('exec', name + '-export', '--', 'cat', '/tmp/exports/' + artifact + '.ok').decode()
                    fields = dict(line.split('=', 1) for line in manifest.splitlines())
                    assert len(content) == first['bytes'] == int(fields['bytes'])
                    assert hashlib.sha256(content).hexdigest() == first['sha256'] == fields['sha256']
                    assert int(fields['rows']) == expected
                    assert fields['batch_id'] == dataset and fields['data_date'] == '20990911' and fields['format_version'] == '1'
                    if expected == 0:
                        assert content == b'', 'Empty export must be zero bytes'
                    else:
                        lines = content.decode('utf-8').splitlines()
                        assert lines[0].split('\x01') == ['business_id', 'amount_cent', 'text_value', 'operation']
                        assert len(lines) == expected + 1
                        rows = [line.split('\x01') for line in lines[1:]]
                        assert all(len(row) == 4 for row in rows)
                        assert rows[0][2] == '中文\\1换行\\n反斜杠\\\\N' and rows[1][2] == '\\N'
                        for row in rows:
                            identity = int(row[0])
                            assert int(row[1]) == (1500 if identity <= 10 else 2000 if identity >= 101 else 1000)
                        if kind == 'FULL':
                            assert sum(int(row[1]) for row in rows) == 110000
                            assert {int(row[0]) for row in rows} == set(range(1, 101)) - set(range(11, 16)) | set(range(101, 106))
                            assert all(row[3] == 'FULL' for row in rows)
                        else:
                            assert {int(row[0]) for row in rows} == set(range(1, 16)) | set(range(101, 106))
                            assert all(row[3] == ('UPDATE' if int(row[0]) <= 10 else 'DELETE' if int(row[0]) <= 15 else 'INSERT') for row in rows)
                    print('PASS Perl ' + kind + ' rows=' + str(expected) + ' immutable TXT/OK/hash', flush=True)
            for rejected in [
                ['perl', '/opt/tiny-export/export-mysql.pl', '../escape', 'FULL'],
                ['env', 'EXAMPLE_TENANT_ID=11', 'perl', '/opt/tiny-export/export-mysql.pl', 'e2e_unload_77778888', 'FULL']]:
                try:
                    k('exec', name + '-export', '--', *rejected, timeout=60)
                except RuntimeError as error:
                    assert 'Usage:' in str(error) or 'Export failed at snapshot' in str(error), 'Unexpected rejection cause'
                else:
                    raise AssertionError('Unsafe dataset/wrong scope accepted')
            print('PASS Perl path input and wrong-scope rejection', flush=True)
            print(k(*export_command, 'verify', timeout=60).decode(), flush=True)
            print(k(*export_command, 'cleanup', timeout=60).decode(), flush=True)
        print('PASS requested isolated components, DML-only (not scheduler/chain E2E or full E2–E5 acceptance)', flush=True)
    finally:
        errors = []
        actions = []
        if created_export_pod:
            actions.append(lambda: k('delete', 'pod', name + '-export', '--ignore-not-found', '--wait=true', '--timeout=40s'))
        if created_pod:
            actions.append(lambda: k('delete', 'pod', name, '--ignore-not-found', '--wait=true', '--timeout=40s'))
        if created_secret:
            actions.append(lambda: k('delete', 'secret', name, '--ignore-not-found'))
        if created_db:
            actions.append(lambda: sql('DROP DATABASE `' + db + '`;'))
        if created_user:
            actions.append(lambda: sql("DROP USER '" + user + "'@'%';"))
        for action in actions:
            try:
                action()
            except Exception as error:
                errors.append(str(error))
        if errors:
            raise RuntimeError('Cleanup failed: ' + '; '.join(errors))
        print('Temporary example database/account/pod/secret removed', flush=True)


if __name__ == '__main__':
    main()
