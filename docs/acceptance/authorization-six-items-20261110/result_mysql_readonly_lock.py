#!/usr/bin/env python3
"""SELECT-only InnoDB lock evidence on three retained commands from closed run D12.

Default prints the plan without connecting. --execute-readonly is root-operated.
No DML, DDL, HTTP, application startup, credential loading from files or permission changes.
The owning transactions are READ WRITE only because locking reads require it; their
only business statements are SELECT. Both connections always ROLLBACK and close.
This is SQL mechanism evidence, NOT an authenticated HTTP commit/result race.
"""
import argparse
from contextlib import ExitStack
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import select
import subprocess
import time
import uuid

HERE = Path(__file__).resolve().parent
DATABASE = 'tiny_web'
SERVER = 'dc67ad14-9914-11f0-8286-9863279b9310'
RUN = '20261110130107_eb92'
MYSQL = '/Users/bliu/software/mysql/3306/bin/mysql'
COMMANDS = (
    {'commandId': '12272d84-b248-46f9-b9a3-d03df8d7cf5f', 'actorId': '1481', 'verb': 'update', 'status': 'READY', 'receipt': False},
    {'commandId': 'c408f95c-49ae-4461-b275-a3afeb9e38cd', 'actorId': '1481', 'verb': 'delete', 'status': 'CONSUMED', 'receipt': True},
    {'commandId': 'b3f14c78-12d7-4750-b492-501296d27d92', 'actorId': '3307', 'verb': 'create', 'status': 'CONSUMED', 'receipt': True},
)
BOUNDARY = ('SELECT-only current locking reads on retained records; no HTTP, original credential, current PEP, '
            'business mutation, commit/expiry interleaving or browser refresh was exercised. '
            'A successful receipt proves database row-lock exclusion only; it does not prove the complete commit/result protocol.')
CONTROLS = frozenset(("SET SESSION TRANSACTION ISOLATION LEVEL REPEATABLE READ",
                      "SET SESSION innodb_lock_wait_timeout=1", "SET SESSION lock_wait_timeout=2",
                      "START TRANSACTION", "ROLLBACK"))


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def validate_select(sql):
    require(isinstance(sql, str) and sql.lstrip().upper().startswith('SELECT ') and ';' not in sql,
            'One code-owned SELECT statement required')
    stripped = re.sub(r"'(?:''|[^'])*'", "''", sql)
    stripped = re.sub(r'\bFOR\s+UPDATE(?:\s+NOWAIT)?\b', '', stripped, flags=re.I)
    require(not re.search(r'\b(INSERT|UPDATE|DELETE|REPLACE|CREATE|ALTER|DROP|TRUNCATE|CALL|GRANT|REVOKE|INTO|LOAD_FILE|SLEEP|BENCHMARK|GET_LOCK)\b', stripped, re.I),
            'Mutating or unrelated SQL is prohibited')


def target_key(command):
    require(command in COMMANDS, 'Only the three fixed retained commands')
    return "scope_key='PLATFORM' AND subject_id=" + command['actorId'] + " AND command_id='" + command['commandId'] + "'"


def uuid_value(value):
    require(isinstance(value, str) and str(uuid.UUID(value)) == value, 'Canonical server preparation ID required')
    return value


