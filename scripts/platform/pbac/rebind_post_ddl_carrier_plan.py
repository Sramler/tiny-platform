"""Digest-bound post-DDL reconciliation; never creates role grants or URI aliases."""
import copy,hashlib,json,os
from authority_snapshot import digest
from carrier_formula import carrier_scope

def rebind(original_capture,original_plan,current_capture,catalog,http):
    old=original_capture["relations"]; current=current_capture["relations"]
    actions={op["action"] for op in catalog["operations"]}
    old_permissions={p["id"]:p for p in old["permission"]}; permissions={p["id"]:p for p in current["permission"]}
    result=[]; preserved=[]; unresolved=[]
    http_bindings={(e["method"],e["template"]):e for e in http["entries"]}
    indexes={}
    identities={"api_endpoint":("resource_level","tenant_id","method","uri"),"ui_action":("resource_level","tenant_id","action_key"),"menu":("resource_level","tenant_id","path")}
    for table,fields in identities.items():
        indexes[table]={tuple(c.get(k) for k in fields):c for c in old[table]}
    reviews={}
    for item in original_plan["carrierTargets"]:
        reviews[(item["carrierNamespace"],item["carrierId"],old_permissions[item["sourcePermissionId"]]["permission_code"])]=item
    for table,fields in identities.items():
        for carrier in current[table]:
            if not carrier["enabled"]: continue
            clauses=[q for q in current[table+"_permission_requirement"] if q[table+"_id"]==carrier["id"]]
            if not clauses and carrier.get("required_permission_id") is not None:
                clauses=[dict(permission_id=carrier["required_permission_id"],requirement_group=0,negated=False,sort_order=0)]
            if not clauses: continue
            if any(q["permission_id"] not in permissions for q in clauses):
                unresolved.append(dict(namespace=table,id=carrier["id"],reason="CURRENT_PERMISSION_DEFINITION_MISSING"));continue
            native=all(permissions[q["permission_id"]]["permission_code"] in actions for q in clauses)
            old_carrier=indexes[table].get(tuple(carrier.get(k) for k in fields))
            if native and table=="api_endpoint":
                entry=http_bindings.get((carrier["method"],carrier["uri"]))
                binding=None if entry is None else entry.get("byScope",{}).get(carrier_scope(carrier))
                formula_actions={permissions[q["permission_id"]]["permission_code"] for q in clauses}
                if binding is None:
                    if entry is not None and entry.get("protocolClassification")=="PBAC_BUSINESS_ENTRY":
                        proof=digest(dict(kind="RETIRE_UNSUPPORTED_EXPLICIT_SCOPE_CARRIER",currentCaptureSha256=digest(current_capture),runtimeSha256=digest(http),carrier=carrier,originalRequirements=clauses,scope=carrier_scope(carrier)))
                        for pid in sorted({q["permission_id"] for q in clauses}):
                            result.append(dict(carrierNamespace=table,carrierId=carrier["id"],sourcePermissionId=pid,targetActions=[],semanticEvidenceSha256=proof))
                        continue
                    unresolved.append(dict(namespace=table,id=carrier["id"],reason="NATIVE_DEFINITION_NOT_CURRENT_EXACT_SCOPE_HTTP_BINDING"));continue
                if binding["action"] not in formula_actions:
                    unresolved.append(dict(namespace=table,id=carrier["id"],reason="CURRENT_NATIVE_FORMULA_DIFFERS_CODE_OWNED_BINDING"));continue
            if native:
                proof=digest(dict(kind="PRESERVE_FORWARD_NATIVE_DECLARATION",identity={k:carrier.get(k) for k in fields},currentCarrier=carrier,requirements=clauses,currentCaptureSha256=digest(current_capture),catalogSha256=digest(catalog),httpSha256=digest(http)))
                for pid in sorted({q["permission_id"] for q in clauses}):
                    result.append(dict(carrierNamespace=table,carrierId=carrier["id"],sourcePermissionId=pid,targetActions=[permissions[pid]["permission_code"]],semanticEvidenceSha256=proof))
                preserved.append(dict(namespace=table,id=carrier["id"],identity={k:carrier.get(k) for k in fields},requirementsSha256=digest(clauses),originalAuditCarrierId=None if old_carrier is None else old_carrier["id"],roleGrantCreated=False))
                continue
            missing=False
            for pid in sorted({q["permission_id"] for q in clauses}):
                code=permissions[pid]["permission_code"]
                review=None if old_carrier is None else reviews.get((table,old_carrier["id"],code))
                if review is None:
                    entry=http_bindings.get((carrier.get("method"),carrier.get("uri"))) if table=="api_endpoint" else None
                    binding=None if entry is None else entry.get("byScope",{}).get(carrier_scope(carrier))
                    single_original=len({q["permission_id"] for q in clauses})==1
                    if table=="api_endpoint" and binding is not None and single_original:
                        proof=digest(dict(kind="CODE_OWNED_NATIVE_HTTP_CARRIER_DECLARATION",binding=binding,currentCarrier=carrier,originalRequirements=clauses,currentCaptureSha256=digest(current_capture),runtimeSha256=digest(http),roleGrantCreated=False))
                        result.append(dict(carrierNamespace=table,carrierId=carrier["id"],sourcePermissionId=pid,targetActions=[binding["action"]],semanticEvidenceSha256=proof));continue
                    if table=="api_endpoint" and entry is None and carrier["uri"].split("/")[1] in {"sys","scheduling","process","dict","platform","console","demo","export"}:
                        proof=digest(dict(kind="RETIRE_NO_CURRENT_EXACT_HANDLER",carrier=carrier,originalRequirements=clauses,currentCaptureSha256=digest(current_capture),runtimeSha256=digest(http),protocolExcluded=True))
                        result.append(dict(carrierNamespace=table,carrierId=carrier["id"],sourcePermissionId=pid,targetActions=[],semanticEvidenceSha256=proof));continue
                    unresolved.append(dict(namespace=table,id=carrier["id"],reason="CURRENT_NON_NATIVE_FORMULA_REQUIRES_EXACT_REVIEW"));missing=True;continue
                item=copy.deepcopy(review);item.update(carrierId=carrier["id"],sourcePermissionId=pid)
                item["semanticEvidenceSha256"]=digest(dict(originalSemanticEvidenceSha256=review["semanticEvidenceSha256"],originalCaptureSha256=digest(original_capture),currentCaptureSha256=digest(current_capture),currentCarrier=carrier,currentRequirements=clauses))
                result.append(item)
    return dict(schemaVersion=1,applyAllowed=False,originalCaptureSha256=digest(original_capture),currentCaptureSha256=digest(current_capture),catalogSha256=digest(catalog),httpSha256=digest(http),carrierTargets=result,preservedNativeDeclarations=preserved,unresolved=unresolved,authenticationProtocolRuntime=dict(snapshot=http,sha256=digest(http)),roleGrantCreated=False)
