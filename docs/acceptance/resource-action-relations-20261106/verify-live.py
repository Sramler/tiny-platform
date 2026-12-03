"""Local dev contract acceptance. Only disposable resource definitions are written.

Uses the existing administrator's formal Session/CSRF APIs. Never changes a role,
account, permission, policy, execution binding or business record. Credentials
come from process environment and are not recorded.
"""
import json
import os
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "authorization-product-review-20261105"))
from http_session import Session

session = Session("platform_admin", os.environ["ACCEPTANCE_PASSWORD"])
events = []
created = []


def call(label, path, body=None, method=None, expected=(200,)):
    status, result = session.call(path, body, method)
    events.append({"check": label, "method": method or "GET", "path": path,
                   "status": status, "passed": status in expected})
    if status >= 400 and isinstance(result, dict):
        events[-1]["problem"] = {key: result[key] for key in
            ("code", "errorCode", "title", "detail", "traceId", "correlationId") if key in result}
    if status not in expected:
        raise AssertionError(f"{label}: HTTP {status}, {result}")
    return result


def links(view):
    return [{key: (int(row[key]) if key == "apiEndpointId" else row.get(key)) for key in
             ("apiEndpointId", "purpose", "authorizationRelation", "businessAction")}
            for row in view["links"]]


def relation(endpoint, purpose, mode="CURRENT_ACTION", action="platform:demo:usage:update"):
    return {"apiEndpointId": endpoint, "purpose": purpose,
            "authorizationRelation": mode, "businessAction": action}


def assert_same(label, before, after):
    same = before == after
    events.append({"check": label, "passed": same})
    assert same, label


def configure(owner, desired, revision=None, expected=(204,)):
    path = f"/sys/menus/{owner}/api-dependencies"
    state = call("read association revision", path)
    call("save association", path,
         {"expectedRevision": revision or state["revision"], "declared": True,
          "links": desired}, "PUT", expected)
    return call("read association after command", path)


