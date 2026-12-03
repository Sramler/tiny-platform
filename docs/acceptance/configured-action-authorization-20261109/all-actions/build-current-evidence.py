#!/usr/bin/env python3
"""Offline evidence index: route observations are never full authorization acceptance.

Historical source files are read only. Command and scope ambiguity remain unresolved;
the response's body/command/status cannot manufacture missing request evidence.
Run with --extra-sources FILE to append an explicitly reviewed source manifest.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
from pathlib import Path
import re
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[4]
BASE = Path(__file__).resolve().parent
CURRENT = BASE.parent.relative_to(ROOT).as_posix()
OLD = "docs/acceptance/authorization-product-review-20261105/all-actions"
METHODS = {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"}


def load(path):
    return json.loads(path.read_text())


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def candidates(value, pointer="$", inherited_scope=None):
    """Walk request event envelopes, never response payloads or ProblemDetail bodies."""
    if isinstance(value, list):
        for i, item in enumerate(value):
            yield from candidates(item, f"{pointer}[{i}]", inherited_scope)
    elif isinstance(value, dict):
        scope = value.get("scopeType", value.get("scope", inherited_scope))
        if scope not in {"PLATFORM", "TENANT"}:
            scope = inherited_scope
        status, path = value.get("status"), value.get("path", value.get("url"))
        if type(status) is int and 100 <= status <= 599 and isinstance(path, str):
            request = value.get("request") or {}
            if not isinstance(request, dict):
                request = {}
            request_body = value.get("requestBody") or request.get("body") or {}
            # No fallback to result.command/body.command: these are response data.
            command = value.get("requestCommand")
            if isinstance(request_body, dict):
                command = request_body.get("command", request_body.get("commandKey", command))
            yield {"pointer": pointer, "method": value.get("method"),
                   "path": urlsplit(path).path, "status": status, "scope": scope,
                   "requestCommand": command}
            return
        for key, item in value.items():
            if key not in {"result", "body", "response", "error", "definitions", "request", "requestBody"}:
                yield from candidates(item, f"{pointer}.{key}", scope)


class Routes:
    def __init__(self, snapshot):
        operations = {x["point"]: x["action"] for x in snapshot if x.get("type") == "operation"}
        commands = defaultdict(list)
        for item in snapshot:
            if item.get("type") == "executionCommand":
                commands[item["binding"]].append(item)
        self.routes = []
        for binding in snapshot:
            if binding.get("type") != "binding":
                continue
            variables = json.loads(binding.get("variables") or "{}")
            parts, end, literals = [], 0, 0
            for match in re.finditer(r"\{([^}]+)\}", binding["path"]):
                literal = binding["path"][end:match.start()]
                literals += len(literal)
                parts.append(re.escape(literal))
                kind = variables.get(match.group(1), "")
                parts.append(r"[1-9][0-9]*" if kind == "POSITIVE_LONG" else r"[^/]+")
                end = match.end()
            parts.append(re.escape(binding["path"][end:]))
            literals += len(binding["path"][end:])
            scopes = ["PLATFORM", "TENANT"] if binding["scope"] == "PLATFORM_OR_TENANT" else [binding["scope"]]
            for scope in scopes:
                key = "platformPoint" if scope == "PLATFORM" else "tenantPoint"
                for command in commands[binding["id"]] or [None]:
                    point = (command or binding).get(key)
                    if not point:
                        continue
                    if point not in operations:
                        raise ValueError(f"Unknown execution point: {point}")
                    self.routes.append({"bindingId": binding["id"], "scope": scope,
                        "method": binding["method"], "template": binding["path"],
                        "pattern": re.compile("^" + "".join(parts) + "$"), "specificity": literals,
                        "command": command["command"] if command else None,
                        "point": point, "action": operations[point]})

    def resolve(self, event, declared_scope=None):
        if event["method"] not in METHODS:
            return "MISSING_REQUEST_METHOD", []
        if declared_scope and event.get("scope") and declared_scope != event["scope"]:
            return "SCOPE_EVIDENCE_CONFLICT", []
        matched = [r for r in self.routes if r["method"] == event["method"] and r["pattern"].fullmatch(event["path"])]
        if not matched:
            return "NO_CURRENT_BINDING", []
        specificity = max(r["specificity"] for r in matched)
        matched = [r for r in matched if r["specificity"] == specificity]
        scope = event.get("scope") or declared_scope
        if scope:
            matched = [r for r in matched if r["scope"] == scope]
            if not matched:
                return "SCOPE_NOT_BOUND", []
        if len({r["scope"] for r in matched}) > 1:
            return "SCOPE_AMBIGUOUS", self.public(matched)
        if any(r["command"] for r in matched):
            command = event.get("requestCommand")
            if not command:
                return "REQUEST_COMMAND_MISSING", self.public(matched)
            matched = [r for r in matched if r["command"] == command]
            if not matched:
                return "REQUEST_COMMAND_NOT_BOUND", []
        if len({(r["bindingId"], r["point"], r["action"]) for r in matched}) != 1:
            return "EXECUTION_AMBIGUOUS", self.public(matched)
        return "ATTRIBUTED_HTTP_RESPONSE_ONLY", self.public(matched)

    @staticmethod
    def public(rows):
        keys = ("bindingId", "scope", "method", "template", "command", "point", "action")
        return [{key: row[key] for key in keys} for row in rows]


def source_manifest(extra=()):
    """Old ledger supplies paths only; all its old attribution/verdicts are discarded."""
    old_ledger = load(ROOT / OLD / "current-evidence-matrix.json")
    paths = {e["file"] for row in old_ledger["actions"]
             for key in ("currentHttp", "historicalHttp", "scopeAmbiguousHttp") for e in row.get(key, [])}
    platform = {"restricted-fields-evidence.json", "restricted-fields-3c9ab3af18-journal.json",
                "dictionary-current-bb280d3c54b6.json", "final-restart-http.json"}
    sources = [{"file": file, "period": "HISTORICAL", "scope": "PLATFORM" if Path(file).name in platform else None,
                "scopeEvidence": "Reviewed source session" if Path(file).name in platform else "Not established by prior index"}
               for file in sorted(paths)]
    for file in sorted((ROOT / OLD).glob("scheduling-scoped-*.json")):
        sources.append({"file": file.relative_to(ROOT).as_posix(), "period": "HISTORICAL", "scope": "PLATFORM",
                        "scopeEvidence": "Dedicated platform scheduling roles and explicit sourceBaseline in lifecycle journals"})
    sources.append({"file": f"{OLD}/scheduling-first-dispatch.json", "period": "HISTORICAL", "scope": "PLATFORM",
                    "scopeEvidence": "Reviewed platform scheduling preparation; initial failed dispatch remains a failure observation"})
    for name in ("restricted-carrier-20261109064754_eb1400-journal.json",
                 "restricted-api-20261109070705_27c978-journal.json", "negative-and-restoration.json",
                 "online-reads.json", "identity-edit-read-investigation.json", "association-negative.json"):
        sources.append({"file": f"{CURRENT}/{name}", "period": "CURRENT_20261109", "scope": "PLATFORM",
                        "scopeEvidence": "Reviewed Nov9 platform session/lifecycle; missing method is never inferred"})
    workflow_proof = BASE / "workflow-content-after-proof.json"
    sources.append({"file": f"{CURRENT}/all-actions/workflow-content-live.json", "period": "HISTORICAL", "scope": "PLATFORM",
                    "supersededBy": f"{CURRENT}/all-actions/workflow-content-post-fix-live.json",
                    "scopeEvidence": "Each request records authenticated actor 1481/3289 and PLATFORM scope with activeTenantId null",
                    "corroboration": {"file": workflow_proof.relative_to(ROOT).as_posix(), "sha256": digest(workflow_proof),
                                      "allChecksPassed": load(workflow_proof)["allChecksPassed"],
                                      "boundary": "Pre-fix run retained as historical evidence. Four HTTP records corroborate these same four requests; do not count twice. Two ALLOW PDP decisions; reviewer 403 lacked source-stage audit, not a final PDP DENY. No object-scope/revocation/UI proof."}})
    workflow_post_fix = BASE / "workflow-content-post-fix-after-proof.json"
    post_fix_proof = load(workflow_post_fix)
    source_audits = [r for r in post_fix_proof["rows"] if r.get("eventType") == "PBAC_SOURCE_PRECONDITION"]
    sources.append({"file": f"{CURRENT}/all-actions/workflow-content-post-fix-live.json", "period": "CURRENT_20261109", "scope": "PLATFORM",
                    "scopeEvidence": "Post-fix backend 44911; each request verifies authenticated actor 1481/3289, PLATFORM and activeTenantId null",
                    "corroboration": {"file": workflow_post_fix.relative_to(ROOT).as_posix(), "sha256": digest(workflow_post_fix),
                                      "allChecksPassed": post_fix_proof["allChecksPassed"],
                                      "sourceAuditIds": [r["id"] for r in source_audits],
                                      "sourceAuditsBeforeObjectDecision": all(r["detail"].get("objectDecisionStarted") is False for r in source_audits),
                                      "boundary": post_fix_proof["auditBoundary"] + " Corroborating HTTP rows are not counted again."}})
    sources.extend(extra)
    by_file = {}
    for source in sources:
        if source["period"] not in {"HISTORICAL", "CURRENT_20261109"} or source.get("scope") not in {None, "PLATFORM", "TENANT"}:
            raise ValueError("Explicit source period/scope required")
        file = source["file"]
        if file in by_file and by_file[file] != source:
            raise ValueError(f"Conflicting source descriptors: {file}")
        by_file[file] = source
    return list(by_file.values())


def restricted_scenario(journal, ui, root, name, kind):
    events = journal["events"]
    by_name = {e.get("event"): (i, e) for i, e in enumerate(events)}
    prefix = "api-" if kind == "api-endpoint" else ""
    required = {f"{prefix}edit-only-boundary": {"independentView": 403, "inRangeEditRead": 200, "outOfRangeEditRead": 403},
                f"{prefix}old-session-revocation": {"authenticatedCurrent": 200, "editRead": 403,
                    "editSave": 403, "independentView": 200, "outOfRangeView": 403},
                "acceptance": {"status": "passed"}, "cleanup": {"status": "complete"},
                "role-retired": {"authorizationCleared": True}}
    save = "api-title-save-and-rejection" if kind == "api-endpoint" else "in-range-save-and-out-of-range-rollback"
    required[save] = {"inRangeSave": 204, "outOfRangeSave": 403}
    if kind == "api-endpoint":
        required.update({"existing-api-restored": {"allDefinitionFieldsMatch": True},
                         "control-api-unchanged": {"allDefinitionFieldsMatch": True}})
    errors = []
    for event, values in required.items():
        actual = by_name.get(event, (-1, {}))[1]
        if any(actual.get(key) != expected for key, expected in values.items()):
            errors.append("Missing/mismatching assertion: " + event)
    if journal.get("cleanupErrors") or journal.get("unknownOutcomes") or journal.get("pendingRequests") or journal.get("inflight"):
        errors.append("Lifecycle has incomplete cleanup or unknown requests")
    if ui.get("actorId") != journal["userId"] or ui.get("roleId") != journal["roleId"]:
        errors.append("UI and HTTP subjects differ")
    target_a, target_b = journal["targetIds"]["A"], journal["targetIds"]["B"]
    ui_targets = ui["targets"]
    if sorted(ui_targets.values()) != sorted([target_a, target_b]) or ui["save"].get("target") != target_a:
        errors.append("UI and HTTP targets differ")
    after = ui.get("afterRevocation", {})
    if ui["save"].get("status") != 204 or ui["readBack"].get("status") != 200 or any(
            after.get(k) != v for k, v in {"editButtons": 0, "viewDrawer": 1, "current": 200, "view": 200, "edit": 403}.items()):
        errors.append("UI assertions incomplete")
    screenshots = [{"path": p, "exists": (root / p).is_file(),
                    "sha256": digest(root / p) if (root / p).is_file() else None} for p in ui.get("screenshots", [])]
    if len(screenshots) != 2 or not all(x["exists"] for x in screenshots):
        errors.append("UI screenshots missing")
    endpoint = "/sys/api-endpoints" if kind == "api-endpoint" else "/sys/ui-actions"
    # Explicit journal HTTP assertions prevent aggregate labels from standing alone.
    requests = {(e.get("method"), e.get("path"), e.get("status")) for e in events if e.get("event") == "http"}
    for item in [("GET", f"{endpoint}/{target_a}/edit", 200), ("GET", f"{endpoint}/{target_a}", 403),
                 ("GET", f"{endpoint}/{target_b}/edit", 403), ("PUT", f"{endpoint}/{target_a}", 204),
                 ("PUT", f"{endpoint}/{target_b}", 403), ("GET", f"{endpoint}/{target_a}/edit", 403),
                 ("PUT", f"{endpoint}/{target_a}", 403), ("GET", f"{endpoint}/{target_a}", 200)]:
        if item not in requests:
            errors.append("HTTP assertion missing: " + str(item))
    return {"id": name, "status": "SCENARIO_VERIFIED_LIMITED_SCOPE" if not errors else "EVIDENCE_INCOMPLETE",
            "scope": "PLATFORM", "actorId": journal["userId"], "roleId": journal["roleId"], "targets": journal["targetIds"],
            "actions": [f"access:{kind}:edit", f"access:{kind}:view"],
            "coveredRoutes": [f"GET {endpoint}/{{id}}/edit", f"PUT {endpoint}/{{id}}", f"GET {endpoint}/{{id}}"],
            "assertionPointers": {key: f"$.events[{by_name[key][0]}]" for key in required if key in by_name},
            "screenshots": screenshots, "errors": errors,
            "boundary": "These dedicated subjects and exact object IDs; current same-cookie edit revocation with independent view preserved. Not every condition, TENANT scope, API dependency mutation, or concurrent commit race."}


def scenario_sources():
    definitions = [("ui-action", "restricted-carrier-20261109064754_eb1400-journal.json", "restricted-ui-evidence.json"),
                   ("api-endpoint", "restricted-api-20261109070705_27c978-journal.json", "restricted-api-ui-evidence.json")]
    result = []
    for kind, journal_name, ui_name in definitions:
        journal_file, ui_file = ROOT / CURRENT / journal_name, ROOT / CURRENT / ui_name
        scenario = restricted_scenario(load(journal_file), load(ui_file), ROOT, f"restricted-{kind}-20261109", kind)
        scenario.update(journal=journal_file.relative_to(ROOT).as_posix(), journalSha256=digest(journal_file),
                        uiEvidence=ui_file.relative_to(ROOT).as_posix(), uiEvidenceSha256=digest(ui_file))
        result.append(scenario)
    return result


def scheduling_history():
    file = ROOT / OLD / "scheduling-final-readback.json"
    entries = []
    for i, row in enumerate(load(file)):
        instance = row.get("result", {}).get("instance", {})
        entries.append({"pointer": f"$[{i}].result.instance", "instanceId": instance.get("id", row.get("id")),
                        "taskId": instance.get("taskId"), "executor": instance.get("executor"), "status": instance.get("status")})
    return {"file": file.relative_to(ROOT).as_posix(), "sha256": digest(file), "period": "HISTORICAL",
            "instances": entries, "statuses": dict(Counter(e["status"] for e in entries)),
            "status": "PARTIAL_HISTORICAL_EXECUTION_NOT_FULL_AUTHORIZATION_CLOSURE",
            "boundary": "Four modes were dispatched. Historical final readback still has RUNNING instances. A worker SUCCESS is not a per-point authorization or revocation proof; disabled-task 403 is not scoped-denial/old-session revocation proof."}


def current_scheduling_state():
    file = BASE / "scheduling-pending-current-read.json"
    if not file.is_file():
        return {"status": "NOT_READ"}
    state = load(file)
    return {"file": file.relative_to(ROOT).as_posix(), "sha256": digest(file),
            "sampledAt": state["sampledAt"], "readOnly": state["mode"] == "read-only",
            "instances": [{key: row[key] for key in ("id", "task_id", "status", "execution_active", "error_message")}
                          for row in state["instances"]],
            "handlers": [{key: row[key] for key in ("instance_id", "handler_id", "phase", "local_exited", "consumed", "reconcile_state", "reconcile_attempts")}
                         for row in state["handlers"]],
            "dedicatedTasks": len(state["test_tasks"]),
            "allDedicatedTasksDisabled": all(row["enabled"] == "0" and row["auto_schedule_enabled"] == "0" for row in state["test_tasks"]),
            "boundary": "Current persisted state, not a new dispatch or authorization test. 924 is now CANCELLED; 916/920 remain RUNNING despite handler SUCCESS. Historical JSON is unchanged."}


def build(extra=()):
    matrix, snapshot = load(BASE / "matrix.json"), load(BASE / "snapshot.json")
    routes = Routes(snapshot)
    actual_points = {x["point"]: x["action"] for x in snapshot if x.get("type") == "operation"}
    matrix_points = {point: row["action"] for row in matrix for point in row["executionPoints"]}
    if actual_points != matrix_points or len(matrix_points) != sum(len(row["executionPoints"]) for row in matrix):
        raise ValueError("Current matrix and execution-point snapshot differ")
    rows = {r["action"]: {k: r[k] for k in ("action", "resource", "classification", "executionPoints", "httpBindings")} for r in matrix}
    for row in rows.values():
        row.update(currentHttp=[], historicalHttp=[], scenarioIds=[], closure="NOT_FULLY_ACCEPTED")
    source_proofs, unresolved, observations = [], [], 0
    for source in source_manifest(extra):
        file = ROOT / source["file"]
        if not file.is_file():
            raise ValueError("Missing evidence source: " + source["file"])
        source_proofs.append({**source, "sha256": digest(file)})
        for event in candidates(load(file)):
            observations += 1
            status, matched = routes.resolve(event, source.get("scope"))
            record = {"file": source["file"], "period": source["period"], **event,
                      "attribution": status, "matched": matched,
                      "proof": "HTTP_RESPONSE_OBSERVATION_NOT_FULL_AUTHORIZATION_OR_INTERNAL_EXECUTION_PROOF"}
            if status != "ATTRIBUTED_HTTP_RESPONSE_ONLY":
                unresolved.append(record)
                continue
            match = matched[0]
            record["scope"] = match["scope"]
            if match["action"] not in rows:
                raise ValueError("Current matrix omits registered action " + match["action"])
            category = "currentHttp" if source["period"] == "CURRENT_20261109" else "historicalHttp"
            rows[match["action"]][category].append(record)
    scenarios = scenario_sources()
    for scenario in scenarios:
        for action in scenario["actions"]:
            rows[action]["scenarioIds"].append(scenario["id"])
    for row in rows.values():
        row["currentSuccessfulResponseCount"] = sum(200 <= x["status"] < 300 for x in row["currentHttp"])
        row["currentRejectedResponseCount"] = sum(x["status"] in {403, 409, 428} for x in row["currentHttp"])
        observed_points = {x["matched"][0]["point"] for x in row["currentHttp"] if 200 <= x["status"] < 300}
        row["pointsWithoutCurrentSuccessfulHttp"] = sorted(set(row["executionPoints"]) - observed_points)
        observed_bindings = {(x["scope"], x["method"], re.sub(r"\{[^}]+\}", "{}", x["matched"][0]["template"]), x["matched"][0]["point"])
                             for x in row["currentHttp"] if 200 <= x["status"] < 300}
        row["bindingsWithoutCurrentSuccessfulHttp"] = [b for b in row["httpBindings"] if tuple(b) not in observed_bindings]
        row["unproven"] = ["All configured object/field boundaries and explicit-deny cases",
                           "All applicable scopes, execution points and required API variants",
                           "Concurrent revoke/commit and prepared-command invalidation beyond referenced scenarios"]
    summary = {"actions": len(rows), "executionPoints": sum(len(r["executionPoints"]) for r in rows.values()),
               "sourceFiles": len(source_proofs), "responseCandidates": observations,
               "attributedCurrentResponses": sum(len(r["currentHttp"]) for r in rows.values()),
               "attributedHistoricalResponses": sum(len(r["historicalHttp"]) for r in rows.values()),
               "unresolvedResponses": len(unresolved),
               "unresolvedReasons": dict(Counter(e["attribution"] for e in unresolved)),
               "actionsWithCurrentSuccessfulHttp": sum(bool(r["currentSuccessfulResponseCount"]) for r in rows.values()),
               "actionsWithCurrentRejectedHttp": sum(bool(r["currentRejectedResponseCount"]) for r in rows.values()),
               "currentSuccessfulExecutionPointsObserved": len({e["matched"][0]["point"] for r in rows.values() for e in r["currentHttp"] if 200 <= e["status"] < 300}),
               "limitedScenariosVerified": sum(s["status"] == "SCENARIO_VERIFIED_LIMITED_SCOPE" for s in scenarios),
               "fullyAcceptedActions": 0,
               "warning": "Counts are observations, not pass coverage. Shared commands require request command evidence, both scopes require actual scope proof, status-only records are not HTTP requests. Historical observations are not current reruns."}
    return {"schemaVersion": 1, "summary": summary,
            "structure": {"matrix": str((BASE / "matrix.json").relative_to(ROOT)), "matrixSha256": digest(BASE / "matrix.json"),
                          "snapshot": str((BASE / "snapshot.json").relative_to(ROOT)), "snapshotSha256": digest(BASE / "snapshot.json")},
            "sources": source_proofs, "scenarios": scenarios, "historicalScheduling": scheduling_history(),
            "currentSchedulingState": current_scheduling_state(),
            "actions": list(rows.values()), "unresolved": unresolved}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--extra-sources", type=Path, help="JSON list of explicit file/period/scope/scopeEvidence descriptors")
    args = parser.parse_args()
    result = build(load(args.extra_sources) if args.extra_sources else [])
    (BASE / "current-evidence-index.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    (BASE / "evidence-summary.json").write_text(json.dumps(result["summary"], ensure_ascii=False, indent=2) + "\n")
    header = "action\tclassification\tcurrentSuccessResponses\tcurrentRejectedResponses\thistoricalResponses\tscenarios\tclosure\n"
    lines = ["\t".join(map(str, [r["action"], r["classification"], r["currentSuccessfulResponseCount"],
              r["currentRejectedResponseCount"], len(r["historicalHttp"]), ",".join(r["scenarioIds"]), r["closure"]]))
             for r in result["actions"]]
    (BASE / "current-evidence-index.tsv").write_text(header + "\n".join(lines) + "\n")
    print(json.dumps(result["summary"], ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
