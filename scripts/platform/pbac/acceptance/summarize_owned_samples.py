#!/usr/bin/env python3
"""Summarize actual bounded JDBC samples without assigning acceptance budgets."""
import argparse,csv,hashlib,json,pathlib,os,math
p=argparse.ArgumentParser();p.add_argument('--samples',required=True);p.add_argument('--output',required=True);a=p.parse_args()
path=pathlib.Path(a.samples);rows=list(csv.DictReader(path.open()));groups={}
for row in rows:groups.setdefault((row['phase'],row['path'],row['tenant']),[]).append(row)
summary=[]
for (phase,operation,tenant),samples in sorted(groups.items()):
 timings=sorted(int(s['nanos'])/1e6 for s in samples)
 summary.append({'phase':phase,'path':operation,'tenant':tenant,'samples':len(samples),'allowed':sum(s['allowed']=='true' for s in samples),'denied':sum(s['allowed']=='false' for s in samples),'p95Ms':timings[math.ceil(len(timings)*.95)-1],'p99Ms':timings[math.ceil(len(timings)*.99)-1],'serialServiceRatePerSecond':len(samples)/(sum(timings)/1000),'jdbcExecutionsMin':min(int(s['jdbcExecutions']) for s in samples),'jdbcExecutionsMax':max(int(s['jdbcExecutions']) for s in samples),'executorFetchedRowsMin':min(int(s['executorFetchedRows']) for s in samples),'executorFetchedRowsMax':max(int(s['executorFetchedRows']) for s in samples),'dbExaminedRows':None})
fd=os.open(a.output,os.O_CREAT|os.O_EXCL|os.O_WRONLY,0o600)
with os.fdopen(fd,'w') as out:json.dump({'sampleFileSha256':hashlib.sha256(path.read_bytes()).hexdigest(),'acceptance':'INCOMPLETE_BUDGET_UNFROZEN','groups':summary,'limits':['First-use is not a DB/JVM cold restart','serialServiceRate excludes overlap and is not wall-clock concurrent throughput','No examined-row, CPU/GC or complete production audit cost evidence','Two roles/scopes do not establish large-tenant scalability','Only explicitly owned random MySQL fixture; no App/standard_cluster topology claim']},out,indent=2)
print(json.dumps(summary,indent=2))
