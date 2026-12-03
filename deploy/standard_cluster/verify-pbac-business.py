#!/usr/bin/env python3
"""Execute approval or workflow application/PEP fixtures on both standard_cluster nodes.

Uses the latest successful Maven test classpath and current compiled classes. Temporary
pods and a database user can access only this run's random database namespace. Does not
replace the business deployment; this is isolated application acceptance, not cutover or capacity acceptance. A shared-database handshake additionally verifies
that a retained authenticated JVM observes a source revocation committed on the other node.
"""
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import re
import tarfile
import shlex
import sys
import time
import threading
import xml.etree.ElementTree as ET
import zipfile

spec = importlib.util.spec_from_file_location('component_probe', Path(__file__).with_name('verify-pbac-components.py'))
cluster = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cluster)
ROOT, RUN, PASSWORD, USER = cluster.ROOT, cluster.RUN, cluster.PASSWORD, cluster.USER
PREFIX = 'tp_pbac_' + RUN + '_'
NAME = 'pbac-business-' + RUN


def archive(workflow=False, publication=False):
    fixture = 'PolicyPublicationPbacMySqlIT' if publication else 'WorkflowTaskClaimPbacMySqlIT' if workflow else 'PlatformApprovalPbacExecutionMySqlIT'
    launcher = 'PolicyPublicationPbacClusterProbe' if publication else 'WorkflowTaskPbacClusterProbe' if workflow else 'PlatformApprovalPbacClusterProbe'
    report = ROOT / ('tiny-platform-boot/target/surefire-reports/TEST-com.tiny.platform.boot.pbac.' + fixture + '.xml')
    suite = ET.parse(report).getroot()
    assert all(suite.get(key) == '0' for key in ('failures', 'errors', 'skipped')), 'Require successful local application tests'
    source_file = ROOT / ('tiny-platform-boot/src/test/java/com/tiny/platform/boot/pbac/' + fixture + '.java')
    expected_tests = len(re.findall(r'@Test\b', source_file.read_text()))
    if int(suite.get('tests')) != expected_tests:
        raise ValueError('Require a complete successful local fixture run before packaging: report=' + suite.get('tests') + ', source=' + str(expected_tests))

    classpath = next(p.get('value') for p in suite.find('properties') if p.get('name') == 'java.class.path')
    files = {}
    agent = None
    jars = []
    jar_classes = set()
    for index, entry in enumerate(classpath.split(':')):
        path = Path(entry)
        if not path.exists():
            raise ValueError('Missing test classpath entry; finish the Maven build before packaging: ' + str(path))
        if path.is_file() and path.suffix == '.jar':
            with zipfile.ZipFile(path) as dependency:
                jar_classes.update(name for name in dependency.namelist() if name.endswith('.class'))
            name = 'pbac/lib/' + str(index) + '-' + path.name
            content = path.read_bytes()
            if name in files and files[name] != content:
                raise ValueError('Ambiguous classpath JAR: ' + path.name)
            files[name] = content
            jars.append('/tmp/' + name)
            if path.name.startswith('mockito-core-'):
                agent = '/tmp/' + name
        elif path.is_dir():
            for item in path.rglob('*.class'):
                relative = item.relative_to(path).as_posix()
                if path.name == 'test-classes' and not relative.startswith('com/tiny/platform/boot/pbac/'):
                    continue
                name = 'pbac/classes/' + relative
                content = item.read_bytes()
                if name in files and files[name] != content:
                    raise ValueError('Ambiguous classpath class: ' + relative)
                files[name] = content
    # Maven startup validation can clean/recompile reactor output. Reject an
    # incomplete snapshot locally, before creating any cluster resources.
    for required in (
        'com/tiny/platform/core/oauth/model/SecurityUser.class',
        'com/tiny/platform/boot/pbac/' + fixture + '.class',
        'com/tiny/platform/boot/pbac/' + launcher + '.class',
    ):
        assert 'pbac/classes/' + required in files or required in jar_classes, (
            'Incomplete reactor classes; finish Maven before packaging: ' + required)
    resources = ['db/changelog/279-pbac-policy-release.yaml']
    resources += (['db/changelog/298-pbac-policy-proposals.yaml'] if publication else ['db/changelog/286-pbac-workflow-task-claim.yaml', 'db/changelog/287-pbac-workflow-task-complete.yaml', 'db/changelog/288-pbac-workflow-task-read.yaml', 'db/changelog/289-remove-instance-task-read-bypass.yaml', 'db/changelog/290-pbac-workflow-instance-state.yaml', 'db/changelog/291-pbac-workflow-instance-read.yaml', 'db/changelog/292-pbac-workflow-history-read.yaml', 'db/changelog/293-pbac-workflow-instance-delete.yaml', 'db/changelog/294-pbac-workflow-instance-start.yaml', 'db/changelog/295-pbac-workflow-definition-operations.yaml', 'db/changelog/296-pbac-workflow-definition-read.yaml', 'db/changelog/301-pbac-workflow-deployment-read.yaml', 'db/changelog/302-pbac-workflow-deployment-delete.yaml', 'db/changelog/303-pbac-workflow-deployment-create.yaml', 'db/changelog/304-pbac-workflow-model-mutations.yaml', 'db/changelog/305-pbac-workflow-model-read.yaml', 'db/changelog/306-pbac-workflow-model-drafts.yaml', 'db/changelog/307-pbac-workflow-model-deploy.yaml', 'db/changelog/308-pbac-workflow-content-tools.yaml', 'db/changelog/309-pbac-workflow-engine-read.yaml']
                  if workflow else ['pbac/platform-role-approval-candidate.json', 'db/changelog/285-pbac-approval-detail-carrier.yaml', 'db/changelog/310-pbac-platform-role-catalog.yaml', 'db/changelog/311-pbac-approval-precheck-carrier.yaml', 'db/changelog/312-pbac-platform-user-read.yaml', 'db/changelog/313-pbac-platform-role-delta.yaml', 'db/changelog/314-pbac-platform-user-mutations.yaml', 'db/changelog/315-retire-role-resource-alias.yaml', 'db/changelog/316-pbac-managed-role-read.yaml', 'db/changelog/317-pbac-role-permission-delta.yaml', 'db/changelog/318-pbac-role-permission-read.yaml', 'db/changelog/319-pbac-role-definitions.yaml', 'db/changelog/320-pbac-permission-queries.yaml', 'db/changelog/321-pbac-permission-status.yaml', 'db/changelog/322-pbac-authorization-audit-retention.yaml', 'db/changelog/323-pbac-audit-retention-index.yaml', 'db/changelog/324-pbac-authorization-audit-queries.yaml', 'db/changelog/325-pbac-authentication-audit-queries.yaml', 'db/changelog/326-pbac-role-member-deltas.yaml', 'db/changelog/327-pbac-self-login-history.yaml', 'db/changelog/328-pbac-user-role-deltas.yaml', 'db/changelog/329-pbac-role-constraint-violations.yaml', 'db/changelog/330-pbac-role-constraint-read.yaml', 'db/changelog/331-pbac-role-constraint-mutations.yaml', 'db/changelog/332-pbac-idempotent-metrics.yaml', 'db/changelog/333-retire-idempotent-metrics-alias.yaml', 'db/changelog/334-pbac-idempotent-console.yaml', 'db/changelog/335-pbac-token-inspection.yaml', 'db/changelog/336-pbac-platform-dictionary.yaml', 'db/changelog/337-dictionary-actor-identity.yaml', 'db/changelog/338-dictionary-overlay-identity.yaml', 'db/changelog/339-pbac-tenant-dictionary.yaml', 'db/changelog/340-numbering-publication-authority.yaml', 'db/changelog/341-pbac-numbering-rules.yaml', 'db/changelog/342-pbac-menu-administration.yaml', 'db/changelog/343-retire-menu-parent-template-alias.yaml', 'db/changelog/344-pbac-menu-navigation.yaml', 'db/changelog/345-pbac-leaf-carrier-administration.yaml', 'db/changelog/346-pbac-ui-action-navigation.yaml', 'db/changelog/347-pbac-tenant-user-list.yaml', 'db/changelog/348-pbac-platform-tenant-user-read.yaml', 'db/changelog/349-pbac-tenant-directory.yaml', 'db/changelog/350-pbac-tenant-authorization-summary.yaml', 'db/changelog/351-pbac-tenant-lifecycle.yaml', 'db/changelog/352-pbac-tenant-profile.yaml', 'db/changelog/353-pbac-numbering-ledger.yaml', 'db/changelog/354-pbac-numbering-allocation.yaml', 'db/changelog/240-numbering-business-flow-external-outbox.yaml', 'db/changelog/sql/numbering-business-flow-external-outbox.sql', 'db/changelog/359-numbering-template-provenance.yaml', 'db/changelog/360-pbac-numbering-governance.yaml', 'db/changelog/361-tenant-membership-revision.yaml', 'db/changelog/362-pbac-tenant-membership.yaml', 'db/changelog/363-pbac-membership-batch-retire-global-user-lifecycle.yaml', 'db/changelog/364-run-control-authority.yaml', 'db/changelog/365-pbac-run-control.yaml', 'db/changelog/366-pbac-organization-query.yaml', 'db/changelog/367-pbac-export-task-query.yaml', 'db/changelog/368-pbac-scheduling-audit-query.yaml', 'db/changelog/369-pbac-scheduling-audit-menu.yaml', 'db/changelog/370-quarantine-empty-scheduling-history-duplicates.yaml', 'db/changelog/371-pbac-scheduling-cluster.yaml', 'db/changelog/372-pbac-scheduling-executor-query.yaml', 'db/changelog/373-pbac-scheduling-task-type-query.yaml', 'db/changelog/374-pbac-task-type-command-state.yaml', 'db/changelog/375-pbac-task-type-command-carriers.yaml', 'db/changelog/376-pbac-scheduling-task-query.yaml', 'db/changelog/377-pbac-task-command-state.yaml', 'db/changelog/378-pbac-task-command-carriers.yaml', 'db/changelog/379-pbac-task-schedule-activation.yaml', 'db/changelog/380-pbac-chain-command-state.yaml', 'db/changelog/381-pbac-chain-root-carriers.yaml', 'db/changelog/382-pbac-chain-version-command-state.yaml', 'db/changelog/383-pbac-chain-viewport-command-state.yaml', 'db/changelog/384-pbac-chain-version-carriers.yaml', 'db/changelog/385-retire-chain-partial-graph-carriers.yaml', 'db/changelog/357-numbering-business-flow-authority.yaml', 'db/changelog/358-pbac-numbering-business-flow.yaml', 'db/changelog/355-numbering-regulatory-authority.yaml', 'db/changelog/356-pbac-numbering-regulatory.yaml', 'db/changelog/242-numbering-regulatory-ledger-governance.yaml', 'db/changelog/243-numbering-regulatory-tamper-evident-audit.yaml', 'db/changelog/159-platform-role-constraints-normalized-tenant-unique.yaml'])
    # Package the current complete migration resource tree, including native credential
    # and durable-delegation schemas referenced by the complete domain fixture.
    resource_root = ROOT / 'tiny-platform-boot/src/main/resources'
    resources = sorted(set(resources) | {
        item.relative_to(resource_root).as_posix()
        for item in (resource_root / 'db/changelog').rglob('*') if item.is_file()
    })
    for resource in resources:
        source = ROOT / 'tiny-platform-boot/src/main/resources' / resource
        compiled = ROOT / 'tiny-platform-boot/target/classes' / resource
        assert source.read_bytes() == compiled.read_bytes(), 'Stale compiled resource: ' + resource
        files['pbac/classes/' + resource] = compiled.read_bytes()
    if not workflow and not publication:
        numbering = ROOT / 'tiny-numbering/tiny-numbering-jdbc'
        for resource in ('db/tiny-numbering-schema.sql', 'db/tiny-numbering-structured-rule-002.sql'):
            source = numbering / 'src/main/resources' / resource
            compiled = numbering / 'target/classes' / resource
            assert source.read_bytes() == compiled.read_bytes(), 'Stale numbering resource: ' + resource
            files['pbac/classes/' + resource] = compiled.read_bytes()
    # Delegation migrations are contributed by module resources, not all by boot.
    for entry in classpath.split(':'):
        compiled_root = Path(entry)
        if not compiled_root.is_dir() or compiled_root.name != 'classes':
            continue
        source_root = compiled_root.parent.parent / 'src/main/resources'
        for compiled in (compiled_root / 'db/changelog').rglob('*'):
            if not compiled.is_file():
                continue
            relative = compiled.relative_to(compiled_root).as_posix()
            source = source_root / relative
            if not source.is_file() or source.read_bytes() != compiled.read_bytes():
                raise ValueError('Stale contributed migration resource: ' + relative)
            name = 'pbac/classes/' + relative
            content = compiled.read_bytes()
            if name in files and files[name] != content:
                raise ValueError('Ambiguous contributed migration resource: ' + relative)
            files[name] = content
    assert 'pbac/classes/com/tiny/platform/boot/pbac/' + launcher + '.class' in files, 'Compile cluster launcher first'
    assert agent, 'Mockito startup agent missing'
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode='w:gz') as output:
        for name, data in sorted(files.items()):
            item = tarfile.TarInfo(name)
            item.size, item.mode = len(data), 0o600
            output.addfile(item, io.BytesIO(data))
    payload = buffer.getvalue()
    print('payloadSha256=' + hashlib.sha256(payload).hexdigest(), flush=True)
    return payload, agent, int(suite.get('tests')), ':'.join(['/tmp/pbac/classes'] + jars)


