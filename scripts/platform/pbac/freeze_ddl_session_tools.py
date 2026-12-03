"""Compile reviewed DDL/session helpers against one verified frozen runtime; no DB action."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess

from first_policy_runtime_integrity import sha, verify_runtime


def write(path, value):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, 'w') as stream:
        json.dump(value, stream, indent=2)
        stream.write('\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('repo', 'runtime-manifest', 'classpath-file', 'java', 'javac', 'output'):
        parser.add_argument('--' + name, type=Path, required=True)
    args = parser.parse_args()
    repo = args.repo.resolve(strict=True)
    java = args.java.resolve(strict=True)
    cp = args.classpath_file.read_text().strip()
    validation = dict(runtimeManifestSha256=sha(args.runtime_manifest),
                      classpathContentSha256=hashlib.sha256(cp.encode()).hexdigest(),
                      javaExecutablePath=str(java), javaExecutableSha256=sha(java))
    cp, _ = verify_runtime(args.runtime_manifest, args.classpath_file, validation, java)
    if args.output.exists():
        raise ValueError('Fresh unapproved helper bundle required')
    output = args.output.resolve()
    output.mkdir(mode=0o700)
    classes = output / 'classes'
    classes.mkdir(mode=0o700)
    implementation = []
    for name in ('ForwardDdlMaintenance.java', 'SessionCutoverMaintenance.java'):
        source = repo / 'scripts/platform/pbac' / name
        if source.is_symlink() or not source.is_file():
            raise ValueError('Real reviewed helper source required')
        target = output / name
        shutil.copyfile(source, target)
        target.chmod(0o600)
        implementation.append(dict(relativePath=name, sha256=sha(target)))
    subprocess.run([str(args.javac), '--release', '21', '-cp', cp, '-d', str(classes),
                    *[str(output / entry['relativePath']) for entry in implementation]], check=True)
    compiled = []
    for path in sorted(classes.rglob('*.class')):
        path.chmod(0o600)
        compiled.append(dict(relativePath=str(path.relative_to(classes)), sha256=sha(path)))
    common = ('scripts/platform/pbac/run_forward_ddl_maintenance.py',
              'scripts/platform/pbac/ddl_maintenance_authority.py',
              'scripts/platform/pbac/live_cutover_authority.py',
              'scripts/platform/pbac/mysql_transaction.py',
              'deploy/standard_cluster/business_database.py',
              'deploy/standard_cluster/verify-pbac-components.py')
    manifests = {}
    for operation in ('ddl', 'session'):
        shared = common + (('scripts/platform/pbac/run_session_cutover_maintenance.py',
                            'scripts/platform/pbac/session_cutover_authority.py')
                           if operation == 'session' else ())
        path = output / (operation + '-implementation-manifest.json')
        write(path, dict(implementationFiles=implementation, classFiles=compiled,
                         sharedDependencies=[dict(target=name, sha256=sha(repo / name)) for name in shared]))
        manifests[operation] = dict(path=str(path), sha256=sha(path))
    write(output / 'compile-review.json', dict(status='COMPILED_REVIEW_REQUIRED',
          runtimeValidation=validation, implementationManifests=manifests,
          toolSha256=sha(Path(__file__)), javacExecutableSha256=sha(args.javac),
          databaseActionExecuted=False))
    print('DDL/session helpers compiled against verified frozen bytes; live execution not performed')


if __name__ == '__main__':
    main()
