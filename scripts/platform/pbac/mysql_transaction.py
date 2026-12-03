"""One explicit mysql CLI connection for lock/compare/write/receipt/commit.

No credentials in arguments or output. SQL errors and stderr stay private. The caller
must rollback/close on every error; all table/column names are code-owned.
"""
import os
import re
import select
import subprocess
import time
import uuid


def literal(value):
    if value is None:
        return 'NULL'
    if type(value) is bool:
        return '1' if value else '0'
    if type(value) is int:
        return str(value)
    if not isinstance(value, str):
        raise ValueError('Unsupported SQL value')
    return "CONVERT(X'%s' USING utf8mb4)" % value.encode().hex()


class MysqlTransaction:
    def __init__(self, database, timeout=30):
        if not re.fullmatch('[a-z][a-z0-9_]{0,63}', database):
            raise ValueError('Explicit canonical database required')
        if not os.environ.get('DB_PASSWORD'):
            raise ValueError('DB_PASSWORD required')
        self.database = database
        self.timeout = timeout
        self.closed = False
        self.process = subprocess.Popen([
            'mysql', '--protocol=TCP', '--batch', '--raw', '--skip-column-names', '--unbuffered',
            '--host=' + os.environ.get('DB_HOST', '127.0.0.1'),
            '--port=' + os.environ.get('DB_PORT', '3306'),
            '--user=' + os.environ.get('DB_USER', 'root'), '--database=' + database,
        ], env={**os.environ, 'MYSQL_PWD': os.environ['DB_PASSWORD']},
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, bufsize=0)
        self.buffer = b''
        self.query("SET SESSION time_zone='+00:00'; SET SESSION TRANSACTION ISOLATION LEVEL REPEATABLE READ; SET SESSION innodb_lock_wait_timeout=5; START TRANSACTION")

    def query(self, sql):
        if self.closed:
            raise RuntimeError('Closed conversion transaction')
        marker = '__pbac_response_' + uuid.uuid4().hex + '__'
        try:
            self.process.stdin.write((sql.rstrip(';') + ";\nSELECT '" + marker + "';\n").encode())
            self.process.stdin.flush()
            deadline = time.monotonic() + self.timeout
            rows = []
            while True:
                while b'\n' in self.buffer:
                    raw, self.buffer = self.buffer.split(b'\n', 1)
                    line = raw.decode().rstrip('\r')
                    if line == marker:
                        return rows
                    rows.append(line)
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise RuntimeError('Conversion database response timed out')
                readable, _, _ = select.select([self.process.stdout], [], [], remaining)
                if not readable:
                    continue
                chunk = os.read(self.process.stdout.fileno(), 65536)
                if not chunk:
                    raise RuntimeError('Conversion database operation failed; private SQL details suppressed')
                self.buffer += chunk
        except (OSError, UnicodeError):
            raise RuntimeError('Conversion database communication failed; private details suppressed') from None

    def commit(self):
        self.query('COMMIT')
        self.close()

    def close(self):
        if not self.closed:
            if self.process.poll() is None:
                try:
                    self.query('ROLLBACK')
                except RuntimeError:
                    pass
            self.closed = True
            if self.process.poll() is None:
                self.process.stdin.close()
                try:
                    self.process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    self.process.kill()
                    self.process.wait()
            self.process.stdout.close()
            self.process.stderr.close()

    def __enter__(self):
        return self

    def __exit__(self, kind, value, trace):
        self.close()