def shared_revocation(pods, agent, classpath, publication=False, workflow=False):
    print("RUN BUSINESS SHARED observer=" + pods[0] + " writer=" + pods[1], flush=True)
    launcher = ['java', '-Xmx384m', '-javaagent:' + agent, '-cp', classpath,
                'com.tiny.platform.boot.pbac.' + ('PolicyPublicationPbacClusterProbe' if publication else 'WorkflowTaskPbacClusterProbe' if workflow else 'PlatformApprovalPbacClusterProbe')]
    observer = shlex.join(launcher + ['observe-revocation'])
    cluster.k('exec', pods[0], '--', 'sh', '-c',
              '(' + observer + ' > /tmp/shared-probe.log 2>&1; echo $? > /tmp/shared-probe.exit) < /dev/null > /dev/null 2>&1 &')
    deadline = time.monotonic() + 180
    database = None
    while time.monotonic() < deadline:
        output = cluster.k('exec', pods[0], '--', 'cat', '/tmp/shared-probe.log').decode()
        match = re.search(r'^READY BUSINESS SHARED (' + re.escape(PREFIX) + r'[a-f0-9]{32})$', output, re.M)
        if match:
            database = match.group(1)
            break
        finished = cluster.k('exec', pods[0], '--', 'sh', '-c', 'test ! -f /tmp/shared-probe.exit || cat /tmp/shared-probe.exit').strip()
        if finished:
            raise RuntimeError('Shared observer exited before ready: ' + output[-3000:])
        time.sleep(1)
    if database is None:
        raise RuntimeError('Shared observer readiness timed out')
    remote = cluster.k('exec', pods[1], '--', *launcher, 'revoke', database, timeout=60).decode()
    assert 'PASS BUSINESS SHARED remote source revocation committed' in remote
    while time.monotonic() < deadline:
        status = cluster.k('exec', pods[0], '--', 'sh', '-c', 'test ! -f /tmp/shared-probe.exit || cat /tmp/shared-probe.exit').strip()
        if status:
            output = cluster.k('exec', pods[0], '--', 'cat', '/tmp/shared-probe.log').decode()
            assert status == b'0', 'Shared observer failed: ' + output[-3000:]
            marker = ('workflow query and deletion' if workflow else 'current query and approval')
            assert 'PASS BUSINESS SHARED ' + marker + ' reject committed remote revocation' in output
            if workflow:
                assert 'PASS BUSINESS SHARED model query and mutation reject committed remote revocation' in output
            elif not publication:
                assert 'PASS BUSINESS SHARED tenant user list rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform tenant user reads reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant directory rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant authorization summary rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant lifecycle rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED numbering governance rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant membership rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant membership batch rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED run control read and replay reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED organization queries reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant export queries reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant scheduling audit rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform scheduling audit rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED scheduling cluster rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED executor catalogue rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform task type rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant task type rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform task type commands reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform task query rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant task type commands reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant task query rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform task commands and receipt replay reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant task commands and receipt replay reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform chain activation revocation rejects replay and permits authorized disable' in output
                assert 'PASS BUSINESS SHARED platform chain queries commands and receipt replay reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant chain activation revocation rejects replay and permits authorized disable' in output
                assert 'PASS BUSINESS SHARED platform chain version graph viewport and receipt replay reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant chain version graph viewport and receipt replay reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant chain queries commands and receipt replay reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform task activation revocation rejects replay and permits authorized disable' in output
                assert 'PASS BUSINESS SHARED tenant task activation revocation rejects replay and permits authorized disable' in output
                assert 'PASS BUSINESS SHARED platform export queries reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED numbering business flow rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED numbering regulatory rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED numbering allocation rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED numbering ledger rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant profile rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED UI projection rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED leaf carrier definitions and requirements reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED menu administration and navigation reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED violation queries reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED constraint queries reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED constraint mutations reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED metrics reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED console queries and mutations reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED token inspection rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED dictionary queries and mutations reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant dictionary queries and mutations reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED role catalog rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED proposal precheck rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED platform user queries reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED role delta and precheck reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED permission binding reads reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED role definitions reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED permission definitions and reverse bindings reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED permission status rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED permission delegation rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED managed role reads reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED profile lifecycle rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED authentication audit query and export reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant role member query and delta reject committed remote revocation' in output
                assert 'PASS BUSINESS SHARED self login history rejects committed remote revocation' in output
                assert 'PASS BUSINESS SHARED tenant user role query and delta reject committed remote revocation' in output
            for line in (remote + '\n' + output).splitlines():
                if line.startswith('PASS BUSINESS SHARED'):
                    print(line, flush=True)
            return
        time.sleep(1)
    raise RuntimeError('Shared observer completion timed out')



