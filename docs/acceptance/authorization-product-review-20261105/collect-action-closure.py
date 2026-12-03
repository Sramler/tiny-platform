#!/usr/bin/env python3
"""Read-only complete action census. Structural evidence is never a live acceptance claim."""
import argparse
import collections
import csv
import json
import os
import pathlib
import re
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[3]
SCOPES = (("PLATFORM", "platformPoint"), ("TENANT", "tenantPoint"))


def shape(path):
    return re.sub(r"\{[^{}]+\}", "{}", path)


def analyze(data):
    grouped = collections.defaultdict(list)
    for row in data:
        grouped[row["type"]].append(row)
    operation_rows = collections.defaultdict(list)
    for row in grouped["operation"]:
        operation_rows[row["point"]].append(row)
    apis = {row["id"]: row for row in grouped["api"]}
    owners = {(kind, row["id"]): row for typ, kind in (("menu", "MENU"), ("ui", "UI_ACTION"))
              for row in grouped[typ]}
    commands = collections.defaultdict(list)
    for command in grouped["executionCommand"]:
        commands[command["binding"]].append(command)
    points = collections.defaultdict(list)
    routes = collections.defaultdict(list)
    entries = collections.defaultdict(set)
    errors = []
    resolved = {}
    for point, mappings in operation_rows.items():
        if len(mappings) == 1:
            points[mappings[0]["action"]].append(point)

    def resolve(binding, scope, key):
        """Match the runtime branch catalog; never fall back to its parent placeholder."""
        cache_key = (binding["id"], scope)
        if cache_key in resolved:
            return resolved[cache_key]
        branches = commands[binding["id"]]
        candidates = branches or [binding]
        problems = []
        if branches:
            keys = [branch.get("command") for branch in branches]
            if any(not value for value in keys) or len(set(keys)) != len(keys):
                problems.append({"kind": "AMBIGUOUS_OR_MISSING_COMMAND_KEY"})
        selected_points = [candidate.get(key) for candidate in candidates]
        if len(set(selected_points)) != len(selected_points):
            problems.append({"kind": "AMBIGUOUS_EXECUTION_SELECTION"})
        operations = []
        for point in selected_points:
            mappings = operation_rows.get(point, [])
            if len(mappings) != 1:
                problems.append({"kind": "MISSING_POINT" if not mappings else "AMBIGUOUS_POINT", "point": point})
            else:
                operations.append(mappings[0])
        for problem in problems:
            errors.append({**problem, "binding": binding["id"], "scope": scope})
        # An invalid branch catalog cannot establish either HTTP or UI action coverage.
        resolved[cache_key] = None if problems else operations
        return resolved[cache_key]

    binding_ids = {binding["id"] for binding in grouped["binding"]}
    for binding_id in commands.keys() - binding_ids:
        errors.append({"kind": "MISSING_COMMAND_BINDING", "binding": binding_id})
    for binding in grouped["binding"]:
        for scope, key in SCOPES:
            if binding["scope"] not in (scope, "PLATFORM_OR_TENANT"):
                continue
            for operation in resolve(binding, scope, key) or []:
                routes[operation["action"]].append((scope, binding["method"], shape(binding["path"]), operation["point"]))
    for edge in grouped["edge"]:
        owner = owners.get((edge["kind"], edge["owner"]))
        api = apis.get(edge["api"])
        if not owner or not owner["enabled"]:
            continue
        if not api or not api["enabled"]:
            errors.append({"kind": "INACTIVE_OR_MISSING_API", "edge": edge})
            continue
        matches = [binding for binding in grouped["binding"]
                   if binding["method"] == api["method"] and shape(binding["path"]) == shape(api["path"])
                   and binding["scope"] in (owner["scope"], "PLATFORM_OR_TENANT")]
        if len(matches) != 1:
            errors.append({"kind": "AMBIGUOUS_OR_MISSING_BINDING", "edge": edge})
            continue
        binding = matches[0]
        selected = edge.get("selectedPoint")
        if commands[binding["id"]] and selected is None:
            errors.append({"kind": "MISSING_EXECUTION_SELECTION", "edge": edge})
            continue
        key = "platformPoint" if owner["scope"] == "PLATFORM" else "tenantPoint"
        operations = resolve(binding, owner["scope"], key)
        if operations is None:
            errors.append({"kind": "INVALID_EXECUTION_MAPPING", "edge": edge})
            continue
        selected_operations = [operation for operation in operations if selected is None or selected == operation["point"]]
        if len(selected_operations) != 1:
            errors.append({"kind": "UNKNOWN_EXECUTION_SELECTION" if not selected_operations else "AMBIGUOUS_EXECUTION_SELECTION", "edge": edge})
            continue
        operation = selected_operations[0]
        entries[operation["action"]].add(f"{edge['kind']}:{owner['id']}:{owner['title']}")
    result = []
    for definition in sorted(grouped["definition"], key=lambda row: row["action"]):
        action = definition["action"]
        result.append({"action": action, "resource": definition["resource"], "executionPoints": sorted(points[action]),
                       "httpBindings": routes[action], "linkedEnabledEntries": sorted(entries[action]),
                       "fieldCapabilities": definition["fields"],
                       "classification": "UI_LINKED" if entries[action] else "HTTP_WITHOUT_LINKED_ENTRY" if routes[action] else "NO_PUBLIC_HTTP_REQUIRES_INTERNAL_REVIEW",
                       "liveAcceptance": "NOT_ESTABLISHED_BY_THIS_AUDIT", "negativeAcceptance": "NOT_ESTABLISHED_BY_THIS_AUDIT"})
    summary = {"capture": grouped["capture"], "actions": len(result), "points": len(operation_rows),
               "classifications": dict(collections.Counter(row["classification"] for row in result)),
               "fieldConfiguredActions": sum(bool(row["fieldCapabilities"]) for row in result), "relationIssues": errors,
               "missingExecutionActions": [row["action"] for row in result if not row["executionPoints"]]}
    return result, summary


