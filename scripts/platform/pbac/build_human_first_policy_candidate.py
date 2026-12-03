"""Full reviewed human finite policy candidate, source IDs captured post415; no grant mutation."""
import json,hashlib,sys
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent))
from authority_snapshot import digest
from prepare_first_policy_intent import capture_sources,rebind_capabilities
from first_policy_publication import validate

class CoverageError(ValueError):
 def __init__(self, manifest):
  self.manifest=manifest
  super().__init__('Unexplained first-policy coverage; inspect coverage manifest')

def matched_sources(entry,sources):
 permissions={p['id']:p for p in sources['relations']['permission']}
 conditions={c['role_permission_id']:json.loads(c['condition_document']) for c in sources['fences']['conditions']}
 owner=entry['tenantId'];action=entry['targetAction']
 ids=sorted(rp['id'] for rp in sources['relations']['role_permission'] if rp['tenant_id']==owner and permissions[rp['permission_id']]['permission_code']==action and rp['id'] in conditions and digest(conditions[rp['id']])==digest(json.loads(entry['conditionDocument'])))
 matches=[l for l in sources['lineage'] if l['target_role_permission_id'] in ids and l['target_action']==action and l['scope_owner_id']==(0 if owner is None else owner)]
 return ids,matches

def coverage_manifest(aggregation,review,sources,*,owned_source_offset=0):
 """Explain every input and conversion target; never infer an allowance from lineage."""
 reviewed=set();allowed=set()
 for e in review['entries']:
  sid=e['sourceRelationId'];disposition=e['disposition']
  if type(sid) is not int or sid<=0 or sid in reviewed:raise ValueError('Duplicate or invalid semantic source')
  if disposition not in {'FINITE_NATIVE_EFFECTS','FINITE_NAVIGATION_ONLY','PRESERVE_PHASE_ONLY','RETIRE_NO_ALLOW'}:raise ValueError('Unknown semantic disposition')
  reviewed.add(sid)
  if disposition in {'FINITE_NATIVE_EFFECTS','FINITE_NAVIGATION_ONLY'}:allowed.add(sid)
 entries=[];consumed={}
 for index,entry in enumerate(aggregation['entries']):
  action=entry['targetAction'];owner=entry['tenantId']
  ids,matches=matched_sources(entry,sources)
  original={l['source_relation_id']-owned_source_offset for l in matches}
  if not ids or not matches or not original<=reviewed:disposition='unmatched'
  elif not entry['actors']:disposition='noActors'
  elif ':self:' in action:disposition='selfSeparate'
  elif original<=allowed:disposition='included'
  elif original.isdisjoint(allowed):disposition='semanticExcluded'
  else:disposition='mixedExcluded'
  record=dict(entryIndex=index,targetAction=action,tenantId=owner,targetBindingIds=ids,sourceRelationIds=sorted(original),disposition=disposition)
  entries.append(record)
  for l in matches:consumed.setdefault(l['target_role_permission_id'],[]).append(index)
 targets=[]
 for target in sorted({l['target_role_permission_id'] for l in sources['lineage']}):
  indexes=sorted(set(consumed.get(target,[])))
  targets.append(dict(targetBindingId=target,entryIndexes=indexes,dispositions=sorted({entries[i]['disposition'] for i in indexes}) if indexes else ['unmatched']))
 body=dict(schemaVersion=1,aggregation=aggregation,semanticReview=review,ownedSourceOffset=owned_source_offset,sourceEvidence=dict(relations=sources['relations'],fences=sources['fences'],lineage=sources['lineage']),aggregationSha256=digest(aggregation),semanticReviewSha256=digest(review),sourceInventorySha256=digest(sources),entries=entries,convertedTargets=targets)
 body['complete']=all(e['disposition']!='unmatched' for e in entries) and all('unmatched' not in t['dispositions'] for t in targets)
 return dict(manifest=body,sha256=digest(body))

def validate_coverage(coverage):
 """Recompute dispositions from retained evidence, not a caller supplied complete flag."""
 if set(coverage)!={'manifest','sha256'} or digest(coverage['manifest'])!=coverage['sha256']:raise ValueError('Coverage digest mismatch')
 body=coverage['manifest']
 rebuilt=coverage_manifest(body['aggregation'],body['semanticReview'],body['sourceEvidence'],owned_source_offset=body['ownedSourceOffset'])
 # sourceInventorySha256 binds the full capture; evidence intentionally excludes workload material.
 rebuilt['manifest']['sourceInventorySha256']=body['sourceInventorySha256']
 if rebuilt['manifest']!=body or not body['complete']:raise ValueError('Incomplete or inconsistent coverage')
 return coverage

