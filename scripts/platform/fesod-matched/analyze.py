import argparse
import csv
import hashlib
import json
import sys
from collections import Counter, defaultdict
from pathlib import Path
from statistics import median, quantiles

POI_MODULES = ("poi", "poi-ooxml", "poi-ooxml-lite")
OLD = "5.5.1"
NEW = "6.0.0"
TARGET_PAIRS = 15
INSUFFICIENT_PAIRS = 3


def prepare(work, jar):
    paths = (work / "runtime.cp").read_text().strip().split(":")
    poi_paths = {
        name: [path for path in paths if Path(path).name == f"{name}-{NEW}.jar"]
        for name in POI_MODULES
    }
    if any(len(found) != 1 for found in poi_paths.values()):
        raise ValueError("Expected exactly three POI 6.0.0 runtime modules")
    poi_dependencies = {path for path in paths if "/org/apache/poi/" in path}
    if poi_dependencies != {found[0] for found in poi_paths.values()}:
        raise ValueError(f"Unexpected POI runtime modules: {sorted(poi_dependencies)}")
    if not any(Path(path).name == "xmlbeans-5.4.1.jar" for path in paths):
        raise ValueError("Expected the shared XMLBeans 5.4.1 dependency")
    if any(Path(path).name.startswith("fesod-sheet-") for path in paths):
        raise ValueError("The stock Fesod Sheet JAR must not shadow the compatibility JAR")
    replacements = {
        poi_paths[module][0]: str(work / f"{module}-{OLD}.jar") for module in POI_MODULES
    }
    for path in [jar, *paths, *replacements.values()]:
        if not Path(path).is_file():
            raise ValueError(f"Missing runtime artifact: {path}")
    (work / "new.cp").write_text(":".join([str(jar), *paths]), encoding="utf-8")
    (work / "old.cp").write_text(
        ":".join([str(jar), *(replacements.get(path, path) for path in paths)]),
        encoding="utf-8",
    )


def write_csv(path, columns, rows):
    with path.open("w", newline="", encoding="utf-8") as output:
        writer = csv.DictWriter(output, fieldnames=columns)
        writer.writeheader()
        writer.writerows(rows)


