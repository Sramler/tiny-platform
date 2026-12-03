#!/usr/bin/env python3
"""Private offline preparation only. Never connects to Kubernetes or MySQL."""
import argparse, base64, hashlib, json, os, pathlib, secrets, datetime, re
PRINCIPALS=('scheduling-worker','camunda-engine','export-worker','numbering-publication-worker','demo-generator')
def finite(c):
    if not isinstance(c,dict): return False
    k=c.get('kind')
    if k=='equal':
        a=c.get('attribute',{});e=c.get('expected',{})
        return ((a.get('namespace')=='RESOURCE' and a.get('name') in ('id','processKey','processDefinitionId','ownerId','dataset','recordTenantId','ruleId','taskId','chainId','jobId','tenantId','ownerTenantId','created_by','workload')) or (a.get('namespace')=='ENVIRONMENT' and a.get('name')=='delegatedWorkflowFamily')) and e.get('kind') in ('text','long') and bool(str(e.get('value','')))
    if k=='all': return isinstance(c.get('conditions'),list) and any(finite(x) for x in c['conditions'])
    if k=='any': return bool(c.get('conditions')) and all(finite(x) for x in c['conditions'])
    return False
def main():
    p=argparse.ArgumentParser();p.add_argument('--plan',required=True,type=pathlib.Path);p.add_argument('--catalog',required=True,type=pathlib.Path);p.add_argument('--output',required=True,type=pathlib.Path);a=p.parse_args()
    plan=json.loads(a.plan.read_text());catalog=json.loads(a.catalog.read_text());registry={x['action']:x['resource'] for x in catalog['operations']}
    if plan.get('approved') is not True or not re.fullmatch('[a-f0-9]{64}',str(plan.get('approvalEvidenceSha256',''))) or not plan.get('businessDatabase')=='tiny_web':raise ValueError('Explicit approved actual business binding required')
    if a.output.exists():raise ValueError('Fresh private output required; credential rotation never implicit')
    records=plan['workloads']
    if {x['principal'] for x in records}!=set(PRINCIPALS) or len(records)!=5:raise ValueError('Exactly five distinct principals required')
    for w in records:
        end=datetime.datetime.fromisoformat(w['expiresAt']);start=datetime.datetime.fromisoformat(w['startsAt'])
        if not start.tzinfo or not end.tzinfo or end<=start or end<=datetime.datetime.now(datetime.timezone.utc) or end-start>datetime.timedelta(days=30):raise ValueError('Explicit <=30d offset-aware lifetime required')
        if not w.get('grants') or len(w['grants'])>128:raise ValueError('Finite explicit grants required')
        for g in w['grants']:
            if registry.get(g['action'])!=g['resourceType']:raise ValueError('Exact current registry action/resource required')
            if g['scopeType'] not in ('TENANT','PLATFORM') or (g['scopeType']=='TENANT' and (type(g['scopeId']) is not int or g['scopeId']<=0)) or (g['scopeType']=='PLATFORM' and g['scopeId'] is not None):raise ValueError('Exact runtime scope required')
            if not finite(g['condition']):raise ValueError('Finite RESOURCE predicate required; no TRUE/bootstrap/negative-only inference')
            if not re.fullmatch('[a-f0-9]{64}',str(g.get('semanticEvidenceSha256',''))) or g.get('officialCodecValidated') is not True:raise ValueError('Owner semantic and official native codec evidence required')
    a.output.mkdir(mode=0o700)
    def save(name,value):
        fd=os.open(a.output/name,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
        with os.fdopen(fd,'w') as f:f.write(json.dumps(value,indent=2)+'\n')
    digests=[]
    for w in records:
        secret=secrets.token_urlsafe(48);principal=w['principal'];digest=hashlib.sha256(secret.encode()).hexdigest()
        save(principal+'-secret.json',{'apiVersion':'v1','kind':'Secret','metadata':{'name':'pbac-'+principal,'namespace':'tiny-platform'},'type':'Opaque','data':{'credential':base64.b64encode(secret.encode()).decode()}})
        digests.append(dict(w,credentialDigest=digest,expectedPrincipalAbsent=True,expectedGrantSetAbsent=True))
    save('database-registration-review.json',{'businessDatabase':'tiny_web','planSha256':hashlib.sha256(a.plan.read_bytes()).hexdigest(),'catalogSha256':hashlib.sha256(a.catalog.read_bytes()).hexdigest(),'workloads':digests,'applyStatus':'NOT_APPLIED_REQUIRES_OWNED_RR_TRANSACTION_OFFICIAL_CODEC_POLICY_AND_EXACT_EXISTING_STATE_REVIEW'})
    print('Private artifacts prepared; no credential values logged; no deployment or database mutation')
if __name__=='__main__':main()