try:
    source = next(row for row in call("read page definitions", "/sys/menus?parentId=322&name=export-test-data") if int(row["id"]) == 306)
    requirement = call("read existing edit business permission", "/sys/api-endpoints/22167/requirements")
    update_id = int(next(row["requiredPermissionId"] for row in requirement["values"]
                     if row["permissionCode"] == "platform:demo:usage:update"))
    baseline = call("role source baseline", "/sys/roles/1040/navigation-grants")
    for suffix in ("a", "b"):
        name = f"rv20261106-action-relation-{suffix}"
        existing = call("confirm no previous test resource", f"/sys/menus?name={name}")
        assert not existing, "Existing test resource must be reconciled explicitly"
        definition = {"name": name, "title": f"RV20261106 关联验收 {suffix}",
                      "url": "/"+name, "icon": None, "showIcon": False, "sort": 9999,
                      "component": source["component"], "redirect": None, "hidden": True,
                      "keepAlive": False, "type": 1, "parentId": None,
                      "enabled": True, "presentation": "PAGE"}
        value = call("create dedicated resource", "/sys/menus", {"definition": definition}, "POST")
        owner = int(value["id"])
        created.append(owner)
        reqpath = f"/sys/menus/{owner}/requirements"
        state = call("read empty business permission", reqpath)
        call("configure existing action reference without role grant", reqpath,
             {"expectedRevision": state["revision"], "values": [
                 {"requiredPermissionId": update_id, "group": 0, "negated": False}]},
             "PUT", (204,))
        desired = [relation(22165, "VALIDATION"), relation(22167, "EXECUTE"),
                   relation(22238, "AUXILIARY_READ")]
        saved = configure(owner, desired)
        assert_same("same-action relation save/read", sorted(desired,key=lambda row:row["apiEndpointId"]), links(saved))
        assert all(row["validationStatus"] == "VALID" for row in saved["links"])
        assert {row["actualAction"] for row in saved["links"]} == {"platform:demo:usage:update"}
        events.append({"check": "same action on distinct resource identifiers", "resource": owner, "passed": True})
        if suffix == "b":
            continue
        path = f"/sys/menus/{owner}/api-dependencies"
        # Wrong advertised action and a mixed valid/invalid change must roll back.
        bad = [relation(22165, "EXECUTE"), relation(22167, "EXECUTE", action="platform:demo:usage:read")]
        rejected = configure(owner, bad, expected=(400, 409))
        assert_same("mixed invalid relation is atomic", saved, rejected)
        rejected = configure(owner, desired, revision="999999999", expected=(409,))
        assert_same("stale revision preserves association", saved, rejected)
        # An independent read cannot masquerade as the edit action.
        rejected = configure(owner, [relation(20056, "AUXILIARY_READ")], expected=(400, 409))
        assert_same("view endpoint cannot inherit edit by checkbox", saved, rejected)
        rejected = configure(owner, [relation(22167, "REFRESH")], expected=(400, 409))
        assert_same("write endpoint cannot become refresh", saved, rejected)
        call("retired ID-only command rejected", path,
             {"expectedRevision": saved["revision"], "declared": True, "apiEndpointIds": []},
             "PUT", (400,))
        call("resource definition cannot inject business permission", f"/sys/menus/{owner}",
             {"definition": definition, "requirements": {"expectedRevision": "0", "values": []}},
             "PUT", (400,))
        current = call("read preserved business permission", reqpath)
        assert len(current["values"]) == 1 and int(current["values"][0]["requiredPermissionId"]) == int(update_id)
        call("business action removal cannot break current-action relation", reqpath,
             {"expectedRevision": current["revision"], "values": []}, "PUT", (409,))
        assert_same("rejected permission reference change is atomic", current,
                    call("read business permission after rejection", reqpath))
        independent = configure(owner, desired + [relation(20056, "AUXILIARY_READ", "INDEPENDENT_ACTION", "platform:demo:usage:read")])
        assert all(row["validationStatus"] == "VALID" for row in independent["links"])
        catalog = call("read role composition with independent prerequisite", "/sys/roles/1040/navigation-grants")
        node = next(row for row in catalog["nodes"] if row["key"] == f"MENU:{owner}")
        assert int(update_id) in [int(value) for value in node["ownPermissionIds"]]
        assert int(update_id) not in [int(value) for value in node["independentPermissionIds"]]
        assert node["independentPermissionIds"], "Independent view must remain an explicit prerequisite"
        events.append({"check": "independent prerequisite remains independently authorized", "passed": True})
    # No role mutation was issued. Grant selection/source identity remains unchanged.
    after = call("role source after resource-only writes", "/sys/roles/1040/navigation-grants")
    for key in ("selectedKeys", "businessPermissionIds", "revision", "businessRevision"):
        if key in baseline:
            assert_same(f"role {key} unchanged", sorted(baseline[key]) if isinstance(baseline[key], list) else baseline[key], sorted(after[key]) if isinstance(after[key], list) else after[key])
except Exception as failure:
    events.append({"check":"contract assertion", "passed":False,"error":str(failure)})
    raise
finally:
    for owner in reversed(created):
        path = f"/sys/menus/{owner}"
        try:
            state = call("cleanup read relation", path + "/api-dependencies")
            call("cleanup detach test relations", path + "/api-dependencies",
                 {"expectedRevision": state["revision"], "declared": True, "links": []}, "PUT", (204,))
            state = call("cleanup read business requirements", path + "/requirements")
            call("cleanup clear test requirements", path + "/requirements",
                 {"expectedRevision": state["revision"], "values": []}, "PUT", (204,))
            call("cleanup delete test resource", path, method="DELETE", expected=(204,))
        except Exception as error:
            events.append({"check": "cleanup failed", "resource": owner, "passed": False, "error": str(error)})
    (HERE / "live-contract.json").write_text(json.dumps(events, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps({"checks": len(events), "failed": [item for item in events if not item["passed"]]}, ensure_ascii=False))
    if any(not item["passed"] for item in events):
        raise SystemExit(1)
