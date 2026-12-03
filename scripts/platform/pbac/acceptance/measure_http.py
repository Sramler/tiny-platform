#!/usr/bin/env python3
"""Bounded read-only real HTTP sampler. No fault mutation or invented SQL counts."""
import argparse, concurrent.futures, hashlib, json, math, os, pathlib, time, urllib.request, urllib.error, urllib.parse

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,req,fp,code,msg,headers,newurl):
        return None  # Never forward authentication to another route or host.

def quantile(values,q):
    values=sorted(values)
    return values[max(0,math.ceil(q*len(values))-1)] if values else None

def report(samples,elapsed):
    result={}
    for tenant in sorted({s['tenant'] for s in samples}):
        rows=[s for s in samples if s['tenant']==tenant]; values=[s['latencyMs'] for s in rows]
        result[tenant]={'samples':len(rows),'p95Ms':quantile(values,.95),'p99Ms':quantile(values,.99),'throughputPerSecond':len(rows)/elapsed,'unexpectedStatus':sum(not s['expected'] for s in rows),'transportErrors':sum(s['status']==0 for s in rows),'sqlCount':None,'scannedRows':None}
    return result

def run(config,output):
    phase=config['phase']
    if phase not in ('baseline','cold','hot','change','storm'): raise ValueError('explicit phase required')
    count=config['samplesPerWorkload']; concurrency=config['concurrency']
    if not 1<=count<=100000 or not 1<=concurrency<=64: raise ValueError('sample/concurrency budget invalid')
    if not config.get('topology') or not config.get('artifactSha256') or not config.get('policyEpoch'): raise ValueError('topology/artifact/policy identity required')
    jobs=[]
    for workload in config['workloads']:
        parsed=urllib.parse.urlsplit(workload['url'])
        if parsed.username or parsed.password: raise ValueError('URL credentials forbidden')
        if not workload['url'].startswith(('https://','http://127.0.0.1:','http://localhost:')): raise ValueError('HTTPS or loopback only')
        if not workload.get('expectedStatuses'): raise ValueError('explicit positive/negative status oracle required')
        jobs.extend([workload]*count)
    def sample(workload):
        headers={}
        for key,env in workload.get('headerEnvironment',{}).items():
            value=os.environ.get(env)
            if not value: raise ValueError('missing credential environment variable')
            headers[key]=value
        started=time.perf_counter(); status=0; size=0
        try:
            with urllib.request.build_opener(NoRedirect()).open(urllib.request.Request(workload['url'],headers=headers,method='GET'),timeout=config.get('timeoutSeconds',5)) as response:
                status=response.status
                # bounded output and complete-body time; never retain response data
                while True:
                    chunk=response.read(8192)
                    if not chunk: break
                    size+=len(chunk)
                    if size>1048576: raise ValueError('response exceeded 1MiB measurement budget')
        except urllib.error.HTTPError as error: status=error.code; error.close()
        except (urllib.error.URLError,TimeoutError,OSError): status=0
        return {'tenant':workload['tenant'],'node':workload['node'],'operation':workload['operation'],'status':status,'expected':status in workload['expectedStatuses'],'latencyMs':(time.perf_counter()-started)*1000,'bytes':size}
    start=time.perf_counter()
    with concurrent.futures.ThreadPoolExecutor(max_workers=concurrency) as pool: samples=list(pool.map(sample,jobs))
    elapsed=time.perf_counter()-start; summary=report(samples,elapsed)
    budgets=config.get('budgets',{}); failures=[]
    for tenant,metrics in summary.items():
        if metrics['unexpectedStatus']: failures.append(tenant+': security/status oracle failed')
        budget=budgets.get(tenant,{})
        if not all(k in budget for k in ('p95Ms','p99Ms','minimumThroughputPerSecond')): failures.append(tenant+': performance budgets not frozen')
        else:
            for key in ('p95Ms','p99Ms'):
                if metrics[key]>budget[key]: failures.append(tenant+': '+key+' exceeded')
            if metrics['throughputPerSecond']<budget['minimumThroughputPerSecond']: failures.append(tenant+': throughput below budget')
    if phase in ('cold','change','storm') and not config.get('phaseEvidenceSha256'): failures.append('missing actual reset/publication/fault evidence digest')
    failures.append('SQL/scanned-row/CPU/GC telemetry and phase comparison require separate measured evidence')
    payload={'phase':phase,'configSha256':hashlib.sha256(json.dumps(config,sort_keys=True).encode()).hexdigest(),'topology':config['topology'],'artifactSha256':config['artifactSha256'],'policyEpoch':config['policyEpoch'],'elapsedSeconds':elapsed,'summary':summary,'samples':samples,'acceptance':'INCOMPLETE','gaps':failures}
    fd=os.open(output,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600)
    with os.fdopen(fd,'w') as stream: json.dump(payload,stream,indent=2)
    print(json.dumps({'output':str(output),'summary':summary,'acceptance':'INCOMPLETE','gaps':failures},indent=2)); return 2
if __name__=='__main__':
    p=argparse.ArgumentParser(); p.add_argument('--config',required=True); p.add_argument('--output',required=True); a=p.parse_args()
    raise SystemExit(run(json.loads(pathlib.Path(a.config).read_text()),a.output))