def analyze(output, fixture, forks, warmup, pairs_per_fork, initial_forks, max_forks):
    input_hash = hashlib.sha256(fixture.read_bytes()).hexdigest()
    reads = []
    cycles = defaultdict(dict)
    for fork in range(1, forks + 1):
        lines = (output / f"fork-{fork}.log").read_text(encoding="utf-8").splitlines()
        for version in (OLD, NEW):
            for represented, artifact in (
                ("org.apache.xmlbeans.XmlObject", "xmlbeans-5.4.1.jar"),
                ("org.apache.fesod.sheet.FesodSheet", "tiny-export-fesod-rc7-1.0.0.jar"),
            ):
                if not any(line.startswith(f"D,{version},{represented},") and line.endswith(artifact)
                           for line in lines):
                    raise ValueError(f"Unexpected {represented} for POI {version}, JVM {fork}")
        for line in lines:
            if not line.startswith("S,"):
                continue
            _, observed_fork, cycle, order, version, *values = line.split(",")
            cycle, order = int(cycle), int(order)
            wall, cpu, allocated, p_ns, p_inst, p_cycles, e_ns, e_inst, e_cycles = map(int, values)
            if int(observed_fork) != fork or not (-warmup <= cycle < pairs_per_fork):
                raise ValueError(f"Unexpected read coordinates: {line}")
            if (p_ns + e_ns <= 0 or cpu <= 0 or min(p_ns, e_ns, p_cycles, e_cycles) < 0
                    or abs(p_ns + e_ns - cpu) > 5_000_000):
                raise ValueError(f"Inconsistent thread counters: {line}")
            if version not in (OLD, NEW) or version in cycles[fork, cycle]:
                raise ValueError(f"Unexpected or duplicate POI sample: {line}")
            row = dict(fork=fork, cycle=cycle, warmup=cycle < 0, order=order, poi=version,
                       wall_ns=wall, thread_cpu_ns=cpu, thread_allocated_bytes=allocated,
                       p_ns=p_ns, p_instructions=p_inst, p_cycles=p_cycles,
                       e_ns=e_ns, e_instructions=e_inst, e_cycles=e_cycles,
                       e_share=e_ns / (p_ns + e_ns),
                       p_gcycles_per_s=p_cycles / p_ns if p_ns and p_cycles else None)
            cycles[fork, cycle][version] = row
            reads.append(row)

    expected = {(fork, cycle) for fork in range(1, forks + 1)
                for cycle in range(-warmup, pairs_per_fork)}
    if set(cycles) != expected or any(set(c) != {OLD, NEW} for c in cycles.values()):
        raise ValueError("Incomplete or unexpected benchmark pairs")
    write_csv(output / "read-samples.csv", list(reads[0]), reads)

    pairs = []
    for (fork, cycle), versions in sorted(cycles.items()):
        a, b = versions[OLD], versions[NEW]
        if {a["order"], b["order"]} != {0, 1}:
            raise ValueError(f"Invalid run order: JVM {fork}, pair {cycle}")
        if cycle < 0:
            continue
        rates = a["p_gcycles_per_s"], b["p_gcycles_per_s"]
        gap = abs(rates[0] - rates[1]) / (sum(rates) / 2) if None not in rates else None
        e_ok = all(100 * row["e_ns"] <= row["p_ns"] + row["e_ns"] for row in (a, b))
        # Compare the symmetric rate gap as a fraction to keep the boundaries inclusive.
        left = a["p_cycles"] * b["p_ns"]
        right = b["p_cycles"] * a["p_ns"]
        rate_ok = gap is not None and 100 * abs(left - right) <= left + right
        strict_rate_ok = gap is not None and 200 * abs(left - right) <= left + right
        delta = b["thread_cpu_ns"] - a["thread_cpu_ns"]
        pairs.append(dict(fork=fork, cycle=cycle, first_poi=OLD if a["order"] == 0 else NEW,
                          accepted=e_ok and rate_ok, e_share_ok=e_ok, p_rate_ok=rate_ok,
                          p_rate_1pct_ok=strict_rate_ok,
                          baseline_e_share=a["e_share"], upgrade_e_share=b["e_share"],
                          baseline_p_gcycles_per_s=rates[0], upgrade_p_gcycles_per_s=rates[1],
                          p_rate_gap=gap, baseline_cpu_ns=a["thread_cpu_ns"],
                          upgrade_cpu_ns=b["thread_cpu_ns"], paired_cpu_delta_ns=delta,
                          paired_cpu_change_pct=100 * delta / a["thread_cpu_ns"]))
    write_csv(output / "pairs.csv", list(pairs[0]), pairs)

    def stats(rows):
        result = {"pairs": len(rows)}
        if rows:
            for field in ("baseline_cpu_ns", "upgrade_cpu_ns", "paired_cpu_delta_ns",
                          "paired_cpu_change_pct"):
                result[f"median_{field}"] = median(row[field] for row in rows)
            changes = [row["paired_cpu_change_pct"] for row in rows]
            result.update(min_change_pct=min(changes), max_change_pct=max(changes),
                          faster=sum(x < 0 for x in changes), slower=sum(x > 0 for x in changes))
            if len(changes) > 1:
                result["q1_change_pct"], _, result["q3_change_pct"] = quantiles(
                    changes, n=4, method="inclusive")
        return result

    accepted = [row for row in pairs if row["accepted"]]
    shortfall = max(0, TARGET_PAIRS - len(accepted))
    stop_reason = ("target_reached" if not shortfall
                   else "max_forks_reached" if forks == max_forks
                   else "collecting")
    rejected = Counter(
        "both" if not row["e_share_ok"] and not row["p_rate_ok"]
        else "e_share" if not row["e_share_ok"] else "p_rate"
        for row in pairs if not row["accepted"]
    )
    summary = dict(fixture_sha256=input_hash, forks=forks, initial_forks=initial_forks,
                   max_forks=max_forks, target_pairs=TARGET_PAIRS, shortfall=shortfall,
                   stop_reason=stop_reason, warmup_pairs_per_fork=warmup,
                   measured_pairs_per_fork=pairs_per_fork, total_pairs=len(pairs),
                   e_share_max=0.01, p_rate_gap_max=0.02, rejected=dict(rejected),
                   accepted=stats(accepted),
                   stricter_p_rate_1pct=stats([row for row in accepted if row["p_rate_1pct_ok"]]),
                   by_fork={str(fork): stats([row for row in accepted if row["fork"] == fork])
                            for fork in range(1, forks + 1)},
                   by_order={version: stats([row for row in accepted if row["first_poi"] == version])
                             for version in (OLD, NEW)})
    (output / "summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
    print(f"Matched {len(accepted)}/{len(pairs)} pairs; target {TARGET_PAIRS}, shortfall {shortfall} "
          "(E share <= 1%, P rate gap <= 2%)", flush=True)
    if shortfall:
        if forks == max_forks:
            print(f"JVM limit reached ({forks}/{max_forks}). Insufficient matched pairs; "
                  f"raw samples, pairing results and summary saved in {output}.",
                  file=sys.stderr)
        return INSUFFICIENT_PAIRS
    result = summary["accepted"]
    print(f"Median CPU {result['median_baseline_cpu_ns'] / 1e6:.2f} -> "
          f"{result['median_upgrade_cpu_ns'] / 1e6:.2f} ms; "
          f"paired change {result['median_paired_cpu_change_pct']:+.2f}%")
    print(f"Output: {output}")
    return 0


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    setup = commands.add_parser("prepare")
    setup.add_argument("work", type=Path)
    setup.add_argument("jar", type=Path)
    report = commands.add_parser("analyze")
    report.add_argument("output", type=Path)
    report.add_argument("fixture", type=Path)
    for option in ("forks", "warmup", "pairs"):
        report.add_argument(option, type=int)
    report.add_argument("--initial-forks", type=int)
    report.add_argument("--max-forks", type=int)
    args = parser.parse_args()
    if args.command == "prepare":
        prepare(args.work, args.jar)
    else:
        initial_forks = args.forks if args.initial_forks is None else args.initial_forks
        max_forks = args.forks if args.max_forks is None else args.max_forks
        if not (0 < initial_forks <= args.forks <= max_forks and args.warmup > 0 and args.pairs > 0):
            report.error("Expected 0 < initial forks <= completed forks <= max forks and positive pair counts")
        raise SystemExit(analyze(args.output, args.fixture, args.forks, args.warmup,
                                 args.pairs, initial_forks, max_forks))


if __name__ == "__main__":
    main()
