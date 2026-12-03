"""Scope-aware exact HTTP carrier review input. This never applies a conversion."""
import json,re,hashlib,os,sys
from pathlib import Path
from carrier_formula import carrier_scope

def normalized(path):
    return re.sub(r'\{[^/{}]+\}', '{}', path).rstrip('/') or '/'

def preview(carriers, runtime):
    relations=carriers['relations'];by_id={}
    for clause in relations['api_endpoint_permission_requirement']:
        by_id.setdefault(clause['api_endpoint_id'],[]).append(clause)
    handlers={}
    for entry in runtime['entries']:
        methods=[entry['method']]
        paths=[entry['template']]
        if not isinstance(methods,list) or not isinstance(paths,list):raise ValueError('Actual HTTP method/path arrays required')
        for method in methods:
            for path in paths:handlers.setdefault((method,normalized(path)),[]).append(entry)
    result=[]
    for carrier in relations['api_endpoint']:
        if not carrier['enabled']:continue
        level=carrier_scope(carrier)
        matches=handlers.get((carrier['method'],normalized(carrier['uri'])),[])
        if len(matches)>1:raise ValueError('Ambiguous actual method/template blocks review')
        binding=None;protocol=None
        if not matches:status='NO_CURRENT_EXACT_HANDLER'
        else:
            handler=matches[0]
            if 'byScope' not in handler:raise ValueError('Actual scope-aware runtime evidence required')
            binding=handler['byScope'].get(level)
            protocol=handler.get('protocolClassification')
            if binding is not None:
                if binding.get('scopeType')!=level:raise ValueError('Actual binding scope drift')
                status='EXACT_NATIVE_BINDING'
            elif protocol in {'AUTHENTICATED_SESSION_CONTROL','AUTHENTICATED_SESSION_CHALLENGE','AUTHENTICATED_PROJECTION','PUBLIC_AUTHENTICATION'}:status='REQUIRES_EXPLICIT_PROTOCOL_REVIEW'
            else:status='NO_NATIVE_BINDING_IN_CARRIER_SCOPE'
        result.append(dict(originalCarrier=carrier,originalRequirements=by_id.get(carrier['id'],[]),scopeType=level,
            tenantTemplate=level=='TENANT' and carrier['tenant_id'] is None,status=status,binding=binding,
            protocolClassification=protocol,matchedHandlers=matches))
    return result

if __name__=='__main__':
    if len(sys.argv)!=4:raise ValueError('Captured carrier artifact, actual HTTP artifact, restricted output required')
    source=Path(sys.argv[1]);http=Path(sys.argv[2]);out=Path(sys.argv[3])
    entries=preview(json.loads(source.read_text()),json.loads(http.read_text()))
    data=dict(schemaVersion=1,applyAllowed=False,capturedCarrierSha256=hashlib.sha256(source.read_bytes()).hexdigest(),
              actualRuntimeSha256=hashlib.sha256(http.read_bytes()).hexdigest(),entries=entries)
    with os.fdopen(os.open(out,os.O_WRONLY|os.O_CREAT|os.O_TRUNC,0o600),'w') as handle:json.dump(data,handle,ensure_ascii=False,indent=2)
    os.chmod(out,0o600)
    from collections import Counter
    print(dict(Counter(e['status'] for e in entries)))