class MysqlSelectConnection:
    """Private CLI transport; stderr is parsed only to numeric server codes, never emitted."""
    def __init__(self, timeout=5):
        password = os.environ.get('DB_PASSWORD') or os.environ.get('E2E_DB_PASSWORD')
        require(password, 'DB_PASSWORD or E2E_DB_PASSWORD is required; no credential files are read')
        host = os.environ.get('DB_HOST') or os.environ.get('E2E_DB_HOST') or '127.0.0.1'
        port = os.environ.get('DB_PORT') or os.environ.get('E2E_DB_PORT') or '3306'
        user = os.environ.get('DB_USER') or os.environ.get('E2E_DB_USER') or 'root'
        require(host in ('127.0.0.1', 'localhost', '::1') and port.isdecimal() and 1 <= int(port) <= 65535, 'Explicit loopback transport required')
        require(os.environ.get('DB_NAME', DATABASE) == DATABASE and os.environ.get('DB_SERVER_UUID', SERVER) == SERVER, 'Configured target mismatch')
        self.timeout, self.closed, self.buffer = timeout, False, b''
        self.process = subprocess.Popen([MYSQL, '--no-defaults', '--protocol=TCP', '--batch', '--raw',
            '--skip-column-names', '--unbuffered', '--force', '--skip-reconnect', '--connect-timeout=3',
            '--host=' + host, '--port=' + port, '--user=' + user, '--database=' + DATABASE],
            env={**os.environ, 'MYSQL_PWD': password}, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE, bufsize=0)
        try:
            rows = self.select('SELECT JSON_OBJECT(\'database\',DATABASE(),\'serverUuid\',@@server_uuid,\'connectionId\',CONNECTION_ID())')
            target = json.loads(rows[0]) if len(rows) == 1 else {}
            require(target.get('database') == DATABASE and target.get('serverUuid') == SERVER, 'Actual database identity mismatch')
            self.connection_id = target['connectionId']
            for statement in ('SET SESSION TRANSACTION ISOLATION LEVEL REPEATABLE READ',
                              'SET SESSION innodb_lock_wait_timeout=1', 'SET SESSION lock_wait_timeout=2', 'START TRANSACTION'):
                self.control(statement)
        except BaseException:
            self.close()
            raise

    def _exchange(self, statement):
        require(not self.closed, 'Connection already closed')
        marker = '__result_readonly_' + uuid.uuid4().hex
        stderr = bytearray()
        rows = []
        self.process.stdin.write((statement + ";\nSELECT '" + marker + "';\n").encode())
        self.process.stdin.flush()
        deadline = time.monotonic() + self.timeout
        while True:
            while b'\n' in self.buffer:
                raw, self.buffer = self.buffer.split(b'\n', 1)
                line = raw.decode('utf-8').rstrip('\r')
                if line == marker:
                    # CLI writes an SQL error before executing the marker, so drain its separate pipe as well.
                    while select.select([self.process.stderr], [], [], 0)[0]:
                        chunk = os.read(self.process.stderr.fileno(), 65536)
                        if not chunk:
                            break
                        stderr.extend(chunk)
                    codes = [int(x) for x in re.findall(rb'ERROR\s+(\d+)\s*\(', bytes(stderr))]
                    if stderr and not codes:
                        raise RuntimeError('Database transport diagnostic withheld; no result claimed')
                    return rows, codes
                rows.append(line)
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise RuntimeError('Bounded database response timeout; no result claimed')
            ready, _, _ = select.select([self.process.stdout, self.process.stderr], [], [], remaining)
            for stream in ready:
                chunk = os.read(stream.fileno(), 65536)
                if not chunk:
                    raise RuntimeError('Database connection ended; private diagnostics withheld')
                if stream is self.process.stdout:
                    self.buffer += chunk
                else:
                    stderr.extend(chunk)

    def select(self, statement, expected_error=None):
        validate_select(statement)
        rows, errors = self._exchange(statement)
        if expected_error is not None:
            require(errors == [expected_error] and not rows, 'Expected exact NOWAIT lock conflict was not observed')
            return {'mysqlErrorCode': expected_error}
        require(not errors, 'Unexpected database error; private SQL/transport details withheld')
        return rows

    def control(self, statement):
        require(statement in CONTROLS, 'Only fixed transaction/session controls are allowed')
        rows, errors = self._exchange(statement)
        require(not errors and not rows, 'Transaction/session control failed')

    def close(self):
        if self.closed:
            return
        try:
            if self.process.poll() is None:
                try:
                    self.control('ROLLBACK')
                except (OSError, RuntimeError, ValueError):
                    pass  # Closing this connection also rolls back; never commit or retry business statements.
        finally:
            self.closed = True
            try:
                if self.process.poll() is None:
                    try:
                        self.process.stdin.close()
                    except OSError:
                        pass
                    try:
                        self.process.wait(timeout=2)
                    except subprocess.TimeoutExpired:
                        self.process.terminate()
                        try:
                            self.process.wait(timeout=2)
                        except subprocess.TimeoutExpired:
                            self.process.kill()
                            self.process.wait(timeout=2)
            finally:
                for stream in (self.process.stdin, self.process.stdout, self.process.stderr):
                    try:
                        stream.close()
                    except OSError:
                        pass

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()


