#!/usr/bin/env python3
"""Independently check the generated index, without importing its generator."""
import hashlib
import json
from pathlib import Path

BASE = Path(__file__).resolve().parent
ROOT = BASE.parents[3]


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    index_file = BASE / "current-evidence-index.json"
    index = json.loads(index_file.read_text())
    summary = index["summary"]
    rows, sources = index["actions"], index["sources"]
    current = [e for row in rows for e in row["currentHttp"]]
    historical = [e for row in rows for e in row["historicalHttp"]]
    attributed = current + historical
    candidates = attributed + index["unresolved"]
    workflow_current = [e for e in current if e["file"].endswith("workflow-content-post-fix-live.json")]
    workflow_historical = [e for e in historical if e["file"].endswith("workflow-content-live.json")]
    workflow_source = next(s for s in sources if s["file"].endswith("workflow-content-post-fix-live.json"))
    audit = workflow_source["corroboration"]
    audit_proof = json.loads((ROOT / audit["file"]).read_text())
    source_rejections = [r for r in audit_proof["rows"] if r.get("eventType") == "PBAC_SOURCE_PRECONDITION"]
    scheduling = index["currentSchedulingState"]
    checks = {
        "countsReconcile": summary["responseCandidates"] == len(candidates)
        and summary["attributedCurrentResponses"] == len(current)
        and summary["attributedHistoricalResponses"] == len(historical)
        and summary["unresolvedResponses"] == len(index["unresolved"]),
        "sourceFilesUnique": summary["sourceFiles"] == len(sources) == len({s["file"] for s in sources}),
        "allSourceHashesUnchanged": all(sha(ROOT / s["file"]) == s["sha256"] for s in sources)
        and all(sha(ROOT / s["corroboration"]["file"]) == s["corroboration"]["sha256"]
                for s in sources if "corroboration" in s),
        "allAttributedResponsesHaveOnePoint": all(len(e["matched"]) == 1 for e in attributed),
        "allAttributedResponsesHaveExplicitResolvedScope": all(e["scope"] in ("PLATFORM", "TENANT")
            and e["scope"] == e["matched"][0]["scope"] for e in attributed),
        "noAmbiguousResponseCountedAsAttributed": all(e["attribution"] == "ATTRIBUTED_HTTP_RESPONSE_ONLY" for e in attributed),
        "responsePointersUniqueWithinSources": len(candidates) == len({(e["file"], e["pointer"]) for e in candidates}),
        "allActionClosuresRemainPartial": all(r["closure"] == "NOT_FULLY_ACCEPTED" for r in rows)
        and summary["fullyAcceptedActions"] == 0,
        "twoScopedScenariosCompleteOnlyWithinDeclaredBoundary": len(index["scenarios"]) == 2
        and all(s["status"] == "SCENARIO_VERIFIED_LIMITED_SCOPE" and s["scope"] == "PLATFORM"
                and not s["errors"] for s in index["scenarios"]),
        "workflowOnlyFourCurrentRequestsNotDuplicatedFromAudit": len(workflow_current) == 4
        and sorted(e["status"] for e in workflow_current) == [200, 200, 403, 403]
        and not any(e["file"].endswith("workflow-content-live.json") for e in current)
        and len(workflow_historical) == 4
        and not any("after-proof" in e["file"] for e in candidates),
        "workflowSourceRejectionsAreCorroborationNotFabricatedPdpDenials": audit_proof["allChecksPassed"] is True
        and sorted(audit["sourceAuditIds"]) == [1782895, 1782896]
        and len(source_rejections) == 2
        and all(r["result"] == "NOT_APPLICABLE" and r["detail"]["objectDecisionStarted"] is False
                and r["detail"]["actor"] == "3289" and r["detail"]["scope"]["kind"] == "PLATFORM"
                for r in source_rejections),
        "historicalPendingNotRewrittenAsCurrent": next(r for r in scheduling["instances"] if r["id"] == "924")["status"] == "CANCELLED",
        "remainingRunningInstancesNotDeclaredSuccess": {r["id"] for r in scheduling["instances"] if r["status"] == "RUNNING"} == {"916", "920"},
        "dedicatedTasksRemainDisabled": scheduling["dedicatedTasks"] == 16 and scheduling["allDedicatedTasksDisabled"] is True,
    }
    result = {"mode": "OFFLINE_INDEPENDENT_RECOMPUTATION", "indexSha256": sha(index_file),
              "checks": checks, "allChecksPassed": all(checks.values()), "summary": summary}
    (BASE / "evidence-index-crosscheck.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n")
    print(json.dumps({"checks": len(checks), "allChecksPassed": result["allChecksPassed"],
                      "failed": [name for name, passed in checks.items() if not passed]}))
    if not result["allChecksPassed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