def capture():
    env = os.environ.copy()
    env["MYSQL_PWD"] = env.get("DB_PASSWORD") or env.get("E2E_DB_PASSWORD", "")
    sql = (ROOT / "docs/acceptance/builtin-role-audit/relation-snapshot.sql").read_text()
    sql = sql.replace("COMMIT;", "SELECT JSON_OBJECT('type','definition','action',action,'resource',resource_type,'fields',field_capabilities_document) FROM operation_definition;\nCOMMIT;")
    process = subprocess.run(["mysql", "-h127.0.0.1", "-u", env.get("DB_USER", "root"), "-N", "-B", "--raw", "tiny_web"],
                             input=sql, env=env, text=True, capture_output=True, check=True)
    return [json.loads(line) for line in process.stdout.splitlines() if line]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=pathlib.Path, default=pathlib.Path(__file__).parent / "all-actions")
    parser.add_argument("--snapshot", type=pathlib.Path, help="Analyze an existing JSON array without connecting to a database")
    args = parser.parse_args()
    data = json.loads(args.snapshot.read_text()) if args.snapshot else capture()
    result, summary = analyze(data)
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "snapshot.json").write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
    (args.output / "matrix.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    with (args.output / "matrix.tsv").open("w") as stream:
        writer = csv.writer(stream, delimiter="\t")
        writer.writerow(["action", "object", "points", "http", "entries", "field_config", "classification", "live_acceptance"])
        for row in result:
            writer.writerow([row["action"], row["resource"], "|".join(row["executionPoints"]), json.dumps(row["httpBindings"], ensure_ascii=False),
                             "|".join(row["linkedEnabledEntries"]), bool(row["fieldCapabilities"]), row["classification"], row["liveAcceptance"]])
    (args.output / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps({key: value for key, value in summary.items() if key != "relationIssues"}, ensure_ascii=False))
    print("relationIssues:", len(summary["relationIssues"]))


if __name__ == "__main__":
    main()