def prepared_metadata(connection, command):
    # Read only target IDs from immutable JSON; business definitions/result bodies never leave the server.
    sql = ("SELECT JSON_OBJECT('id',id,'actorId',CAST(subject_id AS CHAR),'scopeType',scope_type,'scopeId',scope_id,"
           "'scopeKey',scope_key,'commandId',command_id,'verb',verb,'status',status,'revision',CAST(revision AS CHAR),"
           "'target',CASE verb WHEN 'create' THEN JSON_UNQUOTE(JSON_EXTRACT(input_document,'$.reservedId')) "
           "WHEN 'update' THEN JSON_UNQUOTE(JSON_EXTRACT(input_document,'$.id')) "
           "WHEN 'delete' THEN JSON_UNQUOTE(JSON_EXTRACT(input_document,'$.targets[0].id')) END,"
           "'fingerprint',SHA2(CAST(JSON_ARRAY(id,subject_id,scope_type,scope_id,scope_key,command_id,verb,input_hash,"
           "source_hash,release_epoch,expires_at,retain_until,status,revision,created_at,SHA2(CAST(input_document AS CHAR),256),"
           "SHA2(CAST(result_document AS CHAR),256)) AS CHAR),256)) FROM native_demo_usage_prepared_command WHERE " + target_key(command))
    records = connection.select(sql)
    require(len(records) == 1, 'Exact retained preparation missing or duplicated')
    row = json.loads(records[0])
    require(row['actorId'] == command['actorId'] and row['scopeType'] == 'PLATFORM' and row['scopeId'] is None
            and row['scopeKey'] == 'PLATFORM' and row['commandId'] == command['commandId']
            and row['verb'] == command['verb'] and row['status'] == command['status'] and row['target'] == '12',
            'Retained preparation identity/state differs from the closed run')
    uuid_value(row['id'])
    return row


def receipt_metadata(connection, command):
    predicate = target_key(command).replace('subject_id=', 'actor_id=')
    records = connection.select("SELECT JSON_OBJECT('commandId',command_id,'verb',verb,'actorId',CAST(actor_id AS CHAR),"
        "'ids',affected_ids,'fingerprint',SHA2(CAST(JSON_ARRAY(scope_key,actor_id,command_id,verb,input_hash,source_hash,"
        "result_revision,created_at,SHA2(CAST(affected_ids AS CHAR),256),SHA2(CAST(result_document AS CHAR),256)) AS CHAR),256)) "
        "FROM native_demo_usage_command_receipt WHERE " + predicate)
    require(len(records) == int(command['receipt']), 'Retained receipt presence differs from the closed run')
    if not records:
        return None
    row = json.loads(records[0])
    require(row['commandId'] == command['commandId'] and row['verb'] == command['verb']
            and row['actorId'] == command['actorId'] and row['ids'] == ['12'], 'Retained receipt identity differs')
    return row


def snapshot(connection):
    require(connection.select('SELECT COUNT(*) FROM demo_export_usage WHERE id=12') == ['0'], 'D12 must remain deleted')
    return [{'prepared': prepared_metadata(connection, command), 'receipt': receipt_metadata(connection, command)} for command in COMMANDS]


def prepared_lock(command, metadata, by_primary=False, nowait=False):
    where = "id='" + uuid_value(metadata['id']) + "'" if by_primary else target_key(command)
    # Native store WHERE/locking clauses; ID-only projection deliberately avoids returning historical definitions.
    return 'SELECT id FROM native_demo_usage_prepared_command WHERE ' + where + ' FOR UPDATE' + (' NOWAIT' if nowait else '')


def prove_pair(holder, contender, command, metadata, other, other_metadata, by_primary):
    try:
        holder.select(prepared_lock(command, metadata, by_primary=by_primary))
        conflict = contender.select(prepared_lock(command, metadata, by_primary=not by_primary, nowait=True), expected_error=3572)
        distinct = contender.select(prepared_lock(other, other_metadata, by_primary=not by_primary, nowait=True))
        require(distinct == [other_metadata['id']], 'Unrelated retained command did not lock independently')
        contender.control('ROLLBACK')
        holder.control('ROLLBACK')
        contender.control('START TRANSACTION')
        released = contender.select(prepared_lock(command, metadata, by_primary=not by_primary, nowait=True))
        require(released == [metadata['id']], 'The exact record was not readable after holder rollback')
        return {'commandId': command['commandId'], 'holderLookup': 'primary-id' if by_primary else 'owner-command-unique-key',
                'contenderLookup': 'owner-command-unique-key' if by_primary else 'primary-id', **conflict,
                'unrelatedCommandId': other['commandId'], 'unrelatedCommandLocksImmediately': True, 'availableAfterRollback': True}
    finally:
        holder.control('ROLLBACK')
        contender.control('ROLLBACK')


