#!/usr/bin/env python3
"""Read-only evidence cross-reference. HTTP status is not an authorization-closure verdict."""
import json,pathlib,re,collections,urllib.parse
root=pathlib.Path(__file__).resolve().parents[3]
base=pathlib.Path(__file__).resolve().parent/'all-actions'
matrix=json.loads((base/'current-after-500/matrix.json').read_text())
rows={r['action']:{'action':r['action'],'resource':r['resource'],'classification':r['classification'],'executionPoints':r['executionPoints'],'httpBindings':r['httpBindings'],'currentHttp':[],'historicalHttp':[],'scopeAmbiguousHttp':[],'historicalDocumentReferences':[],'uiAcceptance':'NOT_ESTABLISHED_PER_ACTION','revocationAcceptance':'NOT_ESTABLISHED_PER_ACTION','closure':'INCOMPLETE'} for r in matrix}
patterns=[]
for r in matrix:
 for scope,method,path,point in r['httpBindings']:
  pattern='^'+re.escape(path).replace(r'\{\}',r'[^/]+')+'$'
  patterns.append((scope,method,re.compile(pattern),r['action'],point))
def walk(value,pointer='$'):
 if isinstance(value,dict):
  status=value.get('status');path=value.get('path',value.get('url'));method=value.get('method')
  if isinstance(status,int) and 100<=status<=599 and isinstance(path,str) and method in ['GET','POST','PUT','PATCH','DELETE']:
   yield pointer,method,urllib.parse.urlsplit(path).path,status
  for key,child in value.items():yield from walk(child,pointer+'.'+str(key))
 elif isinstance(value,list):
  for index,child in enumerate(value):yield from walk(child,pointer+'['+str(index)+']')
skip={'matrix.json','snapshot.json','evidence-coverage.json','http-entry-review.json','internal-execution-review.json','current-evidence-matrix.json'}
platform_proven={'restricted-fields-evidence.json','restricted-fields-3c9ab3af18-journal.json','dictionary-current-bb280d3c54b6.json','final-restart-http.json'}
events=0
for file in sorted((root/'docs/acceptance').rglob('*.json')):
 if file.name in skip or file.stat().st_size>5_000_000:continue
 try:doc=json.loads(file.read_text())
 except (ValueError,UnicodeError):continue
 for pointer,method,path,status in walk(doc):
  matched=[(scope,action,point) for scope,verb,pattern,action,point in patterns if verb==method and pattern.fullmatch(path)]
  if file.name in platform_proven:matched=[m for m in matched if m[0]=='PLATFORM']
  if not matched:continue
  events+=1;actions={m[1] for m in matched}
  for action in actions:
   evidence={'file':str(file.relative_to(root)),'pointer':pointer,'method':method,'path':path,'status':status,'executionPoints':sorted({m[2] for m in matched if m[1]==action}),'proof':'HTTP_RESPONSE_ONLY_NOT_FULL_OBJECT_OR_REVOCATION_PROOF'}
   category='scopeAmbiguousHttp' if len(actions)>1 else ('currentHttp' if file.is_relative_to(base) else 'historicalHttp')
   rows[action][category].append(evidence)
# Prose references remain candidates. No test name or static definition counts as acceptance.
for file in sorted((root/'docs/acceptance').rglob('*.md')):
 if file.is_relative_to(base) or file.stat().st_size>500_000:continue
 text=file.read_text(errors='replace')
 for action,row in rows.items():
  if action in text:row['historicalDocumentReferences'].append(str(file.relative_to(root)))
for row in rows.values():
 row['currentSuccessfulHttpCount']=sum(200<=x['status']<300 for x in row['currentHttp'])
 row['currentRejectedHttpCount']=sum(x['status'] in [403,409,428] for x in row['currentHttp'])
 row['missingEvidence']=['Object/data-scope proof for every execution point','Explicit deny/cross-scope rejection','Old-session and prepared-command revocation','Actual UI interaction or explicit non-UI applicability']
 if not row['currentSuccessfulHttpCount']:row['missingEvidence'].insert(0,'Current successful HTTP or internal/worker execution')
# Reviewed historical scenario has explicit scope, UI steps, old-cookie behavior and cleanup.
for action in ['platform:demo:usage:read','platform:demo:usage:update']:
 if action in rows:
  rows[action]['uiAcceptance']='HISTORICAL_SCENARIO_VERIFIED_NOT_CURRENT_RERUN'
  rows[action]['revocationAcceptance']='HISTORICAL_OLD_COOKIE_EDIT_REVOKED_INDEPENDENT_READ_PRESERVED'
  rows[action]['scenarioEvidence']=[{'file':'docs/acceptance/resource-role-lifecycle-20261104/RESTRICTED_USER_ACCEPTANCE.md','lines':'9-19','scope':'PLATFORM','subject':'3299','limitation':'Specific demo edit/read scenario, not all execution points or current UI regression'}]
summary={'actions':len(rows),'capturedMatrix':'current-after-500/matrix.json','matchedResponseEvents':events,'actionsWithCurrentSuccessfulHttp':sum(bool(x['currentSuccessfulHttpCount']) for x in rows.values()),'actionsWithCurrentRejectedHttp':sum(bool(x['currentRejectedHttpCount']) for x in rows.values()),'actionsWithHistoricalHttpOnly':sum(bool(x['historicalHttp']) and not x['currentHttp'] for x in rows.values()),'fullyAcceptedActions':0,'warning':'Method/path matching links observations only. Scopes, business semantics, all execution points, UI and revoke proofs are not inferred. Historical evidence must be revalidated against current runtime.'}
(base/'current-evidence-matrix.json').write_text(json.dumps({'summary':summary,'actions':list(rows.values())},ensure_ascii=False,indent=2)+'\n')
with (base/'current-evidence-matrix.tsv').open('w') as out:
 out.write('action\tclassification\tcurrentSuccessHttp\tcurrentRejectedHttp\thistoricalHttp\tambiguousHttp\tui\trevocation\tclosure\n')
 for r in rows.values():out.write('\t'.join(map(str,[r['action'],r['classification'],r['currentSuccessfulHttpCount'],r['currentRejectedHttpCount'],len(r['historicalHttp']),len(r['scopeAmbiguousHttp']),r['uiAcceptance'],r['revocationAcceptance'],r['closure']]))+'\n')
print(json.dumps(summary,ensure_ascii=False))