class ImmutableTriggerProvisioner:
    """Provision only two fixed DDL statements in this run's owned fixture schemas.

    MySQL binlog requires elevated DDL privileges; probe users keep database-only
    grants. Credentials and arbitrary SQL are never delegated to the probe JVM.
    """
    def __init__(self):
        self.stop = threading.Event()
        self.failure = None
        self.thread = threading.Thread(target=self.run, name='pbac-owned-trigger-ddl', daemon=True)

    def run(self):
        try:
            while not self.stop.wait(0.5):
                schemas = cluster.sql("SELECT TABLE_SCHEMA FROM information_schema.TABLES WHERE TABLE_NAME='pbac_probe_trigger_request';").decode().splitlines()
                for schema in schemas:
                    if not re.fullmatch(re.escape(PREFIX) + '[a-f0-9]{32}', schema):
                        continue
                    # A fixture can drop its database between enumeration and query.
                    try:
                        pending = cluster.sql('SELECT event_name FROM `' + schema + "`.pbac_probe_trigger_request WHERE status='PENDING';").decode().splitlines()
                    except RuntimeError as error:
                        if 'ERROR 1146' in str(error) or 'ERROR 1049' in str(error):
                            continue
                        raise
                    for event in pending:
                        if event not in ('UPDATE', 'DELETE'):
                            raise ValueError('Unknown trigger delegation event')
                        trigger = 'trg_numbering_regulatory_audit_no_' + event.lower()
                        cluster.sql('USE `' + schema + '`; CREATE TRIGGER `' + trigger + '` BEFORE ' + event +
                                    " ON numbering_regulatory_audit FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='regulatory audit is immutable';" +
                                    "UPDATE pbac_probe_trigger_request SET status='READY' WHERE event_name='" + event + "';")
        except Exception as error:
            self.failure = error

    def close(self):
        self.stop.set()
        self.thread.join(timeout=65)
        if self.thread.is_alive():
            raise RuntimeError('Owned trigger provisioner did not stop')
        if self.failure:
            raise RuntimeError('Owned trigger provisioning failed') from self.failure


