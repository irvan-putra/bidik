#!/usr/bin/env python3
"""Coverage ratchet over the merged (JVM + instrumented) JaCoCo report.

Why a ratchet and not a fixed number
------------------------------------
The target is 100% lines and branches, with no exclusions and no ignore
list. That is where this ends. It is not where it starts: the media and
projection code only becomes measurable once the instrumented classes run
on an emulator, so a 1.0 gate switched on today would fail on code nobody
has written a test for yet and would say nothing about whether anything
got worse.

A ratchet keeps the gate honest in the meantime: every file's covered
line count is recorded, and a run fails when any file covers fewer lines
than its record or covers nothing at all. Coverage can only go up, and
the end state is still 1.0 rather than a lower bar someone picked once.

Per file, not only the total: a total alone lets a new file at zero hide
behind a file that improved. Each source file is checked against its own
recorded figure, so a new file starts at its real number (and fails if
that number is zero) instead of disappearing into an average.

Raising the baseline
--------------------
`--update` rewrites the baseline from the report it just read. It only
ever raises a figure: a run that comes in lower is a regression, and
recording it would be the same as lowering the gate. `--force` exists for
the one legitimate case - a source file was deleted or renamed and its
entry has to go - and it is meant to be used by hand, with the deletion
in the same commit.

The check also fails when the report is ABOVE the record. A ratchet that
only refuses to go down is a floor, not a ratchet: it can sit still while
coverage climbs and then wave through a later drop back to the old floor.
So a run that covers more lines than the baseline records is red until the
baseline is raised with `--update` and committed in the same change. That
is what makes "only ever up" true instead of remembered.

Usage
-----
    python3 tools/coverage-ratchet.py            # check (CI)
    python3 tools/coverage-ratchet.py --update   # raise the baseline
"""
import argparse
import json
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = "app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"
DEFAULT_BASELINE = "tools/coverage-baseline.json"


def read_report(path):
    """Covered and total lines for every source file, plus the run total."""
    root = ET.parse(path).getroot()
    files = {}
    for pkg in root.iter("package"):
        pkg_name = pkg.get("name", "")
        for sf in pkg.iter("sourcefile"):
            line = (0, 0)
            for c in sf:
                if c.tag == "counter" and c.get("type") == "LINE":
                    line = (int(c.get("missed") or 0), int(c.get("covered") or 0))
            files[pkg_name + "/" + sf.get("name")] = line[1]
    total = (0, 0)
    for c in root:
        if c.tag == "counter" and c.get("type") == "LINE":
            total = (int(c.get("missed") or 0), int(c.get("covered") or 0))
    return files, total


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", default=DEFAULT_REPORT)
    ap.add_argument("--baseline", default=DEFAULT_BASELINE)
    ap.add_argument("--update", action="store_true")
    ap.add_argument("--force", action="store_true")
    args = ap.parse_args()

    if not os.path.exists(args.report):
        print(f"no merged report at {args.report}: the device step produced nothing to check")
        return 1
    files, total = read_report(args.report)
    covered_total = total[1]
    lines_total = total[0] + total[1]

    if args.update:
        try:
            with open(args.baseline) as fh:
                old = json.load(fh)
        except FileNotFoundError:
            old = {"files": {}, "total": 0}
        lowered = [n for n, c in files.items() if c < old["files"].get(n, 0)]
        gone = [n for n in old["files"] if n not in files]
        if (lowered or covered_total < old["total"] or gone) and not args.force:
            for n in lowered:
                print(f"refusing to lower {n}: {old['files'][n]} -> {files[n]}")
            if covered_total < old["total"]:
                print(f"refusing to lower the total: {old['total']} -> {covered_total}")
            for n in gone:
                print(f"{n} is gone from the report; --force if it was deleted on purpose")
            print("A ratchet only goes up. Fix the regression, or use --force for a deletion.")
            return 1
        with open(args.baseline, "w") as fh:
            json.dump({"total": covered_total, "files": dict(sorted(files.items()))}, fh, indent=1)
            fh.write("\n")
        print(f"baseline written: {covered_total}/{lines_total} lines, {len(files)} files")
        return 0

    try:
        with open(args.baseline) as fh:
            base = json.load(fh)
    except FileNotFoundError:
        print(f"no baseline at {args.baseline}: run with --update once, deliberately")
        return 1

    problems = []
    for name in sorted(files):
        covered = files[name]
        recorded = base["files"].get(name)
        if covered == 0:
            problems.append(f"{name}: 0 covered lines")
        elif recorded is not None and covered < recorded:
            problems.append(f"{name}: {recorded} -> {covered} covered lines")
    if covered_total < base["total"]:
        problems.append(f"total: {base['total']} -> {covered_total} covered lines")

    behind = []
    for name in sorted(files):
        covered = files[name]
        recorded = base["files"].get(name)
        if recorded is None:
            behind.append(f"{name}: not in the baseline ({covered} covered lines)")
        elif covered > recorded:
            behind.append(f"{name}: {recorded} -> {covered} covered lines")
    if covered_total > base["total"]:
        behind.append(f"total: {base['total']} -> {covered_total} covered lines")

    if problems:
        print(f"coverage ratchet FAILED ({covered_total}/{lines_total} lines now, "
              f"{base['total']} recorded)")
        for p in problems:
            print("  " + p)
        print("Nothing may drop and nothing may sit at zero. Raise it, do not lower the gate.")
        return 1

    if behind:
        print(f"coverage ratchet did not rise ({covered_total}/{lines_total} lines now, "
              f"{base['total']} recorded)")
        for b in behind:
            print("  " + b)
        print("Coverage went up and the record did not follow. Run "
              "tools/coverage-ratchet.py --update and commit tools/coverage-baseline.json "
              "in the same change.")
        return 1

    print(f"coverage ratchet ok: {covered_total}/{lines_total} lines "
          f"({100.0 * covered_total / lines_total:.2f}%), {len(files)} files, "
          f"every file at or above its record")
    return 0


if __name__ == "__main__":
    sys.exit(main())