def verify_journal():
    journal = json.loads((HERE / 'restricted-lifecycle-journal.json').read_text())
    final = json.loads((HERE / 'restricted-db-final.json').read_text())
    require(journal['run'] == RUN and journal['userId'] == '3307' and journal['dataId'] == '12'
            and journal['roles'] == {'R': '4203', 'R2': '4204'} and journal.get('httpCleanupComplete')
            and journal['createReceipt']['commandId'] == COMMANDS[2]['commandId']
            and journal['deleteReceipt']['commandId'] == COMMANDS[1]['commandId']
            and final['run'] == RUN and final['clean'] is True, 'Exact completed run and independent clean receipt required')
    require(journal['preparedCommands'][COMMANDS[0]['commandId']]['input']['id'] == '12', 'Unsubmitted update is not D12')
    return hashlib.sha256((HERE / 'restricted-lifecycle-journal.json').read_bytes()).hexdigest()


def run_proof(connection_factory=MysqlSelectConnection):
    journal_hash = verify_journal()
    proofs = []
    with ExitStack() as stack:
        holder = stack.enter_context(connection_factory())
        contender = stack.enter_context(connection_factory())
        require(holder.connection_id != contender.connection_id, 'Independent database connections required')
        before = snapshot(holder)
        holder.control('ROLLBACK')
        contender.control('ROLLBACK')
        for index, command in enumerate(COMMANDS):
            other_index = (index + 1) % len(COMMANDS)
            for by_primary in (True, False):
                holder.control('START TRANSACTION')
                contender.control('START TRANSACTION')
                proofs.append(prove_pair(holder, contender, command, before[index]['prepared'],
                                         COMMANDS[other_index], before[other_index]['prepared'], by_primary))
    # A new connection proves persisted state after both lock holders have closed.
    with connection_factory() as verifier:
        after = snapshot(verifier)
    require(before == after, 'Retained preparations/receipts changed; do not claim read-only evidence')
    return {'passed': True, 'capturedAt': dt.datetime.now(dt.timezone.utc).isoformat(), 'run': RUN,
            'database': DATABASE, 'serverUuid': SERVER, 'mode': 'SELECT_ONLY_WITH_ROLLBACK',
            'scope': 'Three retained preparation rows, their existing receipts and D12 absence',
            'journalSha256': journal_hash, 'scriptSha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
            'preparedRows': 3, 'existingReceiptRows': 2, 'beforeAfterIdentical': True, 'snapshot': before,
            'lockProofs': proofs, 'boundary': BOUNDARY}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--execute-readonly', action='store_true')
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    if not args.execute_readonly:
        print(json.dumps({'connects': False, 'commands': COMMANDS, 'database': DATABASE, 'serverUuid': SERVER, 'boundary': BOUNDARY}, indent=2))
        return 0
    output = args.output or HERE / ('result-mysql-readonly-lock-' + dt.datetime.now(dt.timezone.utc).strftime('%Y%m%dT%H%M%SZ') + '-' + uuid.uuid4().hex[:8] + '.json')
    require(output.parent.resolve() == HERE and not output.exists() and not output.is_symlink(), 'Fresh receipt in this acceptance directory required')
    try:
        result = run_proof()
    except Exception as error:
        # Do not serialize transport/SQL exception text or credentials.
        print(json.dumps({'passed': False, 'errorType': type(error).__name__, 'message': 'Verification failed; no success receipt emitted', 'boundary': BOUNDARY}))
        return 1
    with output.open('x') as stream:
        stream.write(json.dumps(result, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'passed': True, 'receipt': str(output), 'beforeAfterIdentical': True, 'boundary': BOUNDARY}))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
