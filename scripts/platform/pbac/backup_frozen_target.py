#!/usr/bin/env python3
"""Encrypted, compressed recovery backup of the exact drained business target.

No plaintext dump or credentials are written to disk or emitted. The random
recovery key and ciphertext remain local mode0600; no backup is uploaded.
This does not stop writers, change data, or grant runtime authorization.
"""
import argparse
import hashlib
import hmac
import importlib.util
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
from live_cutover_authority import build_authority
from ddl_maintenance_authority import private

ROOT = Path(__file__).resolve().parents[3]

def write_new(path, raw):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, 'wb') as output:
        output.write(raw)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('intent', 'freeze', 'output'):
        parser.add_argument('--'+name, type=Path, required=True)
    args = parser.parse_args()
    intent = json.loads(private(args.intent))
    frozen_raw = private(args.freeze)
    if hashlib.sha256(frozen_raw).hexdigest() != intent.get('writerFreezeSha256'):
        raise ValueError('Exact reviewed freeze required')
    binding, fence = build_authority(intent['database'], json.loads(frozen_raw), intent,
                                    ticket_kind='PBAC_FORWARD_DDL_CHANGE_TICKET')
    if binding['serverUuid'] != intent.get('serverUuid'):
        raise ValueError('Backup target server changed')
    if args.output.exists() or args.output.parent.is_symlink() or args.output.parent.stat().st_mode & 0o077:
        raise ValueError('New backup directory under private parent required')
    if shutil.disk_usage(args.output.parent).free < 2*1024**3:
        raise ValueError('Recovery backup requires at least 2GiB free')
    openssl = shutil.which('openssl')
    if not openssl:
        raise ValueError('OpenSSL required')
    args.output.mkdir(mode=0o700)
    key = args.output/'recovery.key'
    archive = args.output/'database.sql.gz.enc'
    write_new(key, secrets.token_hex(32).encode()+b'\n')
    spec = importlib.util.spec_from_file_location('pbac_backup_cluster',
                                                ROOT/'deploy/standard_cluster/verify-pbac-components.py')
    cluster = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(cluster)
    # The canonical database was verified by build_authority. No password is
    # transferred into local arguments, files, stderr or stdout.
    remote = ('MYSQL_PWD=$(cat /run/secrets/mysql/root-password); export MYSQL_PWD; '
              'exec mysqldump -uroot --single-transaction --quick --routines --triggers --events '
              '--no-tablespaces --set-gtid-purged=OFF '+binding['database'])
    fence()
    processes = []
    confirmed = False
    fd = os.open(archive, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    try:
        with os.fdopen(fd, 'wb') as output:
            dump = subprocess.Popen(cluster.KUBE+['exec', 'mysql-0', '--', 'sh', '-ec', remote],
                                    stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            processes.append(dump)
            compressed = subprocess.Popen(['gzip', '-c'], stdin=dump.stdout,
                                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            processes.append(compressed)
            dump.stdout.close()
            encrypted = subprocess.Popen([openssl, 'enc', '-aes-256-cbc', '-pbkdf2',
                                          '-iter', '200000', '-salt', '-pass', 'file:'+str(key)],
                                         stdin=compressed.stdout, stdout=output,
                                         stderr=subprocess.DEVNULL)
            processes.append(encrypted)
            compressed.stdout.close()
            codes = [p.wait(timeout=1800) for p in reversed(processes)]
            if any(codes) or archive.stat().st_size == 0:
                raise RuntimeError('Recovery backup pipeline failed; private diagnostics suppressed')
        fence()
        checksum = hashlib.sha256()
        authentication = hmac.new(private(key), digestmod=hashlib.sha256)
        with archive.open('rb') as stream:
            for chunk in iter(lambda: stream.read(1024*1024), b''):
                checksum.update(chunk)
                authentication.update(chunk)
        # Verify complete decryption and gzip integrity without executing SQL or
        # persisting the recovered plaintext, including the mysqldump footer.
        decrypted = subprocess.Popen([openssl, 'enc', '-d', '-aes-256-cbc', '-pbkdf2',
                                      '-iter', '200000', '-pass', 'file:'+str(key),
                                      '-in', str(archive)], stdout=subprocess.PIPE,
                                     stderr=subprocess.DEVNULL)
        processes.append(decrypted)
        recovered = subprocess.Popen(['gzip', '-dc'], stdin=decrypted.stdout,
                                     stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        processes.append(recovered)
        decrypted.stdout.close()
        plaintext_hash = hashlib.sha256()
        plaintext_bytes = 0
        tail = b''
        for chunk in iter(lambda: recovered.stdout.read(1024*1024), b''):
            plaintext_hash.update(chunk)
            plaintext_bytes += len(chunk)
            tail = (tail+chunk)[-1024:]
        recovered.stdout.close()
        if recovered.wait(timeout=60) or decrypted.wait(timeout=60) or b'-- Dump completed on ' not in tail:
            raise RuntimeError('Complete backup recovery stream required')
        fence()
        review = {'kind':'PBAC_FROZEN_TARGET_BACKUP', 'database':binding['database'],
                  'serverUuid':binding['serverUuid'], 'deploymentUid':binding['deploymentUid'],
                  'writerFreezeSha256':hashlib.sha256(frozen_raw).hexdigest(),
                  'backupSha256':checksum.hexdigest(), 'ciphertextHmacSha256':authentication.hexdigest(),
                  'ciphertextBytes':archive.stat().st_size, 'format':'gzip+openssl-aes-256-cbc-pbkdf2-200000',
                  'plaintextPersisted':False, 'plaintextCredentialsExported':False,
                  'includesSensitiveRecoveryData':True,
                  'recoveryVerified':True, 'recoverySqlExecuted':False,
                  'recoveryVerificationLevel':'COMPLETE_DECRYPTED_GZIP_STREAM_AND_DUMP_FOOTER',
                  'eventsIncluded':True,
                  'recoveredPlaintextBytes':plaintext_bytes,
                  'recoveredPlaintextSha256':plaintext_hash.hexdigest()}
        write_new(args.output/'backup-review.json', (json.dumps(review, indent=2)+'\n').encode())
        confirmed = True
        print('Frozen target encrypted backup and complete recovery stream verified; plaintext not persisted')
    finally:
        for process in processes:
            if process.poll() is None:
                process.kill()
            process.wait()
        if not confirmed:
            write_new(args.output/'NOT_CONFIRMED', b'Partial backup must not be used for DDL.\n')

if __name__ == '__main__':
    try:
        main()
    except Exception:
        print('Backup not confirmed; no plaintext or credential diagnostics emitted')
        raise SystemExit(1)
