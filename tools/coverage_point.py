#!/usr/bin/env python3
"""Append this run's coverage to this repository's own history file.

Irvan, app chat 2026-12-26 18:52: the history lives where the work does. Each
repository with a coverage gate writes its own summary as part of its own run,
and patuh reads those files with no credential at all.

    python3 tools/coverage_point.py --jacoco path/to/jacocoTestReport.xml
    python3 tools/coverage_point.py --lcov coverage/lcov.info
    python3 tools/coverage_point.py --istanbul coverage/coverage-summary.json

One point per run and per measurement: a re-run of the same workflow does not duplicate
the run, and a run that measured the same commit, tree and figures as a point already in
the file writes nothing at all - which is what makes a record commit that starts another
run unable to chain (sahut, 31 December 2026):

    {"started": "2026-12-26",
     "points": [{"run_id": "...", "run_at": "...", "statements": 100.0,
                 "branches": 100.0, "functions": 100.0, "lines": 100.0}]}

Run id and time come from GITHUB_RUN_ID and GITHUB_RUN_ATTEMPT when the script
runs in Actions; outside Actions they come from --run-id and --now, so a local
run can be recorded honestly instead of pretending to be a workflow.

A point also carries the slice it measured and the hash of the code that slice
covers (--slice, --source-path), because the gate is a ratchet now (Irvan,
31 December 2026): ci/coverage_ratchet.py holds the best each slice has recorded
and may only rise, and its noise allowance is read from two points that measured
the same source. Without the hash two points are never comparable and the
allowance stays at zero. --totals-json writes the four figures for the ratchet,
so the floor and the run that is judged come from one measurement and one scope.
"""
import argparse
import datetime
import hashlib
import json
import math
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DEFAULT = os.path.join(ROOT, "coverage-history.json")


def parse_jacoco(xml):
    """The report-level counters, as percentages and as the raw counts.

    The counts matter: one aggregate line over every repository has to weight a
    large repository above a small one, and that cannot be done from percentages
    (Irvan, app chat 2026-12-26 19:16).
    """
    out = {}
    for kind, name in (("INSTRUCTION", "statements"), ("BRANCH", "branches"),
                       ("METHOD", "functions"), ("LINE", "lines")):
        found = re.findall(r'<counter type="%s" missed="(\d+)" covered="(\d+)"/>' % kind, xml)
        if not found:
            continue
        missed, covered = int(found[-1][0]), int(found[-1][1])
        total = missed + covered
        out[name] = covered
        out[name + "_total"] = total
    return _with_percentages(out)


def parse_lcov(text):
    def last(key):
        found = re.findall(r"^%s:(\d+)$" % key, text, re.M)
        return int(found[-1]) if found else None
    out = {}
    for name, hit_key, total_key in (("lines", "LH", "LF"), ("branches", "BRH", "BRF"),
                                     ("functions", "FNH", "FNF")):
        hit, total = last(hit_key), last(total_key)
        if hit is not None and total:
            out[name], out[name + "_total"] = hit, total
    out.setdefault("lines", out.get("statements"))
    out["statements"] = out.get("lines")
    out["statements_total"] = out.get("lines_total")
    return _with_percentages(out)


def parse_istanbul(doc):
    total = (doc or {}).get("total") or {}
    out = {}
    for name in ("statements", "branches", "functions", "lines"):
        block = total.get(name) or {}
        if isinstance(block.get("covered"), int) and isinstance(block.get("total"), int):
            out[name], out[name + "_total"] = block["covered"], block["total"]
    return _with_percentages(out)


def _with_percentages(counts):
    """Both the percentages the page shows and the counts the aggregate needs."""
    out = {}
    for name in ("statements", "branches", "functions", "lines"):
        covered, total = counts.get(name), counts.get(name + "_total")
        out[name] = (100.0 if covered >= total else math.floor(10000.0 * covered / total) / 100.0) if covered is not None and total else None
        if covered is not None and total:
            out[name + "_covered"], out[name + "_total"] = covered, total
    return out


def load(path):
    if not os.path.exists(path):
        return {"started": datetime.date.today().isoformat(), "points": []}
    with open(path, encoding="utf-8") as f:
        doc = json.load(f)
    doc.setdefault("points", [])
    doc.setdefault("started", datetime.date.today().isoformat())
    return doc


def measured(point):
    """What a point is a measurement of: the commit and tree it read, and the figures.

    Not the run: the run id is what made the loop possible. A record commit started the next
    run, whose new run id made a new point, whose commit started another run (sahut, 31
    December 2026). A run that measured the same tree and got the same figures has nothing to
    add, whatever started it.
    """
    return (
        str(point.get("commit") or ""),
        str(point.get("tree") or ""),
        tuple(point.get(measure) for measure in ("statements", "branches", "functions", "lines")),
    )


