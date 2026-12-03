"""Offline attribution guards. No HTTP client, credentials, database or live mutation."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location("current_evidence", Path(__file__).with_name("build-current-evidence.py"))
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


def operation(point, action):
    return {"type": "operation", "point": point, "action": action}


def binding(id=1, path="/objects/{id}", scope="PLATFORM_OR_TENANT", point="read", method="GET"):
    return {"type": "binding", "id": id, "path": path, "method": method, "scope": scope,
            "variables": '{"id":"POSITIVE_LONG"}', "platformPoint": point, "tenantPoint": point}


def event(method="GET", path="/objects/1", **extra):
    return {"method": method, "path": path, "status": 200, **extra}


class AttributionTest(unittest.TestCase):
    def test_same_action_in_both_scopes_is_still_ambiguous(self):
        routes = module.Routes([operation("read", "object:definition:read"), binding()])
        status, matches = routes.resolve(event())
        self.assertEqual("SCOPE_AMBIGUOUS", status)
        self.assertEqual({"PLATFORM", "TENANT"}, {m["scope"] for m in matches})

    def test_explicit_scope_resolves_only_one_scope(self):
        routes = module.Routes([operation("read", "object:definition:read"), binding()])
        status, matches = routes.resolve(event(), "PLATFORM")
        self.assertEqual("ATTRIBUTED_HTTP_RESPONSE_ONLY", status)
        self.assertEqual(["PLATFORM"], [m["scope"] for m in matches])

    def test_conflicting_scope_evidence_is_not_silently_overwritten(self):
        routes = module.Routes([operation("read", "object:definition:read"), binding()])
        self.assertEqual("SCOPE_EVIDENCE_CONFLICT", routes.resolve(event(scope="TENANT"), "PLATFORM")[0])

    def command_routes(self):
        rows = [binding(path="/objects/{id}/control", method="POST", point="pause")]
        for command in ("PAUSE", "RESUME", "TERMINATE"):
            rows += [operation(command.lower(), "object:control:" + command.lower()),
                     {"type": "executionCommand", "binding": 1, "command": command,
                      "platformPoint": command.lower(), "tenantPoint": command.lower()}]
        return module.Routes(rows)

    def test_missing_command_does_not_credit_default_pause_or_all_commands(self):
        status, matches = self.command_routes().resolve(event("POST", "/objects/1/control"), "PLATFORM")
        self.assertEqual("REQUEST_COMMAND_MISSING", status)
        self.assertEqual(3, len(matches))

    def test_explicit_request_command_credits_only_actual_command(self):
        status, matches = self.command_routes().resolve(event("POST", "/objects/1/control", requestCommand="RESUME"), "PLATFORM")
        self.assertEqual("ATTRIBUTED_HTTP_RESPONSE_ONLY", status)
        self.assertEqual(["resume"], [m["point"] for m in matches])

    def test_response_command_cannot_forge_request_selector(self):
        events = list(module.candidates({"method": "POST", "path": "/objects/1/control", "status": 200,
                                        "result": {"command": "PAUSE"}, "body": {"command": "PAUSE"}}))
        status, _ = self.command_routes().resolve(events[0], "PLATFORM")
        self.assertEqual("REQUEST_COMMAND_MISSING", status)

    def test_request_body_command_can_resolve(self):
        e = list(module.candidates({"method": "POST", "path": "/objects/1/control", "status": 403,
                                    "requestBody": {"command": "TERMINATE"}}))[0]
        status, matches = self.command_routes().resolve(e, "PLATFORM")
        self.assertEqual("ATTRIBUTED_HTTP_RESPONSE_ONLY", status)
        self.assertEqual("terminate", matches[0]["point"])
        self.assertEqual(403, e["status"])

    def test_static_path_not_misclassified_as_object(self):
        generic = binding()
        generic["variables"] = "{}"
        routes = module.Routes([operation("read", "object:definition:read"), operation("count", "object:definition:count"),
                                generic, binding(id=2, path="/objects/count", point="count")])
        _, matches = routes.resolve(event(path="/objects/count"), "PLATFORM")
        self.assertEqual(["count"], [m["point"] for m in matches])

    def test_numeric_template_and_missing_method_fail_closed(self):
        routes = module.Routes([operation("read", "object:definition:read"), binding()])
        self.assertEqual("NO_CURRENT_BINDING", routes.resolve(event(path="/objects/not-an-id"), "PLATFORM")[0])
        self.assertEqual("MISSING_REQUEST_METHOD", routes.resolve(event(method=None), "PLATFORM")[0])

    def test_result_problem_detail_not_counted_twice(self):
        result = list(module.candidates({"events": [{"method": "GET", "path": "/objects/1", "status": 403,
                                                     "result": {"method": "GET", "path": "/objects/1", "status": 403}}]}))
        self.assertEqual(1, len(result))
        self.assertEqual("$.events[0]", result[0]["pointer"])

    def test_status_only_poll_is_not_http_evidence(self):
        self.assertEqual([], list(module.candidates({"pollInstance": "914", "status": 200,
                                                     "result": {"path": "/scheduling/instance/914", "status": 200}})))

    def test_actual_current_structure_and_scenarios_remain_partial(self):
        result = module.build()
        self.assertEqual(409, result["summary"]["actions"])
        self.assertEqual(523, result["summary"]["executionPoints"])
        self.assertEqual(0, result["summary"]["fullyAcceptedActions"])
        self.assertTrue(all(r["closure"] == "NOT_FULLY_ACCEPTED" for r in result["actions"]))
        self.assertEqual(2, result["summary"]["limitedScenariosVerified"])
        ui = next(r for r in result["actions"] if r["action"] == "access:ui-action:edit")
        self.assertTrue(any(b[0] == "TENANT" for b in ui["bindingsWithoutCurrentSuccessfulHttp"]))
        self.assertTrue(any(b[0] == "PLATFORM" and b[1] == "PUT" and b[2].endswith("/api-dependencies")
                            for b in ui["bindingsWithoutCurrentSuccessfulHttp"]))
        files = [s["file"] for s in result["sources"]]
        self.assertEqual(len(files), len(set(files)))
        for action in ("workflow:content:validate", "workflow:content:normalize"):
            row = next(r for r in result["actions"] if r["action"] == action)
            self.assertEqual(2, len(row["currentHttp"]))
            self.assertTrue(all(e["file"].endswith("workflow-content-post-fix-live.json") for e in row["currentHttp"]))
            self.assertEqual([200, 403], [e["status"] for e in row["currentHttp"]])
            self.assertEqual(2, sum(e["file"].endswith("workflow-content-live.json") for e in row["historicalHttp"]))


if __name__ == "__main__":
    unittest.main()
