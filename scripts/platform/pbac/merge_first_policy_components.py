"""Merge explicitly reviewed finite sources and platform constraints; never publish."""
import argparse,json,hashlib,copy
from pathlib import Path
from authority_snapshot import digest
from prepare_first_policy_intent import private
from forward_authority_conversion import write_restricted
from first_policy_publication import validate
from build_human_first_policy_candidate import validate_coverage_manifest

def merge(components,constraints,review,sources,catalog,schemas):
    if set(review)!={'kind','approved','componentSha256','platformConstraintSha256','platformConstraintEvidenceSha256','sourceSha256','sourceFenceSha256','workloadSourceSha256'} or review['kind']!='PBAC_FIRST_POLICY_COMPONENT_MERGE_REVIEW' or review['approved']is not True:raise ValueError('Explicit finite component/platform governance review required')
    if len(components)!=len(review['componentSha256']) or [digest(x)for x in components]!=review['componentSha256']:raise ValueError('Reviewed component set/order changed')
    if set(constraints)!={'platformConstraints'} or digest(constraints)!=review['platformConstraintSha256'] or not isinstance(review['platformConstraintEvidenceSha256'],str) or len(review['platformConstraintEvidenceSha256'])!=64:raise ValueError('Reviewed platform constraints and independent evidence required')
    for key in ('sourceSha256','sourceFenceSha256','workloadSourceSha256'):
        if review[key]!=sources[key]:raise ValueError('Actual frozen post-conversion/post-provision sources changed')
    policies=[];caps=[];seen=set();human_coverage=[]
    for component in components:
        if component.get('kind') not in ('HUMAN_FIRST_POLICY_FINITE_COMPONENT','SELF_FIRST_POLICY_FINITE_COMPONENT','GOVERNANCE_FIRST_POLICY_FINITE_COMPONENT','SERVICE_FIRST_POLICY_FINITE_COMPONENT'):raise ValueError('No implicit source kind')
        for key in ('sourceSha256','sourceFenceSha256','workloadSourceSha256'):
            if component.get(key)!=sources[key]:raise ValueError('All components must pin same final sources')
        if component['kind']=='HUMAN_FIRST_POLICY_FINITE_COMPONENT':
            if not isinstance(component.get('coverageManifest'),dict):raise ValueError('Complete HUMAN source coverage manifest required')
            validate_coverage_manifest(component,sources)
            human_coverage.append({'componentSha256':digest(component),'coverageManifest':copy.deepcopy(component['coverageManifest'])})
        release=component['candidate']['release']
        if release['epoch']!=1 or release['platformConstraints']:raise ValueError('Platform constraints have one separately reviewed truth')
        for policy in release['policies']:
            if policy['id'] in seen:raise ValueError('Policy ID collision')
            seen.add(policy['id']);policies.append(policy)
        expected_kind='WORKLOAD' if component['kind']=='SERVICE_FIRST_POLICY_FINITE_COMPONENT' else 'USER'
        if any(c.get('sourceKind')!=expected_kind for c in component['reviewedCapabilities']):raise ValueError('Human/SELF and SERVICE source kinds must remain distinct')
        caps.extend(component['reviewedCapabilities'])
    ids={x['policyId']for x in caps}
    if len(ids)!=len(caps) or ids!=seen:raise ValueError('Complete unique current-source capabilities required')
    candidate={'schemaVersion':1,'release':{'epoch':1,'policies':policies,'platformConstraints':constraints['platformConstraints']}}
    raw=json.dumps(candidate,separators=(',',':')).encode()
    return {'kind':'MERGED_FIRST_POLICY_FINITE_COMPONENT','candidate':candidate,'reviewedCapabilities':caps,'mergeReviewSha256':digest(review),'humanCoverage':human_coverage,'applyAllowed':False}
if __name__=='__main__':
 p=argparse.ArgumentParser()
 p.add_argument('--component',action='append',required=True)
 p.add_argument('--validate-intent')
 for key in ('constraints','review','sources','catalog','schemas','output'):p.add_argument('--'+key,required=True)
 a=p.parse_args();read=lambda x:json.loads(private(x));sources=read(a.sources);catalog=read(a.catalog);schemas=read(a.schemas);result=merge([read(x)for x in a.component],read(a.constraints),read(a.review),sources,catalog,schemas)
 if a.validate_intent:
  intent=read(a.validate_intent);raw=json.dumps(result['candidate'],separators=(',',':')).encode()
  if intent['reviewedCapabilities']!=result['reviewedCapabilities']:raise ValueError('Prepared intent capabilities differ from reviewed merge')
  validate(intent,raw,catalog,schemas,sources['relations'],sources['workloads']);result['nativeSourceValidationPassed']=True
 else:result['nativeSourceValidationPassed']=False
 write_restricted(a.output,result);print('Reviewed finite merge saved; complete intent validation and official codec/live first-publication fence mandatory')