def main():
    if sys.argv[1:] not in ([], ["--cross-node-only"], ["--workflow-only"], ["--publication-only"]):
        raise ValueError("Supported options: --cross-node-only, --workflow-only, --publication-only")
    workflow = sys.argv[1:] == ["--workflow-only"]
    publication = sys.argv[1:] == ["--publication-only"]
    payload, agent, count, classpath = archive(workflow, publication)
    # The first pod must survive the second node's sequential fixture run and
    # both shared-source handshakes. Bound lifetime by the frozen fixture size.
    probe_lifetime = max(900, 300 + len(cluster.NODES) * ((count + 63) // 64) * 180)
    image = cluster.k('get', 'deployment', 'tiny-platform', '-o',
        'jsonpath={.spec.template.spec.containers[?(@.name=="app")].image}').decode()
    pods, created_user, created_secret = [], False, False
    triggers = ImmutableTriggerProvisioner() if not workflow and not publication else None
    try:
        cluster.sql("CREATE USER '" + USER + "'@'%' IDENTIFIED BY '" + PASSWORD + "';")
        created_user = True
        # Escape underscores: SQL database privileges must match this run's prefix only.
        pattern = PREFIX.replace('_', '\\_') + '%'
        cluster.sql("GRANT ALL PRIVILEGES ON `" + pattern + "`.* TO '" + USER + "'@'%';")
        secret = {'apiVersion': 'v1', 'kind': 'Secret', 'metadata': {'name': NAME},
            'stringData': {'DB_USER': USER, 'DB_PASSWORD': PASSWORD}}
        cluster.k('create', '-f', '-', data=json.dumps(secret).encode())
        created_secret = True
        if triggers:
            triggers.thread.start()
        for index, node in enumerate(cluster.NODES):
            pod = NAME + '-' + str(index)
            spec = {'apiVersion': 'v1', 'kind': 'Pod',
                'metadata': {'name': pod, 'labels': {'app': 'pbac-business-probe', 'access': 'mysql'}},
                'spec': {'nodeName': node, 'restartPolicy': 'Never', 'activeDeadlineSeconds': probe_lifetime,
                    'automountServiceAccountToken': False,
                    'securityContext': {'runAsNonRoot': True, 'runAsUser': 10001, 'runAsGroup': 10001,
                        'fsGroup': 10001, 'seccompProfile': {'type': 'RuntimeDefault'}},
                    'containers': [{'name': 'probe', 'image': image, 'imagePullPolicy': 'Never',
                        'command': ['sh', '-ec', 'sleep ' + str(probe_lifetime)],
                        'envFrom': [{'secretRef': {'name': NAME}}],
                        'env': [{'name': 'DB_HOST', 'value': 'mysql'}, {'name': 'DB_PORT', 'value': '3306'},
                            {'name': 'PBAC_TEST_DATABASE_PREFIX', 'value': PREFIX},
                            {'name': 'PBAC_PROBE_ADMIN_TRIGGERS', 'value': 'true' if triggers else 'false'}],
                        'securityContext': {'allowPrivilegeEscalation': False, 'readOnlyRootFilesystem': True,
                            'capabilities': {'drop': ['ALL']}},
                        'resources': {'requests': {'cpu': '100m', 'memory': '192Mi'},
                            'limits': {'cpu': '2', 'memory': '768Mi'}},
                        'volumeMounts': [{'name': 'tmp', 'mountPath': '/tmp'}]}],
                    'volumes': [{'name': 'tmp', 'emptyDir': {}}]}}
            cluster.k('create', '-f', '-', data=json.dumps(spec).encode())
            pods.append(pod)
            cluster.k('wait', '--for=condition=Ready', 'pod/' + pod, '--timeout=90s', timeout=100)
            cluster.k('exec', '-i', pod, '--', 'tar', 'xzf', '-', '-C', '/tmp', data=payload, timeout=180)
            if not sys.argv[1:] or workflow or publication:
                print('RUN BUSINESS node=' + node, flush=True)
                try:
                    if publication or workflow:
                        output = cluster.k('exec', pod, '--', 'java', '-Xmx384m', '-javaagent:' + agent,
                            '-cp', classpath, 'com.tiny.platform.boot.pbac.' + ('PolicyPublicationPbacClusterProbe' if publication else 'WorkflowTaskPbacClusterProbe'), timeout=600).decode()
                    else:
                        # Bound fixture retention without increasing the process memory budget.
                        batches = (count + 63) // 64
                        outputs = []
                        observed = set()
                        for batch in range(batches):
                            chunk = cluster.k('exec', pod, '--', 'java', '-Xmx384m', '-javaagent:' + agent,
                                '-cp', classpath, 'com.tiny.platform.boot.pbac.PlatformApprovalPbacClusterProbe',
                                'batch', str(batch), str(batches), timeout=600).decode()
                            expected = len(range(batch, count, batches))
                            assert 'PASS BUSINESS BATCH ' + str(batch) + '/' + str(batches) + ' COUNT ' + str(expected) in chunk.splitlines(), 'Incomplete probe batch'
                            names = [line for line in chunk.splitlines() if line.startswith('PASS BUSINESS ') and not line.startswith(('PASS BUSINESS BATCH ', 'PASS BUSINESS SHARED '))]
                            assert len(names) == expected and not observed.intersection(names), 'Duplicate or missing test scenarios'
                            observed.update(names)
                            outputs.append(chunk)
                            print(node + ': PASS probe batch ' + str(batch + 1) + '/' + str(batches) + ' scenarios=' + str(expected), flush=True)
                        assert len(observed) == count, 'Incomplete full probe coverage'
                        output = '\n'.join(outputs) + '\nPASS BUSINESS TOTAL ' + str(count)
                except Exception:
                    # Bounded diagnostic only: no pod environment or Secret is exposed.
                    try:
                        events = cluster.k('exec', pod, '--', 'cat', '/sys/fs/cgroup/memory.events').decode()
                        print('PROBE memory.events node=' + node + '\n' + events, flush=True)
                    except Exception:
                        print('PROBE memory.events unavailable node=' + node, flush=True)
                    raise
                markers = [line for line in output.splitlines() if line.startswith('PASS BUSINESS')]
                if 'PASS BUSINESS TOTAL ' + str(count) not in markers:
                    totals = [line for line in markers if line.startswith('PASS BUSINESS TOTAL ')]
                    raise AssertionError('Business completion count mismatch on ' + node + ': expected=' + str(count) + ', observed=' + ','.join(totals))
                for marker in markers:
                    print(node + ': ' + marker, flush=True)
        shared_revocation(pods, agent, classpath, publication, workflow)
        shared_revocation(list(reversed(pods)), agent, classpath, publication, workflow)
    finally:
        failures = []
        if triggers and triggers.thread.ident is not None:
            try:
                triggers.close()
            except Exception as error:
                failures.append(str(error))
        for pod in pods:
            try:
                cluster.k('delete', 'pod', pod, '--ignore-not-found', '--wait=true', '--timeout=60s', timeout=70)
            except Exception as error:
                failures.append(str(error))
        if created_user:
            try:
                schemas = cluster.sql('SELECT SCHEMA_NAME FROM information_schema.SCHEMATA;').decode().splitlines()
                for schema in schemas:
                    if re.fullmatch(re.escape(PREFIX) + '[a-f0-9]{32}', schema):
                        cluster.sql('DROP DATABASE `' + schema + '`;')
                cluster.sql("DROP USER IF EXISTS '" + USER + "'@'%';")
            except Exception as error:
                failures.append(str(error))
        if created_secret:
            try:
                cluster.k('delete', 'secret', NAME, '--ignore-not-found')
            except Exception as error:
                failures.append(str(error))
        if failures:
            raise RuntimeError('Owned probe cleanup failed: ' + '; '.join(failures))
        print('PASS BUSINESS owned pods/secret/user/databases cleaned', flush=True)


if __name__ == '__main__':
    main()
