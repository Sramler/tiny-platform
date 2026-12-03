"""Offline source navigation proof after forward carrier requirements change.

The original requirement graph establishes finite historical metadata visibility.
Current menu identity is independently locked and cannot substitute another page.
"""
from authority_snapshot import digest

def verify(tx, fence, current):
    if not isinstance(fence,dict) or set(fence)!={'sourceSha256','semanticEvidenceSha256','snapshot'}:
        raise ValueError('Complete original navigation semantic fence required')
    for key in ('sourceSha256','semanticEvidenceSha256'):
        if not isinstance(fence[key],str) or len(fence[key])!=64 or any(c not in '0123456789abcdef' for c in fence[key]):
            raise ValueError('Canonical original navigation evidence digest required')
    original=fence['snapshot']
    if set(original)!={'menu','menu_permission_requirement'} or digest(original)!=fence['sourceSha256']:
        raise ValueError('Original navigation semantic snapshot drifted')
    old_ids={m['id'] for m in original['menu']}
    if len(old_ids)!=len(original['menu']) or any(not isinstance(x,int) or x<=0 for x in old_ids):
        raise ValueError('Distinct stable original menu IDs required')
    if any(q['menu_id'] not in old_ids for q in original['menu_permission_requirement']):
        raise ValueError('Original requirement references unknown menu')
    present={m['id']:m for m in current['menu']}
    for old in original['menu']:
        row=present.get(old['id'])
        if row is not None and any(row[k]!=old[k] for k in ('tenant_id','resource_level','path','type')):
            raise ValueError('Original finite navigation ID now denotes another scope/page')
    # A removed captured ID must never become a future unrelated menu again.
    next_ids=tx.query("SELECT AUTO_INCREMENT FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='menu'")
    if len(next_ids)!=1 or next_ids[0] in ('NULL','') or int(next_ids[0])<=max(old_ids,default=0):
        raise ValueError('Original menu ID reuse cannot be excluded')
    return original
