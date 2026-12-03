"""In-memory line console; credentials/cookies are never persisted or echoed."""
import json,sys
from formal_console import Console
c=Console.resume_exact_started()
allowed={'clear_unassigned_reviewer','allow_corrected_prepare','commit_generation','begin_generation','prepare_generation','bind_prepared_generation','login','preflight','create_empty_role','start','save_grants','save_navigation','precheck_assignment','submit_assignment','approve_assignment','bind_assignment','propose_source','approve_source','revoke_source','clear_navigation','clear_role','disable_role','read'}
print(json.dumps({'ready':True}),flush=True)
for line in sys.stdin:
    try:
        req=json.loads(line);method=req['method']
        if method=='state':result=c.state
        elif method in allowed:result=getattr(c,method)(**req.get('args',{}))
        else:raise ValueError('Unknown console method')
        
        if isinstance(result,tuple) and len(result)==2 and isinstance(result[1],dict) and ('nodes' in result[1] or 'actions' in result[1]): result=(result[0],{k:v for k,v in result[1].items() if k not in ('nodes','actions')})
        print(json.dumps({'ok':True,'result':result},ensure_ascii=False),flush=True)
    except Exception as error:
        print(json.dumps({'ok':False,'errorType':type(error).__name__,'error':str(error)},ensure_ascii=False),flush=True)
