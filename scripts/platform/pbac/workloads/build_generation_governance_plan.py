"""Pure exact plan builder. No network, clock defaults, grants or synthetic reservation IDs."""
import argparse,datetime as dt,json,re,uuid
from pathlib import Path
from generation_run_plan import instant
from generation_role_payloads import LEGACY,require

def sha(v):return isinstance(v,str) and re.fullmatch('[a-f0-9]{64}',v) is not None
def build(reservation,registry,snapshot,command_id,ticket,starts_at,ends_at):
 uuid.UUID(command_id);require(bool(ticket.strip()),'Explicit new review ticket required')
 start,end=instant(starts_at),instant(ends_at)
 require(start.microsecond==end.microsecond==0 and dt.timedelta(0)<end-start<=dt.timedelta(minutes=30),'Original whole-second total window required')
 p=reservation['plan'];uuid.UUID(p['jobId']);uuid.UUID(p['commandId'])
 require(reservation['status']=='RESERVED' and reservation.get('preparation') is None and instant(reservation['expiresAt'])==end,'Original unprepared reservation and exact total deadline required')
 require(p['productCode']==LEGACY.CODE and int(p['expectedRows'])==2 and str(int(p['firstRowId']))==p['firstRowId'] and str(int(p['lastRowId']))==p['lastRowId'] and int(p['firstRowId'])>0 and int(p['lastRowId'])-int(p['firstRowId'])==1,'Exact two original reserved rows required')
 require(all(sha(x) for x in (p['inputHash'],p['definitionHash'],reservation['sourceHash'])) and str(reservation['releaseEpoch']).isdigit(),'Formal reservation digests required')
 head=registry['head'];version=str(head['revision'])+':'+head['digest']
 require(snapshot['mode']=='SNAPSHOT' and snapshot['registryVersion']==version and registry['database']==snapshot['binding']['database'] and registry['serverUuid']==snapshot['binding']['serverUuid'],'Actual registry/target snapshot mismatch')
 require(snapshot['proposer']['userId']==1481 and snapshot['reviewer']['userId']==3289,'Only explicit original distinct actors')
 definitions={d['action']:d for d in registry['definitions']};bindings={b['executionPoint']:b for b in registry['bindings']}
 require(len(definitions)==len(registry['definitions']) and len(bindings)==len(registry['bindings']),'Duplicate configured action or execution point')
 require(all(d['revision']==head['revision'] for d in definitions.values()) and all(b['revision']==head['revision'] for b in bindings.values()),'Partial configuration revision')
 def op(point):
  b=bindings[point];d=definitions[b['action']];return {'executionPoint':point,'action':b['action'],'resourceType':d['resourceType']}
 def capability(points):return [op(point) for point in points]
 def navigation(actions):
  catalog=snapshot['navigationCatalog'];nodes={n['key']:n for n in catalog['nodes']};selected=set()
  for action in actions:
   matches=[n for n in nodes.values() if n['actionKey']==action];require(len(matches)==1,'Unique navigation action required: '+action)
   key=matches[0]['key'];chain=set()
   while key:
    require(key in nodes and key not in chain and nodes[key]['enabled'] and not nodes[key].get('businessIssue'),'Valid complete navigation chain required')
    chain.add(key);selected.add(key);key=nodes[key]['parentKey']
  return {'catalogRevision':catalog['catalogRevision'],'selectedKeys':sorted(selected)}
 eq,allof=LEGACY.eq,LEGACY.allof
 limits=[]
 for point in ['demo.usage.native.platform.generate','demo.usage.native.platform.create','demo.generation.technical.platform.fail','demo.generation.technical.platform.expire','demo.generation.technical.platform.cleanup']:
  operation=op(point);d=definitions[operation['action']]
  if point.endswith('.generate'):condition=allof(eq('id',p['jobId']),eq('productCode',p['productCode']),LEGACY.eq_integer('selectedCount',2))
  elif point.endswith('.create'):condition=allof({'kind':'any','conditions':[eq('id',p['firstRowId']),eq('id',p['lastRowId'])]},eq('productCode',p['productCode']))
  else:condition=allof(eq('id',p['jobId']),eq('workload','demo-generator'),eq('inputHash',p['inputHash']))
  fields=d['fieldCapabilities'];fields=json.loads(fields) if isinstance(fields,str) else fields
  require(fields is None or set(fields)=={'readable','writable'},'Registered field capability document required')
  limits.append({'action':operation['action'],'resourceType':operation['resourceType'],'condition':condition,'fieldRules':fields})
 return {'commandId':command_id,'ticket':ticket,'target':snapshot['binding'],'runtimeSha256':snapshot['runtimeSha256'],'registryVersion':version,'proposer':snapshot['proposer'],'reviewer':snapshot['reviewer'],'workload':'demo-generator','governedScope':{'kind':'PLATFORM','id':'platform'},'startsAt':starts_at,'endsAt':ends_at,'proposerCapabilities':capability(['workload-source.read','workload-source.propose','workload-source.revoke']),'reviewerCapabilities':capability(['workload-source.read','workload-source.approve']),'grantLimits':{'mode':'BOUNDED','limits':limits},'proposerNavigation':navigation(['workload-sources-tab','workload-source-propose','workload-source-revoke']),'reviewerNavigation':navigation(['workload-sources-tab','workload-source-approve'])}

if __name__=='__main__':
 parser=argparse.ArgumentParser(description=__doc__)
 for key in ['reservation','registry','snapshot','command-id','ticket','starts-at','ends-at','output']:parser.add_argument('--'+key,required=True)
 a=parser.parse_args();value=build(*[json.loads(Path(x).read_text()) for x in [a.reservation,a.registry,a.snapshot]],a.command_id,a.ticket,a.starts_at,a.ends_at)
 p=Path(a.output)
 with p.open('x') as f:p.chmod(0o600);json.dump(value,f,ensure_ascii=False,indent=2)
 print('Typed plan written; Java registry/plan validation and formal review still required; no authority issued')
