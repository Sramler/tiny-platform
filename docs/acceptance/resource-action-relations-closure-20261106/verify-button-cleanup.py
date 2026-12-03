"""Verify the dedicated button through formal Session APIs, then remove it.

Requires the already-authorized read source. Never creates grants or accounts.
Credentials remain in process environment only.
"""
import json
import os
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "authorization-product-review-20261105"))
from http_session import Session

fixture = json.loads((HERE / "button-fixture.json").read_text())
assert not fixture["cleaned"], "Already cleaned; do not recreate test data"
session = Session("platform_admin", os.environ["ACCEPTANCE_PASSWORD"])
root = f'/sys/ui-actions/{fixture["id"]}'
events = []

def call(label, path, body=None, method=None, expected=200):
    status, result = session.call(path, body, method)
    events.append({"check": label, "path": path, "method": method or "GET",
                   "status": status, "passed": status == expected})
    assert status == expected, (label, status, result)
    return result

def same(label, before, after):
    events.append({"check": label, "passed": before == after})
    assert before == after, label

try:
    definition = call("read dedicated resource identity", root)
    assert definition["name"] == fixture["name"]
    grant = call("formal read grant survives restart", "/sys/roles/1040/permission-grants/20703")
    same("read grant is limited to administrator 1481", json.loads(grant["conditionDocument"]),
         {"kind": "equal", "attribute": {"namespace": "SUBJECT", "name": "id"},
          "expected": {"kind": "text", "value": "1481"}})
    before = call("read configuration saved through actual page", root + "/requirements")
    assert before["values"][0]["group"] == 1
    values = [{k: (int(v) if k == "requiredPermissionId" else v) for k, v in row.items()
               if k in ("requiredPermissionId", "group", "negated")} for row in before["values"]]
    call("stale revision rejected", root + "/requirements",
         {"expectedRevision": "999999999", "values": values}, "PUT", 409)
    same("stale command leaves original configuration", before, call("read after stale command", root + "/requirements"))
    call("removing current action rejected", root + "/requirements",
         {"expectedRevision": before["revision"], "values": []}, "PUT", 409)
    same("dependency conflict leaves original configuration", before, call("read after dependency conflict", root + "/requirements"))
finally:
    try:
        actual = call("verify cleanup target identity", root)
        assert actual["name"] == fixture["name"]
        deps = call("read cleanup dependency revision", root + "/api-dependencies")
        call("remove test associations", root + "/api-dependencies",
             {"expectedRevision": deps["revision"], "declared": True, "links": []}, "PUT", 204)
        req = call("read cleanup permission revision", root + "/requirements")
        call("remove test permission references", root + "/requirements",
             {"expectedRevision": req["revision"], "values": []}, "PUT", 204)
        call("delete dedicated test resource", root, method="DELETE", expected=204)
        same("no dedicated resource remains", [], call("query test resource after cleanup", "/sys/ui-actions?name=" + fixture["name"]))
        fixture["cleaned"] = True
        (HERE / "button-fixture.json").write_text(json.dumps(fixture, ensure_ascii=False, indent=2) + "\n")
    finally:
        (HERE / "button-live-results.json").write_text(json.dumps(events, ensure_ascii=False, indent=2) + "\n")
print(json.dumps({"checks": len(events), "allPassed": all(r["passed"] for r in events), "cleaned": fixture["cleaned"]}))