def head_tree():
    """The tree of the commit being measured, or None outside a git checkout."""
    try:
        done = subprocess.run(["git", "rev-parse", "HEAD^{tree}"], cwd=ROOT,
                              capture_output=True, text=True, check=True, timeout=30)
    except (OSError, subprocess.SubprocessError):
        return None
    return done.stdout.strip() or None


def append(doc, point):
    """(added, why not): a point is recorded once per run and once per measurement."""
    key = str(point.get("run_id"))
    for existing in doc["points"]:
        if str(existing.get("run_id")) == key:
            return False, "this run is already recorded"
    seen = measured(point)
    if seen[0] or seen[1]:
        for existing in doc["points"]:
            if measured(existing) == seen:
                return False, "this commit, tree and these figures are already recorded"
    doc["points"].append(point)
    doc["points"].sort(key=lambda p: p.get("run_at") or "")
    return True, ""


PRETTIER = "prettier@3.10.2"


def through_prettier(path):
    """Format the history the way the repository's own format check wants it.

    The record step wrote this file with json.dump, and Prettier puts short
    objects and arrays on one line where json.dump never does, so the next
    Code checks run failed its format group on a file the record step itself
    had produced. If Prettier cannot be reached the plain form stays: a point
    recorded in the wrong shape beats a point thrown away.
    """
    try:
        subprocess.run(
            ["npx", "--yes", PRETTIER, "--write", path],
            check=True,
            capture_output=True,
            timeout=180,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        print(f"record: prettier unavailable ({exc}); keeping the plain form", file=sys.stderr)


def source_hash(commit, paths):
    """The hash of the code this measurement covers: the tree at each measured path, combined.

    Two points are comparable for noise when they measured the same code. The whole-repo tree is
    not that: a docs commit or a record commit moves the tree without touching a line the coverage
    tool measured. So the point carries the hash of the paths its slice actually measures. One path
    is its git tree hash; several are combined in a stable order.

    None when the commit or a path cannot be resolved, so a point without a source hash simply is
    not comparable and no tolerance is read from it.
    """
    if not commit or not paths:
        return None
    resolved = []
    for path in sorted(set(paths)):
        try:
            done = subprocess.run(["git", "rev-parse", "%s:%s" % (commit, path)], cwd=ROOT,
                                  capture_output=True, text=True, check=True, timeout=30)
        except (OSError, subprocess.SubprocessError):
            return None
        resolved.append((path, done.stdout.strip()))
    if len(resolved) == 1:
        return resolved[0][1]
    joined = "\n".join("%s %s" % (path, sha) for path, sha in resolved)
    return hashlib.sha256(joined.encode("utf-8")).hexdigest()


MEASURES = ("statements", "branches", "functions", "lines")


def main(argv=None):
    ap = argparse.ArgumentParser(description="record this run's coverage in this repository")
    ap.add_argument("--jacoco")
    ap.add_argument("--lcov")
    ap.add_argument("--istanbul")
    ap.add_argument("--history", default=DEFAULT)
    ap.add_argument("--totals-from", default=None,
                    help="read the four measures from a gate --totals-json file, so the point and "
                         "the run the ratchet judges are one measurement in one scope")
    ap.add_argument("--scope", default="coverage-gate",
                    help="the scope these figures were measured in; the ratchet only compares a "
                         "floor with a run judged in the same scope")
    ap.add_argument("--run-id", default=os.environ.get("GITHUB_RUN_ID"))
    ap.add_argument("--commit", default=None, help="the commit this measurement belongs to "
                    "(default: GITHUB_SHA)")
    ap.add_argument("--tree", default=None, help="the tree it read (default: git rev-parse HEAD^{tree})")
    ap.add_argument("--now", default=None)
    ap.add_argument("--whole", action="store_true",
                    help="this slice measured every class the repository ships, so it is the "
                         "repository's own figure; the coverage page reads the last point marked "
                         "this way and ignores a half, which cannot contain the classes only a "
                         "device runs")
    ap.add_argument("--partial", action="store_true",
                    help="this slice is not the repository's own figure (a half that cannot contain "
                         "the classes only a device runs): its numbers go in the slice, where the "
                         "ratchet reads them, and the point carries none at the top level, so the "
                         "coverage page reads the last whole-repository point rather than whichever "
                         "half happened to run last")
    ap.add_argument("--slice", default=None,
                    help="the slice these figures belong to (jvm or merged); the ratchet reads "
                         "floors and noise per slice, so a point without one cannot set a floor")
    ap.add_argument("--source-path", action="append", default=[],
                    help="a path whose code this measurement covers (repeatable); the point "
                         "records the combined hash so two points that measured the same code can "
                         "be compared")
    ap.add_argument("--totals-json", default=None,
                    help="also write the four figures here, for ci/coverage_ratchet.py")
    args = ap.parse_args(argv)

    counts = None
    if args.totals_from:
        document = json.load(open(args.totals_from, encoding="utf-8"))
        counts = {m: document[m] for m in ("statements", "branches", "functions", "lines")
                  if isinstance(document.get(m), (int, float))}
        # The counts, when the gate wrote them: the page needs lines_total to tell a measured
        # figure from a percentage of zero, and the aggregate weights by these.
        for measure in ("statements", "branches", "functions", "lines"):
            for suffix in ("_covered", "_total"):
                value = document.get(measure + suffix)
                if isinstance(value, int):
                    counts[measure + suffix] = value
        if document.get("scope"):
            args.scope = document["scope"]
    elif args.jacoco:
        counts = parse_jacoco(open(args.jacoco, encoding="utf-8").read())
    elif args.lcov:
        counts = parse_lcov(open(args.lcov, encoding="utf-8").read())
    elif args.istanbul:
        counts = parse_istanbul(json.load(open(args.istanbul, encoding="utf-8")))
    else:
        print("coverage_point: name one of --jacoco, --lcov or --istanbul", file=sys.stderr)
        return 2
    if not counts or all(v is None for k, v in counts.items() if "_" not in k):
        print("coverage_point: no counters found, so nothing was recorded", file=sys.stderr)
        return 1

    run_id = args.run_id
    if not run_id:
        print("coverage_point: no run id (set GITHUB_RUN_ID or --run-id), so a re-run "
              "could not be told from the first run", file=sys.stderr)
        return 2
    attempt = os.environ.get("GITHUB_RUN_ATTEMPT")
    if attempt and attempt != "1":
        run_id = "%s.%s" % (run_id, attempt)
    now = args.now or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    doc = load(args.history)
    point = dict(run_id=run_id, run_at=now, **counts)
    commit = args.commit or os.environ.get("GITHUB_SHA")
    if commit:
        point["commit"] = commit
    tree = args.tree or head_tree()
    if tree:
        point["tree"] = tree
    if args.slice:
        measured = dict(point)
        # The scope this point was measured in. Only a point carrying this marker can set a floor,
        # because before 1 January 2027 the history was recorded from report-level counters, which
        # is a different measurement of the same report.
        entry = {"slice": args.slice, "scope": args.scope}
        if args.whole:
            # The marker the coverage page reads: this slice covers the whole repository, so it is
            # the row's figure. Without it patuh cannot tell a half from the whole and reports
            # whichever ran last (bidik, 1 January 2027).
            entry["whole"] = True
        source = source_hash(point.get("commit"), args.source_path)
        if source:
            entry["source"] = source
        for measure in MEASURES:
            if measured.get(measure) is not None:
                entry[measure] = measured[measure]
        entry["counts"] = {
            measure: [measured.get(measure + "_covered"), measured.get(measure + "_total")]
            for measure in MEASURES
            if measured.get(measure + "_total")
        }
        point["slices"] = [entry]
    if args.partial:
        # A half of the app is not the repository's figure. patuh reads the last point carrying a
        # lines figure, so a product-only 100.0 sitting where the whole-app figure belongs says the
        # repository is at 100 when it is at 97.58 (bidik, 1 January 2027). The numbers are in the
        # slice, which is where the ratchet reads them.
        for measure in MEASURES:
            for suffix in ("", "_covered", "_total"):
                point.pop(measure + suffix, None)
    if args.totals_json:
        written = {m: point.get(m) for m in MEASURES if point.get(m) is not None}
        for measure in MEASURES:
            for suffix in ("_covered", "_total"):
                if point.get(measure + suffix) is not None:
                    written[measure + suffix] = point[measure + suffix]
        with open(args.totals_json, "w", encoding="utf-8") as f:
            json.dump(written, f, indent=1)
            f.write("\n")
    added, why = append(doc, point)
    with open(args.history, "w", encoding="utf-8") as f:
        json.dump(doc, f, indent=1)
        f.write("\n")
        through_prettier(args.history)
    print("coverage_point: %s run %s (%s lines)%s"
          % ("recorded" if added else "nothing to record",
             run_id, counts.get("lines"), "" if added else " - " + why))
    return 0


if __name__ == "__main__":
    sys.exit(main())
