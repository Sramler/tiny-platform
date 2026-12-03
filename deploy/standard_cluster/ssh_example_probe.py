"""Owned SSH fixture: scoped Secret/network policies, cross-node server, no public listener."""
import io
import json
import subprocess
import tarfile
import tempfile
from pathlib import Path


def verify(cluster, client_pod, command, image):
    k = cluster.k
    name = cluster.NAME + '-ssh'
    made_secret = made_pod = False
    policies = []
    with tempfile.TemporaryDirectory(prefix='tiny-ssh-example-') as directory:
        root = Path(directory)
        for key in ['client', 'host']:
            subprocess.run(['ssh-keygen', '-q', '-t', 'rsa', '-b', '3072', '-m', 'PEM', '-N', '', '-f', str(root / key)], check=True)
        fingerprint = subprocess.check_output(['ssh-keygen', '-l', '-E', 'sha256', '-f', str(root / 'host.pub')]).decode().split()[1]
        try:
            settings = {'EXAMPLE_DB_NAME': cluster.DATABASE, 'EXAMPLE_DB_HOST': 'mysql',
                        'EXAMPLE_DB_USER': cluster.USER, 'EXAMPLE_DB_PASSWORD': cluster.PASSWORD, 'EXAMPLE_EXPORT_ROOT': '/exports'}
            secret = {'apiVersion':'v1','kind':'Secret','metadata':{'name':name},'stringData':{
                'host_key': (root / 'host').read_text(), 'authorized_keys': (root / 'client.pub').read_text(), 'config.json':json.dumps(settings)}}
            k('create','-f','-',data=json.dumps(secret).encode())
            made_secret = True
            k('label','pod',client_pod,'tiny-ssh-client='+cluster.RUN)
            for role in ['client','server']:
                policy_name = name + '-' + role
                match = {'tiny-ssh-'+role:cluster.RUN}
                policy = {'apiVersion':'networking.k8s.io/v1','kind':'NetworkPolicy','metadata':{'name':policy_name},
                          'spec':{'podSelector':{'matchLabels':match},'policyTypes':['Egress' if role=='client' else 'Ingress']}}
                if role=='client':
                    policy['spec']['egress']=[{'to':[{'podSelector':{'matchLabels':{'tiny-ssh-server':cluster.RUN}}}], 'ports':[{'protocol':'TCP','port':2222}]}]
                else:
                    policy['spec']['ingress']=[{'from':[{'podSelector':{'matchLabels':{'tiny-ssh-client':cluster.RUN}}}], 'ports':[{'protocol':'TCP','port':2222}]}]
                k('create','-f','-',data=json.dumps(policy).encode())
                policies.append(policy_name)
            pod={'apiVersion':'v1','kind':'Pod','metadata':{'name':name,'labels':{'access':'mysql','tiny-ssh-server':cluster.RUN}},
                 'spec':{'nodeName':'tiny-worker-01','restartPolicy':'Never','activeDeadlineSeconds':300,
                         'automountServiceAccountToken':False,
                         'securityContext':{'runAsNonRoot':True,'runAsUser':10001,'runAsGroup':10001,'fsGroup':10001,'seccompProfile':{'type':'RuntimeDefault'}},
                         'containers':[{'name':'ssh','image':image,'imagePullPolicy':'Never',
                            'securityContext':{'allowPrivilegeEscalation':False,'readOnlyRootFilesystem':True,'capabilities':{'drop':['ALL']}},
                            'resources':{'limits':{'cpu':'1','memory':'256Mi'}},
                            'readinessProbe':{'exec':{'command':['test','-s','/tmp/sshd.pid']},'periodSeconds':1},
                            'volumeMounts':[{'name':'secret','mountPath':'/run/export','readOnly':True},{'name':'tmp','mountPath':'/tmp'},{'name':'auth','mountPath':'/home'},{'name':'data','mountPath':'/exports'}]}],
                         'volumes':[{'name':'secret','secret':{'secretName':name,'defaultMode':288}},{'name':'tmp','emptyDir':{}},{'name':'auth','emptyDir':{}},{'name':'data','emptyDir':{}}]}}
            k('create','-f','-',data=json.dumps(pod).encode())
            made_pod = True
            try:
                k('wait','--for=condition=Ready','pod/'+name,'--timeout=60s',timeout=65)
            except Exception:
                print(k('logs',name).decode()[-1500:], flush=True)
                raise
            address=k('get','pod',name,'-o','jsonpath={.status.podIP}').decode()
            archive=io.BytesIO()
            with tarfile.open(fileobj=archive,mode='w') as tar:
                content=(root/'client').read_bytes()
                entry=tarfile.TarInfo('ssh-client.pem'); entry.size=len(content); entry.mode=0o600
                tar.addfile(entry,io.BytesIO(content))
            k('exec','-i',client_pod,'--','tar','xf','-','-C','/tmp/example',data=archive.getvalue())
            probe=command[:-1]+['com.tiny.platform.examples.mysql.ExampleSshProbe']
            try:
                print(k(*probe,'submit',address,fingerprint,timeout=60).decode(),flush=True)
            except Exception:
                print(k('logs',name).decode()[-3000:],flush=True)
                raise
            print(k(*probe,'verify',address,fingerprint,timeout=90).decode(),flush=True)
            state=json.loads(k('exec',name,'--','cat','/exports/jobs/ssh_job_201_1.json'))
            assert state['launchCount']==1 and state['observation']['phase']=='SUCCESS'
            print('PASS cross-node real SSH, one persistent launch; not platform chain E2E',flush=True)
        finally:
            errors=[]
            actions=[]
            if made_pod: actions.append(lambda:k('delete','pod',name,'--ignore-not-found','--wait=true','--timeout=40s'))
            for policy in policies: actions.append(lambda p=policy:k('delete','networkpolicy',p,'--ignore-not-found'))
            if made_secret: actions.append(lambda:k('delete','secret',name,'--ignore-not-found'))
            for action in actions:
                try: action()
                except Exception as error: errors.append(str(error))
            if errors: raise RuntimeError('SSH fixture cleanup: '+'; '.join(errors))
