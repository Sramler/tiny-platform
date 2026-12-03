#!/usr/bin/env python3
"""Start the actual application and inventory its registry in a disposable MySQL schema.

Root must be the sole Maven owner. Explicit engine DDL is allowed only in the
random schema created by this process, never in a configured business database.
"""
import argparse
import os
from pathlib import Path
import re
import secrets
import subprocess
import json
import time
import tempfile
import zipfile
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--workflow', action='store_true')
    parser.add_argument('--scheduling-workload-principal', help='Explicit owned scheduling identity for the actual composition; no registration or grant is created')
    parser.add_argument('--verify-numbering-grpc', action='store_true', help='Verify actual enabled gRPC beans/lifecycle and unauthenticated transport')
    parser.add_argument('--verify-readiness-probe', action='store_true', help='Include actual standard-extend probe composition and reject fresh head0 traffic')
    parser.add_argument('--log', required=True, type=Path)
    parser.add_argument('--engine-jar', type=Path, help='Exact resolved engine jar; required for explicit owned engine DDL')
    parser.add_argument('--maven-repository', type=Path, help='Use an explicitly selected existing local Maven repository')
    args = parser.parse_args()
    if not args.scheduling_workload_principal or not re.fullmatch(r'[a-z][a-z0-9-]{0,63}',args.scheduling_workload_principal):
        raise ValueError('Explicit valid scheduling workload principal required; no fallback identity')
    if args.maven_repository is not None and not args.maven_repository.is_dir():
        raise ValueError('Selected Maven repository must already exist')
    if not os.environ.get('DB_PASSWORD'):
        print('Missing DB_PASSWORD; environment prerequisite'); return 2
    root = Path(__file__).resolve().parents[3]
    if args.workflow:
        if args.engine_jar is None or not args.engine_jar.is_file():
            raise ValueError('Workflow inventory needs the explicitly resolved engine jar')
        pom = ET.parse(root / 'pom.xml')
        version = pom.findtext('{http://maven.apache.org/POM/4.0.0}properties/{http://maven.apache.org/POM/4.0.0}camunda.version')
        if args.engine_jar.name != 'camunda-engine-' + version + '.jar':
            raise ValueError('Engine version disagrees with the authoritative build')
    database = 'tp_pbac_runtime_' + secrets.token_hex(16)
    if not re.fullmatch(r'tp_pbac_runtime_[0-9a-f]{32}', database):
        raise ValueError('Owned schema required')
    environment = dict(os.environ)
    environment['TINY_SCHEDULING_WORKLOAD_PRINCIPAL'] = args.scheduling_workload_principal
    environment.update(MYSQL_PWD=os.environ['DB_PASSWORD'],
        E2E_DB_HOST=os.environ.get('DB_HOST', '127.0.0.1'),
        E2E_DB_PORT=os.environ.get('DB_PORT', '3306'),
        E2E_DB_USER=os.environ.get('DB_USER', 'root'),
        E2E_DB_PASSWORD=os.environ['DB_PASSWORD'], E2E_DB_NAME=database)
    mysql = ['mysql', '--protocol=TCP', '--batch', '--skip-column-names',
        '--host=' + environment['E2E_DB_HOST'], '--port=' + environment['E2E_DB_PORT'],
        '--user=' + environment['E2E_DB_USER']]

    def sql(statement):
        result = subprocess.run(mysql, env=environment, input=statement.encode(),
            capture_output=True, timeout=30)
        if result.returncode:
            raise RuntimeError('Owned schema operation failed; connection output suppressed')

    created = False
    private_files = tempfile.TemporaryDirectory(prefix='tp_pbac_inventory_files_')
    private_root = Path(private_files.name).resolve(strict=True)
    os.chmod(private_root, 0o700)
    for directory in ('staging', 'scratch'):
        (private_root / directory).mkdir(mode=0o700)
    try:
        sql('CREATE DATABASE `' + database + '`'); created = True
        if args.workflow:
            # Use the resolved engine's official DDL, with application schema auto-update disabled.
            # No business database name can enter this block.
            with zipfile.ZipFile(args.engine_jar) as archive:
                for kind in ('engine', 'history', 'case.engine', 'case.history', 'decision.engine', 'decision.history'):
                    name = 'org/camunda/bpm/engine/db/create/activiti.mysql.create.' + kind + '.sql'
                    sql('USE `' + database + '`;\n' + archive.read(name).decode('utf-8'))

        command = ['mvn', '-pl', 'tiny-platform-boot', '-am',
            '-Dspring.config.location=' + (root / 'tiny-platform-boot/src/main/resources/application.yaml').as_uri(),
            '-Dtest=com.tiny.platform.core.oauth.security.ApiEndpointControllerMappingDriftIT#exportRuntimePbacEntryInventory',
            '-Dsurefire.failIfNoSpecifiedTests=false',
            '-Dtiny.export.native.staging-directory=' + str(private_root / 'staging'),
            '-Dtiny.export.native.scratch-directory=' + str(private_root / 'scratch'),
            '-Dcamunda.bpm.enabled=' + str(args.workflow).lower(),
            '-Dcamunda.bpm.job-execution.enabled=false',
            '-Dcamunda.bpm.database.schema-update=false', 'test']
        if args.verify_numbering_grpc:
            command[1:1]=['-Dtiny.numbering.grpc.enabled=true','-Dtiny.numbering.grpc.issuer=urn:tiny:pbac:owned-inventory','-Dspring.grpc.server.port=0','-Dpbac.inventory.verify-numbering-grpc=true']
        if args.verify_readiness_probe:
            command[1:1]=['-Dspring.profiles.include=standard-extend','-Dspring.liquibase.enabled=true','-Dpbac.inventory.verify-readiness-probe=true']
        if args.maven_repository is not None:
            command.insert(1, '-Dmaven.repo.local=' + str(args.maven_repository.resolve()))
        args.log.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(args.log, os.O_CREAT | os.O_WRONLY | os.O_TRUNC, 0o600)
        os.chmod(args.log, 0o600)
        started_ns = time.time_ns()
        with os.fdopen(fd, 'w') as output:
            result = subprocess.run(command, cwd=root, env=environment,
                stdout=output, stderr=subprocess.STDOUT, timeout=1800)
        if result.returncode == 0:
            report = root / 'tiny-platform-boot/target/surefire-reports/TEST-com.tiny.platform.core.oauth.security.ApiEndpointControllerMappingDriftIT.xml'
            if not report.is_file() or report.stat().st_mtime_ns < started_ns:
                raise RuntimeError('Fresh actual application test report required')
            tests = ET.parse(report)
            selected = [case for case in tests.iter('testcase') if case.get('name') == 'exportRuntimePbacEntryInventory']
            if len(selected) != 1 or any(selected[0].find(name) is not None for name in ('failure', 'error', 'skipped')):
                raise RuntimeError('Exact inventory test must execute successfully without skipping')
            suffix = '-workflow' if args.workflow else ''
            target = root / 'tiny-platform-boot/target'
            for name in ('pbac-operation-catalog', 'pbac-operation-schemas', 'pbac-http-entrypoints'):
                artifact = target / (name + suffix + '.json')
                if not artifact.is_file() or artifact.stat().st_mtime_ns < started_ns:
                    raise RuntimeError('Fresh actual runtime artifact required')
                data = json.loads(artifact.read_text())
                if data.get('schemaVersion') != 1:
                    raise RuntimeError('Exact runtime artifact schema required')
                if name == 'pbac-http-entrypoints':
                    if data.get('workflowEnabled') != args.workflow or data.get('entryCount', 0) <= 0:
                        raise RuntimeError('Actual requested workflow context inventory required')
                    for entry in data.get('entries', []):
                        scopes = entry.get('byScope')
                        if not isinstance(scopes, dict) or set(scopes) != {'TENANT', 'PLATFORM'}:
                            raise RuntimeError('Exact scope inventory required; default scope inference forbidden')
                        for scope, binding in scopes.items():
                            if binding is not None and (binding.get('scopeType') != scope or not all(binding.get(key) for key in ('action', 'executionPoint', 'resourceType'))):
                                raise RuntimeError('Invalid runtime scope binding')
                        if not entry.get('protocolClassification'):
                            raise RuntimeError('Explicit protocol review classification required')
                elif not data.get('operations'):
                    raise RuntimeError('Actual registry must contain operations')
        if result.returncode == 0:
            ownership_artifact = root / 'tiny-platform-boot/target' / ('pbac-carrier-http-ownership' + ('-workflow' if args.workflow else '') + '.json')
            if not ownership_artifact.is_file() or ownership_artifact.stat().st_mtime_ns < started_ns:
                raise RuntimeError('Fresh actual carrier ownership evidence required')
            ownership = json.loads(ownership_artifact.read_text())
            if set(ownership) != {'TENANT', 'PLATFORM'}:
                raise RuntimeError('Both exact scopes required for carrier ownership')
            for scope, row in ownership.items():
                if row.get('scopeType') != scope or not all(row.get(key) is True for key in ('protocolRejected', 'unknownRejected', 'wrongScopeRejected')):
                    raise RuntimeError('Actual carrier ownership rejection assertions required')
        if result.returncode == 0:
            risk_artifact = root / 'tiny-platform-boot/target/pbac-trusted-risk-composition.json'
            if not risk_artifact.is_file() or risk_artifact.stat().st_mtime_ns < started_ns:
                raise RuntimeError('Fresh actual trusted-risk composition evidence required')
            risk = json.loads(risk_artifact.read_bytes())
            operation_count = len(json.loads((root / 'tiny-platform-boot/target' / ('pbac-operation-catalog' + ('-workflow' if args.workflow else '') + '.json')).read_bytes())['operations'])
            if risk.get('riskAttributeCount') != 4 or risk.get('actualActionsValidated') != operation_count or any(risk.get(key) is not True for key in ('actualHttpRiskAfterOriginalAdmission','actualMissingOriginalProofRejected')):
                raise RuntimeError('Actual risk schema/admission assembly assertions required')
            if args.verify_numbering_grpc and risk.get('actualGrpcProviderBound') is not True:
                raise RuntimeError('Actual gRPC risk provider binding required')
            if risk.get('externalDeviceCapability') != 'NOT_CONFIGURED_ACTIVATION_REJECTED':
                raise RuntimeError('Unconfigured device capability must not be represented as implemented')
        if result.returncode == 0 and args.verify_numbering_grpc:
            grpc_artifact = root / 'tiny-platform-boot/target' / ('pbac-numbering-grpc-composition' + ('-workflow' if args.workflow else '') + '.json')
            if not grpc_artifact.is_file() or grpc_artifact.stat().st_mtime_ns < started_ns:
                raise RuntimeError('Fresh actual gRPC composition receipt required')
            grpc_data = json.loads(grpc_artifact.read_bytes())
            if grpc_data.get('methodCount') != 16 or grpc_data.get('noOriginalProofRejected') is not True or grpc_data.get('listeningCount', 0) < 1:
                raise RuntimeError('Complete actual gRPC server composition required')
        if result.returncode == 0 and args.verify_readiness_probe:
            probe_artifact = root / 'tiny-platform-boot/target/pbac-current-policy-readiness-composition.json'
            if not probe_artifact.is_file() or probe_artifact.stat().st_mtime_ns < started_ns:
                raise RuntimeError('Fresh actual standard-extend readiness composition required')
            probe = json.loads(probe_artifact.read_bytes())
            if any(probe.get(key) is not True for key in ('actualStandardExtendProfile', 'actualProbeBean', 'headZeroReady503', 'liveness200', 'headBodyEmpty')):
                raise RuntimeError('Actual Boot readiness/liveness composition assertions required')
        print('Actual application inventory ' + ('PASS' if result.returncode == 0 else 'FAIL')
              + '; workflow=' + str(args.workflow) + '; final business PEP evidence remains separate')
        return result.returncode
    finally:
        try:
            if created:
                sql('DROP DATABASE `' + database + '`')
                print('Owned application schema cleanup PASS')
        finally:
            private_files.cleanup()


if __name__ == '__main__':
    raise SystemExit(main())
