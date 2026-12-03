"""Offline regression of action attribution; never connects to a database."""
import copy
import importlib.util
import json
import pathlib
import subprocess
import sys
import tempfile
import unittest

SCRIPT = pathlib.Path(__file__).with_name("collect-action-closure.py")
SPEC = importlib.util.spec_from_file_location("collect_action_closure", SCRIPT)
CENSUS = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CENSUS)


def snapshot():
    rows = [
        {"type": "capture", "database": "synthetic"},
        {"type": "binding", "id": 1, "method": "POST", "path": "/runs/{id}/control", "scope": "PLATFORM_OR_TENANT",
         "platformPoint": "platform.pause", "tenantPoint": "tenant.pause"},
    ]
    for command in ("pause", "resume", "terminate"):
        rows.append({"type": "executionCommand", "binding": 1, "command": command.upper(),
                     "platformPoint": "platform." + command, "tenantPoint": "tenant." + command})
        for scope in ("platform", "tenant"):
            action = scope + ":run:" + command
            rows.extend([{"type": "operation", "point": scope + "." + command, "action": action, "resourceType": "run"},
                         {"type": "definition", "action": action, "resource": "run", "fields": None}])
    for index, scope in enumerate(("PLATFORM", "TENANT"), start=1):
        rows.extend([
            {"type": "ui", "id": index, "enabled": True, "scope": scope, "title": scope + " resume"},
            {"type": "api", "id": index, "enabled": True, "method": "POST", "path": "/runs/{runId}/control"},
            {"type": "edge", "kind": "UI_ACTION", "owner": index, "api": index, "selectedPoint": scope.lower() + ".resume"},
        ])
    return rows


class ActionClosureTest(unittest.TestCase):
    def result(self, rows):
        matrix, summary = CENSUS.analyze(rows)
        return {row["action"]: row for row in matrix}, summary

    def test_each_command_has_http_coverage_and_only_selected_branch_has_ui(self):
        matrix, summary = self.result(snapshot())
        self.assertEqual([], summary["relationIssues"])
        for scope in ("platform", "tenant"):
            for command in ("pause", "resume", "terminate"):
                row = matrix[f"{scope}:run:{command}"]
                self.assertEqual([(scope.upper(), "POST", "/runs/{}/control", f"{scope}.{command}")], row["httpBindings"])
                self.assertEqual(command == "resume", bool(row["linkedEnabledEntries"]))

    def test_missing_or_foreign_selection_does_not_fall_back_to_pause(self):
        for selected, expected in ((None, "MISSING_EXECUTION_SELECTION"), ("tenant.resume", "UNKNOWN_EXECUTION_SELECTION"),
                                   ("platform.other", "UNKNOWN_EXECUTION_SELECTION")):
            with self.subTest(selected=selected):
                rows = snapshot()
                next(row for row in rows if row["type"] == "edge")["selectedPoint"] = selected
                matrix, summary = self.result(rows)
                self.assertIn(expected, [error["kind"] for error in summary["relationIssues"]])
                self.assertFalse(any(row["linkedEnabledEntries"] for key, row in matrix.items() if key.startswith("platform:")))

    def test_ambiguous_command_or_point_invalidates_binding_without_parent_fallback(self):
        for field in ("command", "platformPoint"):
            with self.subTest(field=field):
                rows = snapshot()
                commands = [row for row in rows if row["type"] == "executionCommand"]
                commands[1][field] = commands[0][field]
                matrix, summary = self.result(rows)
                self.assertTrue(summary["relationIssues"])
                self.assertFalse(any(row["httpBindings"] or row["linkedEnabledEntries"]
                                     for key, row in matrix.items() if key.startswith("platform:")))

    def test_unregistered_or_ambiguous_point_is_recorded(self):
        for duplicate in (False, True):
            rows = snapshot()
            operation = next(row for row in rows if row["type"] == "operation" and row["point"] == "platform.resume")
            rows.append(copy.copy(operation)) if duplicate else rows.remove(operation)
            matrix, summary = self.result(rows)
            self.assertIn("AMBIGUOUS_POINT" if duplicate else "MISSING_POINT", [error["kind"] for error in summary["relationIssues"]])
            self.assertFalse(matrix["platform:run:pause"]["httpBindings"])
            self.assertFalse(matrix["platform:run:resume"]["linkedEnabledEntries"])

    def test_single_point_binding_preserves_implicit_selection_but_rejects_mismatch(self):
        rows = [row for row in snapshot() if row["type"] != "executionCommand"]
        for edge in (row for row in rows if row["type"] == "edge"):
            edge.pop("selectedPoint")
        matrix, summary = self.result(rows)
        self.assertEqual([], summary["relationIssues"])
        self.assertTrue(matrix["platform:run:pause"]["linkedEnabledEntries"])
        next(row for row in rows if row["type"] == "edge")["selectedPoint"] = "platform.resume"
        matrix, summary = self.result(rows)
        self.assertIn("UNKNOWN_EXECUTION_SELECTION", [error["kind"] for error in summary["relationIssues"]])
        self.assertFalse(matrix["platform:run:pause"]["linkedEnabledEntries"])

    def test_single_command_catalog_still_requires_explicit_selection(self):
        rows = [row for row in snapshot() if row["type"] != "executionCommand" or row["command"] == "PAUSE"]
        next(row for row in rows if row["type"] == "edge").pop("selectedPoint")
        matrix, summary = self.result(rows)
        self.assertIn("MISSING_EXECUTION_SELECTION", [error["kind"] for error in summary["relationIssues"]])
        self.assertFalse(matrix["platform:run:pause"]["linkedEnabledEntries"])

    def test_cli_offline_keeps_report_shape_and_does_not_require_mysql(self):
        with tempfile.TemporaryDirectory() as temporary:
            directory = pathlib.Path(temporary)
            source = directory / "input.json"
            source.write_text(json.dumps(snapshot()))
            output = directory / "report"
            subprocess.run([sys.executable, str(SCRIPT), "--snapshot", str(source), "--output", str(output)],
                           check=True, capture_output=True, text=True)
            matrix = json.loads((output / "matrix.json").read_text())
            self.assertEqual({"action", "resource", "executionPoints", "httpBindings", "linkedEnabledEntries", "fieldCapabilities",
                              "classification", "liveAcceptance", "negativeAcceptance"}, set(matrix[0]))
            self.assertEqual("action\tobject\tpoints\thttp\tentries\tfield_config\tclassification\tlive_acceptance",
                             (output / "matrix.tsv").read_text().splitlines()[0])
            self.assertTrue(all(row["liveAcceptance"] == "NOT_ESTABLISHED_BY_THIS_AUDIT" for row in matrix))


if __name__ == "__main__":
    unittest.main()
