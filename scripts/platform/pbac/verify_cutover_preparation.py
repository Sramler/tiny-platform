#!/usr/bin/env python3
"""Read-only artifact closure. Does not authorize or execute a cutover.

Exit 0: preparation artifacts and explicit inputs present (live checks still needed).
Exit 1: invalid/drifted artifacts. Exit 2: required human inputs missing.
No credential bytes, usernames, or source relationships are emitted.
"""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path

from first_policy_runtime_integrity import verify_runtime
from atomic_conversion import strict_json

PRINCIPALS = {
    'scheduling-worker', 'camunda-engine', 'export-worker',
    'numbering-publication-worker', 'demo-generator',
}


def private_file(path):
    path = Path(path).absolute()
    if any(p.is_symlink() for p in (path, *path.parents)):
        # macOS /tmp itself is an alias; callers use canonical /private/tmp.
        raise ValueError('Canonical paths without symlinks required')
    if not path.is_file() or path.stat().st_mode & 0o077:
        raise ValueError('Restricted regular evidence file required')
    return path


def read(path):
    return strict_json(private_file(path).read_text())


def sha(path):
    h = hashlib.sha256()
    with private_file(path).open('rb') as f:
        for chunk in iter(lambda: f.read(1048576), b''):
            h.update(chunk)
    return h.hexdigest()


def check_credentials(registration, secret_directory):
    directory = Path(secret_directory)
    if directory.is_symlink() or not directory.is_dir() or directory.stat().st_mode & 0o077:
        raise ValueError('Restricted credential directory required')
    rows = registration['workloads']
    if len(rows) != 5 or {r['principal'] for r in rows} != PRINCIPALS:
        raise ValueError('Exact five distinct registered principals required')
    for row in rows:
        name = row['principal']
        secret = read(directory / (name + '-secret.json'))
        if (secret.get('kind') != 'Secret' or secret.get('type') != 'Opaque'
                or secret.get('metadata', {}).get('name') != 'pbac-' + name
                or secret['metadata'].get('namespace') != 'tiny-platform'
                or set(secret.get('data', {})) != {'credential'}):
            raise ValueError('Exact workload secret identity required')
        value = base64.b64decode(secret['data']['credential'], validate=True)
        if len(value) < 48 or hashlib.sha256(value).hexdigest() != row['credentialDigest']:
            raise ValueError('Credential and native registration digest differ')


def input_blockers(inputs):
    missing = []
    governance = inputs.get('governance', {})
    proposer, reviewer = governance.get('proposerUsername'), governance.get('reviewerUsername')
    if not proposer or not reviewer:
        missing.append('EXPLICIT_TWO_GOVERNANCE_SUBJECTS')
    elif not isinstance(proposer, str) or not isinstance(reviewer, str) or proposer == reviewer:
        raise ValueError('Two distinct explicitly selected governance subjects required')
    tenant = inputs.get('tenantAcceptance', {})
    if not all(tenant.get(k) for k in ('tenantCode', 'username', 'credentialFile')):
        missing.append('EFFECTIVE_TENANT_ACCEPTANCE_IDENTITY')
    else:
        private_file(tenant['credentialFile'])
    # Exact payload approval must be supplied as evidence, not inferred from continue.
    upload = inputs.get('anonymousAcceptanceUpload', {})
    if upload.get('approved') is not True:
        missing.append('EXACT_ANONYMOUS_ACCEPTANCE_UPLOAD_AUTHORIZATION')
    elif not all(isinstance(upload.get(k), str) and len(upload[k]) == 64
                 and all(c in '0123456789abcdef' for c in upload[k])
                 for k in ('fixtureSha256', 'payloadSha256')) or upload.get('destination') != 'standard_cluster_owned_temporary_pod_and_uuid_database':
        raise ValueError('Exact payload hashes and bounded destination required')
    return missing


def main():
    parser = argparse.ArgumentParser()
    for name in ('runtime-review', 'plan', 'semantic-review', 'schemas', 'catalog',
                 'registration', 'secrets', 'patch', 'patch-review', 'output'):
        parser.add_argument('--' + name, type=Path, required=True)
    parser.add_argument('--inputs', type=Path)
    args = parser.parse_args()
    runtime = read(args.runtime_review)
    if runtime.get('approvedRuntimeIntegrity') is not True:
        raise ValueError('Reviewed final runtime required')
    manifest = Path(runtime['runtimeManifestPath']).resolve(strict=True)
    verify_runtime(manifest, manifest.parent / 'classpath', runtime['runtimeValidation'],
                   runtime['runtimeValidation']['javaExecutablePath'])
    plan, registration = read(args.plan), read(args.registration)
    semantic = read(args.semantic_review)
    if (plan.get('approved') is not True or plan.get('businessDatabase') != 'tiny_web'
            or plan['approvalEvidenceSha256'] != sha(args.semantic_review)
            or semantic.get('approvedFinitePayload') is not True
            or plan['schemaSha256'] != sha(args.schemas)
            or registration['planSha256'] != sha(args.plan)
            or registration['catalogSha256'] != sha(args.catalog)
            or registration['businessDatabase'] != 'tiny_web'):
        raise ValueError('Final schema, semantic review and registration bindings differ')
    # Registration may add credential digest/absence assertions, never alter grants.
    original = {w['principal']: w for w in plan['workloads']}
    for row in registration['workloads']:
        stripped = {k: v for k, v in row.items()
                    if k not in ('credentialDigest', 'expectedPrincipalAbsent', 'expectedGrantSetAbsent')}
        if stripped != original.get(row['principal']):
            raise ValueError('Registration grant payload drift')
    check_credentials(registration, args.secrets)
    patch, review = read(args.patch), read(args.patch_review)
    if review['patchSha256'] != sha(args.patch):
        raise ValueError('Cutover patch drift')
    tests = {r['path']: r['value'] for r in patch if r['op'] == 'test'}
    if (tests.get('/spec/replicas') != 0 or not tests.get('/metadata/uid')
            or not tests.get('/metadata/resourceVersion')
            or not tests.get('/spec/template/spec/containers/0/image')):
        raise ValueError('UID/version/old image/all-writer stop preconditions required')
    blockers = input_blockers(read(args.inputs) if args.inputs else {})
    result = {
        'kind': 'READ_ONLY_CUTOVER_PREPARATION_CHECK', 'artifactIntegrityPassed': True,
        'principalCount': 5, 'grantCount': sum(len(w['grants']) for w in plan['workloads']),
        'inputBlockers': blockers, 'mainDatabaseOrDeploymentModified': False,
        'cutoverAuthorizedByThisCheck': False,
        'liveChecksStillRequired': ['fresh_target_and_all_writer_drain',
                                   'current_actor_scope_and_strong_state',
                                   'encrypted_backup_and_exact_receipts',
                                   'post_freeze_resource_version_rebinding'],
    }
    fd = os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, 'w') as f:
        json.dump(result, f, indent=2)
    print('Artifact integrity PASS; missing input categories: ' + str(len(blockers)))
    return 2 if blockers else 0


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except (ValueError, KeyError, OSError):
        # Evidence may contain secrets. Never echo payloads or exception values.
        print('Preparation FAILED: artifact, restricted path or explicit input invalid')
        raise SystemExit(1)