def validate_coverage_manifest(component,sources):
 coverage=validate_coverage(component['coverageManifest']);body=coverage['manifest']
 capture={k:v for k,v in sources.items() if k!='coverageManifest'}
 if body['sourceEvidence']!={key:capture[key] for key in ('relations','fences','lineage')}:raise ValueError('Coverage evidence differs from actual capture')
 if body['sourceInventorySha256']!=digest(capture):raise ValueError('Coverage source capture mismatch')
 expected=[]
 for record in body['entries']:
  if record['disposition']!='included':continue
  entry=body['aggregation']['entries'][record['entryIndex']]
  scope={'kind':'PLATFORM','id':'platform'} if entry['tenantId'] is None else {'kind':'TENANT','id':str(entry['tenantId'])}
  subject={'kind':'any','conditions':[{'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':str(actor)}} for actor in entry['actors']]}
  expected.append((entry['targetAction'],scope,{'kind':'all','conditions':[subject,json.loads(entry['conditionDocument'])]}))
 actual=[(p['action'],p['scope'],p['condition']) for p in component['candidate']['release']['policies'] if p['effect']=='ALLOW']
 if actual!=expected:raise ValueError('Candidate ALLOW differs from covered included entries')
 return coverage

def build(database,binding,aggregation_path,semantic_review_path,catalog,schemas,*,owned_source_offset=0):
 sources=capture_sources(database,binding);a=json.loads(Path(aggregation_path).read_text());review=json.loads(Path(semantic_review_path).read_text());sha=hashlib.sha256(Path(semantic_review_path).read_bytes()).hexdigest()
 if owned_source_offset and (not database.startswith('tp_pbac_') or len(database)!=40 or owned_source_offset!=10000000):raise ValueError('Explicit reviewed owned source offset only')
 coverage=coverage_manifest(a,review,sources,owned_source_offset=owned_source_offset)
 if not coverage['manifest']['complete']:raise CoverageError(coverage)
 sources=dict(sources,coverageManifest=coverage)
 resources={e['action']:e['resource'] for e in catalog['operations']};policies=[];caps=[]
 # Consume the same exact scoped matches already classified by the coverage pass.
 for record in coverage['manifest']['entries']:
  if record['disposition']!='included':continue
  entry=a['entries'][record['entryIndex']];action=entry['targetAction']
  condition=json.loads(entry['conditionDocument']);_,matches=matched_sources(entry,sources)
  commands={l['command_id'] for l in matches}
  if len(commands)!=1:raise ValueError('Mixed committed conversion command forbidden')
  pid='human-finite-source-'+str(len(policies));scope={'kind':'PLATFORM','id':'platform'} if entry['tenantId'] is None else {'kind':'TENANT','id':str(entry['tenantId'])}
  subject={'kind':'any','conditions':[{'kind':'equal','attribute':{'namespace':'SUBJECT','name':'id'},'expected':{'kind':'text','value':str(actor)}} for actor in entry['actors']]}
  policies.append(dict(id=pid,scope=scope,action=action,resourceType=resources[action],effect='ALLOW',condition={'kind':'all','conditions':[subject,condition]},obligations=[]))
  caps.append(dict(policyId=pid,sourceKind='USER_CONVERTED',conversionCommandId=next(iter(commands)),sourceRelationIds=sorted({l['source_relation_id'] for l in matches}),finiteSubjectIds=[str(x) for x in entry['actors']],semanticReviewSha256=sha))
 candidate={'schemaVersion':1,'release':{'epoch':1,'policies':policies,'platformConstraints':[]}};capabilities=rebind_capabilities({'capabilities':caps},candidate,sources)
 # Final caller must merge reviewed platform constraints and SERVICE/SELF independent sources before live publication.
 return candidate,capabilities,sources

if __name__=='__main__':
 import argparse
 from forward_authority_conversion import write_restricted
 from prepare_first_policy_intent import private
 p=argparse.ArgumentParser(description='Generate finite HUMAN policy from exact committed native sources; never publish or add grants')
 for key in ('database','binding','aggregation','semantic-review','catalog','schemas','output'):p.add_argument('--'+key,required=True)
 p.add_argument('--owned-source-offset',type=int,default=0);a=p.parse_args()
 binding=json.loads(private(a.binding));catalog=json.loads(private(a.catalog));schemas=json.loads(private(a.schemas))
 try: candidate,caps,sources=build(a.database,binding,a.aggregation,a.semantic_review,catalog,schemas,owned_source_offset=a.owned_source_offset)
 except CoverageError as error:
  write_restricted(a.output+'.coverage.json',error.manifest)
  raise
 write_restricted(a.output+'.coverage.json',sources['coverageManifest'])
 write_restricted(a.output,dict(coverageManifest=sources['coverageManifest'],kind='HUMAN_FIRST_POLICY_FINITE_COMPONENT',candidate=candidate,reviewedCapabilities=caps,sourceSha256=sources['sourceSha256'],sourceFenceSha256=sources['sourceFenceSha256'],workloadSourceSha256=sources['workloadSourceSha256'],semanticReviewSha256=hashlib.sha256(private(a.semantic_review)).hexdigest(),applyAllowed=False))
 print('Restricted finite HUMAN policy component saved; constraints and independent SELF/SERVICE reviews remain mandatory')
