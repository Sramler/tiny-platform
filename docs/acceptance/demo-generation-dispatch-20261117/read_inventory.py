"""Read-only existing carrier scope inventory; no grants or business writes."""
import sys,json,datetime
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'workload-source-governance-20261116/finite-approved-20261117'))
from read_assignments import read
identity=read('SELECT DATABASE(),@@server_uuid')[0]
assert identity==['tiny_web','dc67ad14-9914-11f0-8286-9863279b9310']
queries={'carriers':"SELECT id,tenant_id,resource_level,name FROM api_endpoint WHERE method='POST' AND BINARY uri=BINARY '/demo/export-usage/commit/generate' AND enabled=TRUE ORDER BY id",'owners':"SELECT id,tenant_id,resource_level,action_key,page_path,parent_menu_id,parent_ui_action_id FROM ui_action WHERE action_key='demo-usage-generate' AND enabled=TRUE ORDER BY id"}
result={'origin':'READ_ONLY_DATABASE','identity':identity,'capturedAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'results':{k:read(v) for k,v in queries.items()}}
p=Path(__file__).with_name('carrier-inventory.json');p.write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n');print(json.dumps(result,ensure_ascii=False))
