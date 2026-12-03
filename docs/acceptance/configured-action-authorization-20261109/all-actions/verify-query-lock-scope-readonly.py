#!/usr/bin/env python3
"""Observe real authenticated GETs and MySQL locks; never change business/authz rows.

The application retains normal login and decision audit records. Sampling can prove
what was observed, not the absence of a lock between samples. The isolated MySQL
race tests provide the separate blocking/interleaving proof.
"""
import concurrent.futures
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import threading
import time

ROOT = Path(__file__).resolve().parents[4]
MODULE = ROOT / 'docs/acceptance/authorization-product-review-20261105/http_session.py'
spec = importlib.util.spec_from_file_location('normal_http_session', MODULE)
http = importlib.util.module_from_spec(spec)
spec.loader.exec_module(http)


def select(statement):
    env = dict(os.environ)
    password = env.get('DB_PASSWORD') or env.get('E2E_DB_PASSWORD')
    if not password:
        raise RuntimeError('DB_PASSWORD is required; no credential is written to evidence')
    env['MYSQL_PWD'] = password
    args = ['mysql', '--batch', '--raw', '--skip-column-names', '--protocol=TCP',
            '--host=' + env.get('DB_HOST', '127.0.0.1'), '--port=' + env.get('DB_PORT', '3306'),
            '--user=' + env.get('DB_USER', 'root'), 'tiny_web']
    result = subprocess.run(args, input='SET SESSION TRANSACTION READ ONLY; START TRANSACTION; ' + statement + '; ROLLBACK;',
                            text=True, capture_output=True, env=env, timeout=10)
    if result.returncode:
        raise RuntimeError('Read-only MySQL observation failed; inspect local database access')
    return [line.split('\t') for line in result.stdout.splitlines() if line]


def main():
    if os.environ.get('RUN_QUERY_LOCK_READ_ONLY_ACCEPTANCE') != '1':
        raise RuntimeError('Set RUN_QUERY_LOCK_READ_ONLY_ACCEPTANCE=1 for actual local GET acceptance')
    if os.environ.get('DB_NAME', 'tiny_web') != 'tiny_web':
        raise RuntimeError('Only the explicitly bound existing tiny_web deployment is supported')
    target = select('SELECT DATABASE(),@@server_uuid')[0]
    if not os.environ.get('DB_SERVER_UUID') or target != ['tiny_web', os.environ['DB_SERVER_UUID']]:
        raise RuntimeError('Database/server binding mismatch')
    password = os.environ.get('ACCEPTANCE_ADMIN_PASSWORD')
    if not password:
        raise RuntimeError('ACCEPTANCE_ADMIN_PASSWORD must be supplied in memory')
    paths = ['/platform/audit/authentication?page=0&size=1',
             '/platform/audit/authorization?page=0&size=1',
             '/console/rules?page=0&size=1', '/console/records?page=0&size=1', '/console/blacklist?page=0&size=1']
    sessions = [http.Session('platform_admin', password) for _ in paths]
    for session in sessions:
        actor = session.actor
        if str(actor.get('userId', actor.get('id'))) != '1481' or actor.get('activeScopeType') != 'PLATFORM':
            raise RuntimeError('Current normal session is not the approved platform administrator')
    password = None
    baseline = select("SELECT 'tenant',COUNT(*) FROM tenant UNION ALL SELECT 'rule',COUNT(*) FROM sys_idempotent_rule"
                      " UNION ALL SELECT 'token',COUNT(*) FROM sys_idempotent_token UNION ALL SELECT 'blacklist',COUNT(*) FROM sys_idempotent_blacklist")
    ready = threading.Barrier(len(paths) + 1)
    done = threading.Event()
    observed = set()
    sampling = {'samples': 0, 'errors': []}

    def get_page(session, path):
        ready.wait(timeout=15)
        results = []
        for _ in range(4):
            started = time.monotonic()
            status, body = session.call(path)
            results.append({'status': status, 'durationMs': round((time.monotonic() - started) * 1000),
                            'totalElements': body.get('totalElements') if isinstance(body, dict) else None})
        return {'path': path, 'requests': results}

    def sample():
        while not done.is_set():
            try:
                rows = select("SELECT OBJECT_NAME,COALESCE(INDEX_NAME,''),LOCK_TYPE,LOCK_MODE,LOCK_STATUS,CASE WHEN OBJECT_NAME='sys_idempotent_token' AND COALESCE(LOCK_DATA,'')<>'supremum pseudo-record' THEN SHA2(COALESCE(LOCK_DATA,''),256) ELSE COALESCE(LOCK_DATA,'') END"
                              " FROM performance_schema.data_locks WHERE OBJECT_SCHEMA='tiny_web'"
                              " AND OBJECT_NAME IN ('tenant','sys_idempotent_rule','sys_idempotent_token','sys_idempotent_blacklist')")
                sampling['samples'] += 1
                observed.update(tuple(row) for row in rows)
            except RuntimeError as error:
                sampling['errors'].append(str(error))
                return

    with concurrent.futures.ThreadPoolExecutor(max_workers=len(paths) + 1) as pool:
        jobs = [pool.submit(get_page, session, path) for session, path in zip(sessions, paths)]
        observer = pool.submit(sample)
        ready.wait(timeout=15)
        try:
            results = [job.result(timeout=60) for job in jobs]
        finally:
            done.set()
        observer.result(timeout=15)
    evidence = {'database': target, 'capturedAt': time.strftime('%Y-%m-%dT%H:%M:%S%z'),
                'baselineCounts': baseline, 'requests': results, 'lockSampling': sampling,
                'observedLocks': [list(row) for row in sorted(observed)],
                'allGetRequestsReturned200': all(item['status'] == 200 for result in results for item in result['requests']),
                'limitations': ['Sampling is not a proof that no unobserved lock occurred.',
                                'No mutation, revocation or lifecycle transition is performed here.',
                                'Normal authentication and authorization audit records are retained.']}
    destination = Path(os.environ.get('QUERY_LOCK_EVIDENCE_PATH', str(Path(__file__).with_name('query-lock-readonly-live.json'))))
    destination.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + '\n')
    print(json.dumps({'evidence': str(destination), 'allGetRequestsReturned200': evidence['allGetRequestsReturned200'],
                      'samples': sampling['samples'], 'observedLockRows': len(observed)}, ensure_ascii=False))
    if not evidence['allGetRequestsReturned200'] or sampling['errors']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
