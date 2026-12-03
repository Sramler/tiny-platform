"""Build exact formal role requests from CURRENT read-only permission/navigation snapshots.
No network, DB or grants. Unknown IDs, missing parent chains and stale revisions reject.
"""
import json
import uuid
from generation_run_console import LEGACY, require

VERBS=('generate','create','read','delete','list')

def permissions(options):
    result={}
    for verb in VERBS:
        code='platform:demo:usage:'+verb
        matches=[p for p in options if p.get('permissionCode') == code]
        require(len(matches) == 1 and str(matches[0].get('id','')).isdigit(), 'Exactly one current permission required: '+code)
        result[verb]=str(matches[0]['id'])
    require(len(set(result.values())) == len(result),'Permission IDs must be distinct')
    return result

def condition(verb,reservation=None):
    eq=LEGACY.eq;allof=LEGACY.allof
    actor=eq('id','1481','SUBJECT');product=eq('productCode',LEGACY.CODE)
    if verb == 'generate' or (verb == 'create' and reservation is None):
        terms=[actor,product,{'kind':'compare','attribute':{'namespace':'RESOURCE','name':'selectedCount'},'operator':'LTE','expected':{'kind':'integer','value':'2'}}]
        if reservation:terms.append(eq('id',reservation['jobId']))
        return allof(*terms)
    require(reservation,'Row/data reads and create/delete grants only after formal reservation')
    if verb == 'list':
        # Dataset listing PEP does not expose productCode: list only dataset, while
        # each returned row still needs the independently bounded read grant.
        return allof(actor,eq('id','dataset'))
    first,last=int(reservation['firstRowId']),int(reservation['lastRowId'])
    require(last-first+1 == 2 and reservation['productCode'] == LEGACY.CODE,'Exact two reserved rows')
    return allof(actor,product,{'kind':'any','conditions':[eq('id',str(i)) for i in range(first,last+1)]})

def role_payload(options,current_revisions,reservation=None,registry=None):
    require(registry is not None,"Current registry with explicit field capabilities required")
    definitions={d["action"]:d for d in registry["definitions"]}
    ids=permissions(options);verbs=VERBS if reservation else ('generate','create')
    additions=[]
    for verb in verbs:
        pid=ids[verb];require(pid in current_revisions,'Explicit current revision/ABSENT required')
        entry={'permissionId':pid,'expectedRevision':current_revisions[pid], 'conditionDocument':json.dumps(condition(verb,reservation),separators=(',',':'))}
        code='platform:demo:usage:'+verb;require(code in definitions,'Exact configured action required')
        fields=definitions[code]['fieldCapabilities'];fields=json.loads(fields) if isinstance(fields,str) else fields
        if fields is not None:entry['fieldRulesDocument']=json.dumps(fields,separators=(',',':'))
        additions.append(entry)
    return {'commandId':str(uuid.uuid4()),'additions':additions,'removePermissionIds':[]}

def navigation_payload(snapshot,action_keys):
    require(snapshot.get('selectedKeys') == [],'Dedicated role must start with empty display selection')
    nodes={n['key']:n for n in snapshot['nodes']}
    selected=set()
    for action in action_keys:
        matches=[n['key'] for n in nodes.values() if n.get('actionKey') == action]
        require(len(matches) == 1,'One current display action required: '+action);selected.add(matches[0])
    for leaf in list(selected):
        visited=set();key=leaf
        while key:
            require(key in nodes and key not in visited,'Complete acyclic parent chain required')
            visited.add(key);selected.add(key);key=nodes[key].get('parentKey')
    return {'commandId':str(uuid.uuid4()),'expectedRevision':snapshot['revision'],
            'catalogRevision':snapshot['catalogRevision'],'addKeys':sorted(selected),'removeKeys':[]}
