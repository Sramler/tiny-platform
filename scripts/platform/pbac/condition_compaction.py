"""Equivalent finite same-operator flattening and duplicate removal only.

Does not distribute AND/OR, drop native constraints, expand scopes, rewrite UNKNOWN,
introduce constants or create new leaves. Original source wire documents remain in
conversion receipts; only the aggregated native representation is compacted.
"""
import json

def compact(condition):
    if not isinstance(condition,dict):raise ValueError('Native condition object required')
    if condition.get('kind') not in ('all','any'):return condition
    kind=condition['kind']
    if set(condition)!={'kind','conditions'} or not isinstance(condition['conditions'],list) or not condition['conditions']:raise ValueError('Explicit nonempty native connective required')
    flat=[]
    for child in condition['conditions']:
        item=compact(child)
        flat.extend(item['conditions'] if item.get('kind')==kind else [item])
    unique={json.dumps(item,sort_keys=True,separators=(',',':'),ensure_ascii=False):item for item in flat}
    ordered=[unique[key] for key in sorted(unique)]
    return ordered[0] if len(ordered)==1 else {'kind':kind,'conditions':ordered}


def source_union(branches):
    """Preserve independent-source UNKNOWN veto before aggregating ALLOW.

    Each knownness term c OR NOT(c) is TRUE only when c is known. An
    unavailable branch can therefore never be hidden by another branch TRUE.
    FALSE+UNKNOWN may become FALSE instead of INDETERMINATE; both refuse ALLOW.
    """
    if not isinstance(branches,list) or not branches:raise ValueError('Explicit source branches required')
    if len(branches)==1:return compact(branches[0])
    known=[{'kind':'any','conditions':[c,{'kind':'not','condition':c}]} for c in branches]
    return compact({'kind':'all','conditions':[{'kind':'any','conditions':branches},{'kind':'all','conditions':known}]})


def required_fact_union(branches, attribute_types):
    """Strict finite projection: all referenced trusted facts must be available.

    This can tighten a masked UNKNOWN case; it never increases ALLOW. Used only
    for reviewed navigation metadata, whose object PIP supplies these facts.
    """
    attributes={}
    def visit(node):
        if not isinstance(node,dict):return
        if set(node)=={'namespace','name'}:attributes[json.dumps(node,sort_keys=True)]=node;return
        for value in node.values():
            if isinstance(value,dict):visit(value)
            elif isinstance(value,list):
                for child in value:visit(child)
    for branch in branches:visit(branch)
    guards=[]
    for a in attributes.values():
        kind=attribute_types.get(a['namespace']+'.'+a['name'])
        expected={'TEXT':{'kind':'text','value':'0'},'FLAG':{'kind':'flag','value':True},'INTEGER':{'kind':'integer','value':'0'}}.get(kind)
        if expected is None:raise ValueError('Reviewed projection needs exact registered fact type')
        leaf={'kind':'equal','attribute':a,'expected':expected}
        guards.append({'kind':'any','conditions':[leaf,{'kind':'not','condition':leaf}]})
    union={'kind':'any','conditions':branches}
    return compact({'kind':'all','conditions':[union,*guards]}) if guards else source_union(branches)
