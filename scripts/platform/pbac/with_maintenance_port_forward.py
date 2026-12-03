#!/usr/bin/env python3
"""Owned loopback transport lifecycle for an explicit reviewed maintenance command."""
import argparse,json,subprocess,socket,time,os,importlib.util,re
from pathlib import Path
from urllib.parse import urlsplit
from ddl_maintenance_authority import private
ROOT=Path(__file__).resolve().parents[3]
def main():
 p=argparse.ArgumentParser();p.add_argument('--binding',type=Path,required=True);p.add_argument('--transport',type=Path,required=True);p.add_argument('--port',type=int,default=13306);p.add_argument('command',nargs=argparse.REMAINDER);a=p.parse_args();command=a.command[1:]if a.command[:1]==['--']else a.command
 if not command or not 1024<=a.port<=65535:raise ValueError('Explicit command/loopback port required')
 binding=json.loads(private(a.binding));transport=json.loads(private(a.transport));
 if set(transport)!={'jdbcUrl','username','password','storedTimeZone'}:raise ValueError('Exact reviewed transport fields required')
 if not transport.get('jdbcUrl','').startswith('jdbc:mysql://'):raise ValueError('Exact native JDBC transport required')
 uri=urlsplit(transport['jdbcUrl'][5:])
 if binding['database']!='tiny_web'or uri.hostname!='127.0.0.1'or uri.port!=a.port or uri.path!='/tiny_web':raise ValueError('Exact reviewed loopback tiny_web transport required')
 with socket.socket()as probe:
  probe.bind(('127.0.0.1',a.port))
 spec=importlib.util.spec_from_file_location('maintenance_pf_cluster',ROOT/'deploy/standard_cluster/verify-pbac-components.py');cluster=importlib.util.module_from_spec(spec);spec.loader.exec_module(cluster)
 process=subprocess.Popen(cluster.KUBE+['port-forward','--address','127.0.0.1','pod/mysql-0',str(a.port)+':3306'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
 try:
  ready=False
  for _ in range(100):
   if process.poll()is not None:raise ValueError('Owned port-forward exited')
   try:
    with socket.create_connection(('127.0.0.1',a.port),timeout=.2):ready=True;break
   except OSError:time.sleep(.1)
  if not ready:raise ValueError('Owned loopback readiness timeout')
  env=os.environ.copy();env['MYSQL_PWD']=transport['password'];result=subprocess.run(['mysql','--protocol=TCP','-h','127.0.0.1','-P',str(a.port),'-u',transport['username'],'--batch','--skip-column-names','-e','SELECT DATABASE(),@@server_uuid;', 'tiny_web'],env=env,capture_output=True,timeout=30)
  if result.returncode or result.stdout.decode().strip()!='tiny_web\t'+binding['serverUuid']:
   code=re.search(rb'ERROR ([0-9]+)',result.stderr)
   print(json.dumps({'identityProof':'REJECTED','mysqlErrorCode':int(code.group(1))if code else None,'queryReturned':result.returncode==0}))
   raise ValueError('Actual loopback database/server differs')
  # Each invoked tool independently validates ticket/operator/writer/session fence.
  command_env={**os.environ,'DB_HOST':'127.0.0.1','DB_PORT':str(a.port),
               'DB_USER':transport['username'],'DB_PASSWORD':transport['password'],
               'MYSQL_PWD':transport['password']}
  return subprocess.run(command,env=command_env,check=False).returncode
 finally:
  if process.poll()is None:process.terminate()
  try:process.wait(timeout=10)
  except subprocess.TimeoutExpired:process.kill();process.wait()
if __name__=='__main__':
 try:raise SystemExit(main())
 except Exception:print('Maintenance transport rejected; credentials suppressed; owned port-forward cleaned');raise SystemExit(1)
