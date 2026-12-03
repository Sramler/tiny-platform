#!/usr/bin/env python3
"""Explicit persistent LOCAL acceptance resources; never touches tiny_web or enables app handlers.

Refuses to overwrite existing resources. Partial failures retain the owned database/Secrets for
inspection; migration credentials and Pod are always removed. No automatic destructive rollback.
"""
import argparse
import base64
import importlib.util
import json
from pathlib import Path
import secrets
import subprocess
import tempfile

spec = importlib.util.spec_from_file_location('example_probe', Path(__file__).with_name('verify-mysql-example.py'))
probe = importlib.util.module_from_spec(spec)
spec.loader.exec_module(probe)
c = probe.cluster
NAME = 'mysql-business-example'
DB = 'tiny_scheduling_example'
USER = 'tiny_example_runtime'
RESUME = False


def create(value):
    if RESUME and value['kind'] == 'Secret' and value['metadata']['name'] in [NAME, NAME+'-ssh']:
        stored = json.loads(c.k('get','secret',value['metadata']['name'],'-o','json'))['data']
        if value['metadata']['name'] == NAME:
            if base64.b64decode(stored['TINY_SCHEDULING_MYSQL_EXAMPLE_USERNAME']).decode() != USER or DB not in base64.b64decode(stored['TINY_SCHEDULING_MYSQL_EXAMPLE_JDBC_URL']).decode():
                raise RuntimeError('Existing application Secret identity mismatch')
        else:
            config = json.loads(base64.b64decode(stored['config.json']))
            if config['EXAMPLE_DB_NAME'] != DB or config['EXAMPLE_DB_USER'] != USER:
                raise RuntimeError('Existing runner Secret identity mismatch')
        return
    c.k('create', '-f', '-', data=json.dumps(value).encode())


