"""Emit NAV-only anonymous fixture; original identity mapping never leaves local disk."""
import argparse,json,os,hashlib
from pathlib import Path

def save(path,value):
    path=Path(path)
    if path.exists():raise ValueError('New protected output required')
    path.write_text(json.dumps(value,separators=(',',':')));os.chmod(path,0o600)
def build(aggregation,carrier):
    entries=[e for e in aggregation['entries'] if e['targetAction']=='navigation:menu:read']
    actors=sorted({str(a) for e in entries for a in e['actors']})
    scopes=sorted({str(e['tenantId']) for e in entries if e['tenantId'] is not None})
    menus=carrier.get('relations',carrier).get('menu')
    if not isinstance(menus,list):raise ValueError('Exact menu capture required')
    scopes=sorted(set(scopes)|{str(m['tenant_id']) for m in menus if m['tenant_id'] is not None})
    ids=sorted({str(m['id']) for m in menus})
    maps={'subject':{v:str(81000001+i) for i,v in enumerate(actors)},'scope':{v:str(82000001+i) for i,v in enumerate(scopes)},'menu':{v:str(83000001+i) for i,v in enumerate(ids)}}
    def condition(n):
        kind=n.get('kind')
        if kind in ('all','any'):
            key='conditions'
            if set(n)!={'kind',key}:raise ValueError('Unreviewed compound AST')
            return {'kind':kind,key:[condition(v) for v in n[key]]}
        if kind=='not':
            if set(n)!={'kind','condition'}:raise ValueError('Unreviewed NOT AST')
            return {'kind':'not','condition':condition(n['condition'])}
        if kind=='equal':
            if n.get('attribute')!={'namespace':'RESOURCE','name':'id'} or n.get('expected',{}).get('kind')!='text':raise ValueError('Not a NAV identity literal; refuse generic numeric rewrite')
            value=n['expected']['value']
            # The typed knownness sentinel is deliberately not an opaque source ID.
            if value in maps['menu']:value=maps['menu'][value]
            elif value!='0':raise ValueError('Unrecognized resource identity sentinel')
            return {'kind':'equal','attribute':dict(n['attribute']),'expected':{'kind':'text','value':value}}
        raise ValueError('Unreviewed NAV AST')
    output=[]
    for e in entries:
        output.append({'targetAction':e['targetAction'],'tenantId':None if e['tenantId'] is None else maps['scope'][str(e['tenantId'])],'actors':[maps['subject'][str(a)] for a in e['actors']],'conditionDocument':json.dumps(condition(json.loads(e['conditionDocument'])),separators=(',',':'))})
    rows=[{'id':maps['menu'][str(m['id'])],'tenant_id':None if m['tenant_id'] is None else maps['scope'].get(str(m['tenant_id']))} for m in menus]
    if any(m['tenant_id'] is not None and rows[i]['tenant_id'] is None for i,m in enumerate(menus)):raise ValueError('Menu owner outside captured NAV scopes requires reviewed mapping')
    return {'schemaVersion':1,'kind':'ANONYMOUS_NAV_ONLY_FIXTURE','entries':output,'resources':rows,'containsOriginalIdentities':False},maps
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--aggregation',required=True);p.add_argument('--carrier',required=True);p.add_argument('--output',required=True);p.add_argument('--local-mapping',required=True);a=p.parse_args()
    value,mapping=build(json.loads(Path(a.aggregation).read_text()),json.loads(Path(a.carrier).read_text()));save(a.output,value);save(a.local_mapping,{'mapping':mapping,'originalAggregationSha256':hashlib.sha256(Path(a.aggregation).read_bytes()).hexdigest(),'fixtureSha256':hashlib.sha256(Path(a.output).read_bytes()).hexdigest(),'localOnly':True});print('Anonymous NAV-only fixture generated; official equivalence validation still required')