def main():
    global RESUME
    parser = argparse.ArgumentParser()
    parser.add_argument('--apply', action='store_true', required=True)
    parser.add_argument('--resume-database', action='store_true', help='Resume own database/Secrets after migration failure; never overwrite keys')
    options = parser.parse_args()
    RESUME = options.resume_database
    # The app is already egress-isolated. Added policies are an allow-union, not replacements.
    # Fail before any mutation if the known DNS/MySQL baseline is missing or changed.
    policies = {p['metadata']['name']: p['spec'] for p in json.loads(c.k('get','networkpolicy','-o','json'))['items']}
    deny = policies.get('default-deny', {})
    if deny.get('podSelector') != {} or 'Egress' not in deny.get('policyTypes', []):
        raise RuntimeError('Existing namespace egress isolation required')
    dns = policies.get('allow-dns', {})
    mysql = policies.get('mysql-client-egress', {})
    if dns.get('podSelector') != {} or not dns.get('egress') or mysql.get('podSelector') != {'matchLabels': {'access':'mysql'}} or not mysql.get('egress'):
        raise RuntimeError('Existing DNS/MySQL allow baseline required')
    labels = json.loads(c.k('get','deployment','tiny-platform','-o','json'))['spec']['template']['metadata']['labels']
    if labels.get('access') != 'mysql' or labels.get('app') != 'tiny-platform':
        raise RuntimeError('Application must retain existing MySQL policy selector')
    for kind, name in [('secret', NAME), ('secret', NAME+'-ssh'), ('deployment', NAME+'-ssh'), ('pvc', NAME+'-data')]:
        if RESUME and kind == 'secret':
            if not c.k('get',kind,name,'--ignore-not-found','-o','name').strip(): raise RuntimeError('Resume requires both existing Secrets')
            continue
        if c.k('get', kind, name, '--ignore-not-found', '-o', 'name').strip():
            raise RuntimeError('Refusing existing resource: '+kind+'/'+name)
    if bool(c.sql("SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='"+DB+"';").strip()) != RESUME:
        raise RuntimeError('Refusing existing example database')
    if bool(c.sql("SELECT User FROM mysql.user WHERE User='"+USER+"';").strip()) != RESUME:
        raise RuntimeError('Refusing existing runtime account')
    if c.k('get','pv',NAME+'-data','--ignore-not-found','-o','name').strip():
        raise RuntimeError('Refusing existing example PV')
    password = secrets.token_hex(32)
    migrator = 'exddl_'+secrets.token_hex(6)
    migration_password = secrets.token_hex(32)
    migration_pod = NAME+'-migrate'
    migration_user = migration_secret = migration_created = False
    try:
        if not RESUME:
            c.sql('CREATE DATABASE `'+DB+'` CHARACTER SET utf8mb4;')
            c.sql("CREATE USER '"+USER+"'@'%' IDENTIFIED BY '"+password+"'; GRANT SELECT,INSERT,UPDATE,DELETE ON `"+DB+"`.* TO '"+USER+"'@'%';")
        with tempfile.TemporaryDirectory(prefix='tiny-example-keys-') as directory:
            path = Path(directory)
            for key in ['host','client']:
                subprocess.run(['ssh-keygen','-q','-t','rsa','-b','3072','-m','PEM','-N','','-f',str(path/key)],check=True)
            fingerprint = subprocess.check_output(['ssh-keygen','-l','-E','sha256','-f',str(path/'host.pub')]).decode().split()[1]
            create({'apiVersion':'v1','kind':'Secret','metadata':{'name':NAME},'stringData':{
                'TINY_SCHEDULING_MYSQL_EXAMPLE_JDBC_URL':'jdbc:mysql://mysql:3306/'+DB+'?useSSL=false&allowPublicKeyRetrieval=true',
                'TINY_SCHEDULING_MYSQL_EXAMPLE_USERNAME':USER,'TINY_SCHEDULING_MYSQL_EXAMPLE_PASSWORD':password,
                'TINY_SCHEDULING_MYSQL_EXAMPLE_SERVICE_SECRET':secrets.token_hex(32),
                'TINY_SCHEDULING_MYSQL_EXAMPLE_DELIVERY_SECRET':secrets.token_hex(32),
                'TINY_SCHEDULING_MYSQL_EXAMPLE_CALLBACK_KEY':base64.b64encode(secrets.token_bytes(32)).decode(),
                'TINY_SCHEDULING_MYSQL_EXAMPLE_SSH_FINGERPRINT':fingerprint,
                'ssh-client.pem':(path/'client').read_text()}})
            create({'apiVersion':'v1','kind':'Secret','metadata':{'name':NAME+'-ssh'},'stringData':{
                'host_key':(path/'host').read_text(),'authorized_keys':(path/'client.pub').read_text(),
                'config.json':json.dumps({'EXAMPLE_DB_NAME':DB,'EXAMPLE_DB_HOST':'mysql','EXAMPLE_DB_USER':USER,
                                         'EXAMPLE_DB_PASSWORD':password,'EXAMPLE_EXPORT_ROOT':'/exports'})}})
        c.sql("CREATE USER '"+migrator+"'@'%' IDENTIFIED BY '"+migration_password+"'; GRANT ALL ON `"+DB+"`.* TO '"+migrator+"'@'%';")
        migration_user = True
        create({'apiVersion':'v1','kind':'Secret','metadata':{'name':migration_pod},'stringData':{
            'PROBE_URL':'jdbc:mysql://mysql:3306/'+DB+'?useSSL=false&allowPublicKeyRetrieval=true',
            'PROBE_USER':migrator,'PROBE_PASSWORD':migration_password}})
        migration_secret = True
        image=c.k('get','deployment','tiny-platform','-o','jsonpath={.spec.template.spec.containers[?(@.name=="app")].image}').decode()
        security={'runAsNonRoot':True,'runAsUser':10001,'runAsGroup':10001,'fsGroup':10001,'seccompProfile':{'type':'RuntimeDefault'}}
        container_security={'allowPrivilegeEscalation':False,'readOnlyRootFilesystem':True,'capabilities':{'drop':['ALL']}}
        create({'apiVersion':'v1','kind':'Pod','metadata':{'name':migration_pod,'labels':{'access':'mysql'}},'spec':{
            'nodeName':'tiny-aio','restartPolicy':'Never','activeDeadlineSeconds':300,'automountServiceAccountToken':False,'securityContext':security,
            'containers':[{'name':'migration','image':image,'imagePullPolicy':'Never','command':['sleep','300'],
                'envFrom':[{'secretRef':{'name':migration_pod}}],'securityContext':container_security,
                'resources':{'limits':{'memory':'512Mi','cpu':'1'}},'volumeMounts':[{'name':'tmp','mountPath':'/tmp'}]}],
            'volumes':[{'name':'tmp','emptyDir':{}}]}})
        migration_created = True
        c.k('wait','--for=condition=Ready','pod/'+migration_pod,'--timeout=60s',timeout=65)
        c.k('exec','-i',migration_pod,'--','tar','xzf','-','-C','/tmp',data=probe.payload(),timeout=120)
        for _ in range(2):
            result=c.k('exec',migration_pod,'--','java','-Xmx320m','-cp','/tmp/example/classes:/tmp/example/lib/*',
                       'com.tiny.platform.examples.mysql.ExampleDatabaseProbe','migrate',timeout=60)
            if b'PASS migration' not in result: raise RuntimeError('Migration not confirmed')
        print('PASS dedicated persistent example database: fresh/repeat SpringLiquibase; runtime DML-only',flush=True)
        subprocess.run(['container','exec','tiny-worker-01','sh','-ec',
                        'test ! -e /srv/tiny-mysql-example && mkdir -m 0700 /srv/tiny-mysql-example && chown 10001:10001 /srv/tiny-mysql-example'],check=True)
        create({'apiVersion':'v1','kind':'PersistentVolume','metadata':{'name':NAME+'-data'},'spec':{
            'capacity':{'storage':'1Gi'},'accessModes':['ReadWriteOnce'],'persistentVolumeReclaimPolicy':'Retain','storageClassName':'',
            'local':{'path':'/srv/tiny-mysql-example'},'claimRef':{'namespace':'tiny-platform','name':NAME+'-data'},
            'nodeAffinity':{'required':{'nodeSelectorTerms':[{'matchExpressions':[{'key':'kubernetes.io/hostname','operator':'In','values':['tiny-worker-01']}]}]}}}})
        create({'apiVersion':'v1','kind':'PersistentVolumeClaim','metadata':{'name':NAME+'-data'},'spec':{
            'accessModes':['ReadWriteOnce'],'storageClassName':'','volumeName':NAME+'-data','resources':{'requests':{'storage':'1Gi'}}}})
        create({'apiVersion':'apps/v1','kind':'Deployment','metadata':{'name':NAME+'-ssh'},'spec':{
            'replicas':1,'strategy':{'type':'Recreate'},'selector':{'matchLabels':{'app':NAME+'-ssh'}},
            'template':{'metadata':{'labels':{'app':NAME+'-ssh','access':'mysql'}},'spec':{
                'nodeSelector':{'kubernetes.io/hostname':'tiny-worker-01'},'automountServiceAccountToken':False,'securityContext':security,
                'containers':[{'name':'ssh','image':'tiny-mysql-ssh:local-20260921-e3-7','imagePullPolicy':'Never','securityContext':container_security,
                    'resources':{'requests':{'cpu':'50m','memory':'64Mi'},'limits':{'cpu':'1','memory':'256Mi'}},
                    'readinessProbe':{'exec':{'command':['test','-s','/tmp/sshd.pid']},'periodSeconds':5},
                    'volumeMounts':[{'name':'secret','mountPath':'/run/export','readOnly':True},{'name':'tmp','mountPath':'/tmp'},
                                    {'name':'home','mountPath':'/home'},{'name':'data','mountPath':'/exports'}]}],
                'volumes':[{'name':'secret','secret':{'secretName':NAME+'-ssh','defaultMode':288}},{'name':'tmp','emptyDir':{}},
                           {'name':'home','emptyDir':{}},{'name':'data','persistentVolumeClaim':{'claimName':NAME+'-data'}}]}}}})
        create({'apiVersion':'v1','kind':'Service','metadata':{'name':NAME+'-ssh'},'spec':{
            'selector':{'app':NAME+'-ssh'},'ports':[{'port':2222,'targetPort':2222}]}})
        for role in ['app','ssh']:
            policy={'apiVersion':'networking.k8s.io/v1','kind':'NetworkPolicy','metadata':{'name':NAME+'-'+role},'spec':{
                'podSelector':{'matchLabels':{'app':'tiny-platform' if role=='app' else NAME+'-ssh'}},'policyTypes':['Egress' if role=='app' else 'Ingress']}}
            policy['spec']['egress' if role=='app' else 'ingress']=[{
                'to' if role=='app' else 'from':[{'podSelector':{'matchLabels':{'app':NAME+'-ssh' if role=='app' else 'tiny-platform'}}}],
                'ports':[{'protocol':'TCP','port':2222}]}]
            create(policy)
        c.k('rollout','status','deployment/'+NAME+'-ssh','--timeout=120s',timeout=125)
        print('PASS persistent SSH runner Ready; app not patched; no fixtures seeded',flush=True)
    finally:
        if migration_created: c.k('delete','pod',migration_pod,'--ignore-not-found','--wait=true','--timeout=40s')
        if migration_secret: c.k('delete','secret',migration_pod,'--ignore-not-found')
        if migration_user: c.sql("DROP USER IF EXISTS '"+migrator+"'@'%';")


if __name__ == '__main__':
    main()
