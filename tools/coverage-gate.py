"""The coverage gate: 100 on every measure, over the JVM report and the merged one.

Irvan, 28 December 2026: "no rachet please". There is no baseline, no record to update and
nothing to lower. Every source file this repository writes is held at 100% of instructions,
branches, functions and lines, with no exclusions and no ignore list. A file at zero fails like
any other, and a new file starts at whatever it actually covers rather than disappearing into an
average. The only ways to green are to write the test or to delete the code a test cannot reach.

The bar changed on 31 December 2026 (Irvan: "let's rachet them and let's see how many red we
will still have"). This script still measures and still names every shortfall, and it still
refuses a device list that nothing measures, but with --ratchet it does not fail on the
shortfalls themselves: ci/coverage_ratchet.py holds the best each slice has recorded and fails
only when a measure falls below that by more than the measurement's own noise. 100 stays the
goal, not the failing gate. Without --ratchet this is the 27 December gate, and it is still
what --mode jvm runs when nothing asks for the ratchet.

Per file, not only the total: a total alone lets a new file at zero hide behind a file that
improved.

Two sets, one gate
------------------
Every source file is in exactly one of two sets, and both are held at 100%:

  * JVM-reachable - checked by --mode jvm against a JVM-only report, which runs anywhere,
    including a host with no emulator.
  * device-only - the files tools/device-only.txt names, measured by the instrumented classes
    in the merged report. An entry there names the androidTest class that measures it, and that
    class has to exist: the list is where a file is measured, not an exemption, and a file that
    no measurement reaches fails the gate instead of dropping out of it.

The merged run checks every file, both sets together.

Two measurements of one commit
------------------------------
A counter that moves between two runs of the same commit is a test that
depends on something it does not control. `--previous` takes the earlier
run's report for the same head SHA and refuses, naming every counter that
moved, before the gate itself runs. With no earlier report - a first run, a
re-run, a force-push - it says the comparison is skipped and carries on.

A re-run is never its own second measurement: GitHub keeps the run id across
attempts, and the workflow excludes this run by id, so re-running a red build
prints the skip line rather than the comparison. Two *separate* runs of the
same head SHA are what compare - a push and a workflow_dispatch, or two
dispatches.

Usage
-----
    python3 tools/coverage-gate.py                  # merged gate (CI, device + JVM)
    python3 tools/coverage-gate.py --mode jvm       # JVM gate (local and CI)
    python3 tools/coverage-gate.py --mode jvm --previous earlier.xml
"""

import argparse
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = "app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"
JVM_REPORT = "app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml"
DEVICE_LIST = "tools/device-only.txt"
ANDROID_TEST_DIR = "app/src/androidTest"

# JaCoCo's XML calls the function counter METHOD; Gradle's verification rules
# call the same counter FUNCTION. The report is read here, so the XML name is
# what counts, and it is printed as "functions" because that is the measure.
COUNTERS = ("INSTRUCTION", "BRANCH", "METHOD", "LINE")
LABEL = {"INSTRUCTION": "instructions", "BRANCH": "branches",
         "METHOD": "functions", "LINE": "lines"}


def read_report(path):
    """Missed and covered for every source file and for the run, per counter."""
    root = ET.parse(path).getroot()
    files = {}
    for pkg in root.iter("package"):
        pkg_name = pkg.get("name", "")
        for sf in pkg.iter("sourcefile"):
            counts = {t: (0, 0) for t in COUNTERS}
            for c in sf:
                if c.tag == "counter" and c.get("type") in counts:
                    counts[c.get("type")] = (int(c.get("missed") or 0),
                                             int(c.get("covered") or 0))
            files[pkg_name + "/" + sf.get("name")] = counts
    total = {t: (0, 0) for t in COUNTERS}
    for c in root:
        if c.tag == "counter" and c.get("type") in total:
            total[c.get("type")] = (int(c.get("missed") or 0),
                                    int(c.get("covered") or 0))
    return files, total


def read_device_list(path):
    """`package/File.kt | the device API it needs and where it is measured`."""
    entries = {}
    with open(path) as fh:
        for raw in fh:
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            name, _, why = line.partition("|")
            entries[name.strip()] = why.strip()
    return entries


def android_test_classes(root=ANDROID_TEST_DIR):
    """Every test class name that exists under app/src/androidTest."""
    names = set()
    for dirpath, _, files in os.walk(root):
        for f in files:
            if f.endswith(".kt") or f.endswith(".java"):
                names.add(f.rsplit(".", 1)[0])
    return names


def unmeasured_device_entries(device, root=ANDROID_TEST_DIR):
    """Device entries that do not name an androidTest class that exists.

    The device list is where a file is measured, not an exemption, so an entry
    that names no test - or names one that is not there - is a file nobody
    measures. That fails the check rather than sitting in the list quietly.
    """
    classes = android_test_classes(root)
    problems = []
    for name, why in sorted(device.items()):
        named = [w for w in re.findall(r"[A-Za-z_][A-Za-z0-9_]*", why) if w.endswith("Test")]
        if not named:
            problems.append(f"{name}: the entry names no androidTest class")
        elif not any(n in classes for n in named):
            problems.append(f"{name}: names {', '.join(named)}, "
                            f"which is not under {root}/")
    return problems


def summary(total):
    return ", ".join(f"{total[t][1]}/{total[t][0] + total[t][1]} {LABEL[t]}"
                     for t in COUNTERS)


PRODUCT_ROOTS = ("app/src/main/java",)


def is_product(key):
    """True when that report key is product code, by where the file sits in the tree."""
    pkg, _, name = key.rpartition("/")
    return any(
        os.path.exists(os.path.join(root, pkg, name)) for root in PRODUCT_ROOTS
    )


def totals_of(files):
    """The four measures over the files this pass judged, as the ratchet reads them.

    Summed from the per-file counters rather than read from the report root: the root carries
    every class the report holds, and --mode jvm judges a subset of it. A floor taken from one
    scope and a run judged in another is the comparison this avoids.
    """
    out = {}
    for measure, counter in (("statements", "INSTRUCTION"), ("branches", "BRANCH"),
                             ("functions", "METHOD"), ("lines", "LINE")):
        missed = sum(c[counter][0] for c in files.values())
        covered = sum(c[counter][1] for c in files.values())
        total = missed + covered
        if total:
            out[measure] = round(100.0 * covered / total, 2)
            # The counts travel with the percentage. A point carrying only a percentage is a
            # measurement of nothing the page can weight: patuh reads lines_total to tell a
            # measured figure from a percentage of zero, and a point without it shows as "no
            # lines measured" on the coverage page even when the run measured plenty.
            out[measure + "_covered"] = covered
            out[measure + "_total"] = total
    return out


def both_figures(files, label, ratchet=False, totals_json=None, scope=None):
    """The gate the whole repository must pass, and the product on its own beside it.

    The two come from one report and one pass, so they cannot disagree. The total is the one the
    rule is stated over - every file this repository writes, tests included - and the product
    figure is what says what the app itself leaves unproven.

    With ratchet=True the shortfalls are printed and the exit code is left to
    ci/coverage_ratchet.py: the bar is the best this repository has recorded, and a run below it
    by more than the measurement's own noise is what fails. The figures are written to
    totals_json so the floor and this run come from one scope.
    """
    if totals_json:
        totals = totals_of(files)
        # The scope these figures were measured in. A floor recorded in one scope cannot be
        # compared with a run judged in another, and ci/coverage_ratchet.py refuses to try; this
        # is what lets it know which scope it is looking at.
        if scope:
            totals["scope"] = scope
        with open(totals_json, "w", encoding="utf-8") as handle:
            json.dump(totals, handle, indent=1)
            handle.write("\n")
    product = {n: c for n, c in files.items() if is_product(n)}
    total_ok = gate_shortfalls(files, label + ", tests included")
    product_ok = gate_shortfalls(product, label + ", product only")
    if ratchet:
        print("the shortfalls above are information: the bar is the best this repository has "
              "recorded, and ci/coverage_ratchet.py is what fails a run")
        return 0
    return 0 if total_ok == 0 and product_ok == 0 else 1


def gate_shortfalls(files, label):
    """Every counter of every file at 100, or the gate fails naming what is missed.

    No baseline, no record to update, nothing to lower: the only ways to green are to write the
    test or to delete the code a test cannot reach.
    """
    short = []
    for n in sorted(files):
        for t in COUNTERS:
            if files[n][t][0]:
                short.append(f"{n} {LABEL[t]}: {files[n][t][0]} of {sum(files[n][t])} not covered")
    if short:
        print(f"coverage gate FAILED on {label}: not every measure is fully covered")
        for message in short[:40]:
            print("  " + message)
        if len(short) > 40:
            print(f"  ... and {len(short) - 40} more")
        print(
            "All four measures are required at 100 on every file this repository writes: write "
            "the test, or delete the code a test cannot reach."
        )
        return 1
    print(f"coverage gate ok on {label}: every measure is fully covered")
    return 0


def check_merged(args):
    """The merged gate: every file, JVM and device, at 100% of what it contains.

    Like the JVM gate it records covered and total per counter and compares the
    ratio, so a file that is split or shrinks does not read as coverage falling.
    A file at zero covered lines still fails: nothing may sit at zero.
    """
    if not os.path.exists(args.report):
        print(f"no merged report at {args.report}: the device step produced nothing to check")
        return 1
    files, total = read_report(args.report)

    if compare_two_measurements(args, files, "merged"):
        return 1

    return both_figures(files, "the merged report", ratchet=args.ratchet,
                        totals_json=args.totals_json, scope="merged")


def compare_two_measurements(args, files, label, exclude=()):
    """Refuse when two measurements of one commit do not agree.

    A counter that moves between two runs of the same commit is a test that
    depends on something it does not control - a timing, an order, a shared
    fixture - and the gate cannot tell that apart from a real change in
    coverage. The workflow hands in the previous run's report for the same head
    SHA. When there is none, say so and carry on: a first run, a re-run and a
    force-push all have nothing to compare against, and none of them is a
    defect in the app.
    """
    if not args.previous:
        print(f"no earlier measurement of this commit to compare against: the {label} "
              f"same-commit check is skipped")
        return 0
    if not os.path.exists(args.previous):
        print(f"no report at {args.previous}: the {label} same-commit check is skipped")
        return 0
    before, _ = read_report(args.previous)
    before = {n: c for n, c in before.items() if n not in exclude}
    moved = []
    for n in sorted(set(files) | set(before)):
        now, then = files.get(n), before.get(n)
        if now is None or then is None:
            moved.append(f"{n}: measured in only one of the two runs")
            continue
        for t in COUNTERS:
            if now[t] != then[t]:
                moved.append(f"{n} {LABEL[t]}: {then[t][0]} missed / {then[t][1]} covered "
                             f"-> {now[t][0]} missed / {now[t][1]} covered")
    if moved:
        print(f"the same commit measured twice disagrees with itself "
              f"({len(moved)} counters):")
        for m in moved:
            print("  " + m)
        print("A counter that moves between two runs of one commit is a test that depends on "
              "something it does not control. Fix the test: coverage by luck is not "
              "coverage.")
        return 1
    print(f"the same commit measured twice agrees: {len(files)} files, every counter "
          f"identical")
    return 0



def check_jvm(args):
    if not os.path.exists(args.report):
        print(f"no JVM report at {args.report}: run :app:jacocoTestReport first")
        return 1
    files, total = read_report(args.report)
    device = read_device_list(args.device_list)
    jvm_files = {n: c for n, c in files.items() if n not in device}

    if compare_two_measurements(args, jvm_files, "JVM", exclude=device):
        return 1

    stale = [n for n in device if n not in files]
    if stale:
        print("tools/device-only.txt lists files the report does not have:")
        for n in stale:
            print(f"  {n}")
        print("Delete the entry if the file is gone, or fix its path.")
        return 1

    unmeasured = unmeasured_device_entries(device)
    if unmeasured:
        print("tools/device-only.txt has entries nothing measures:")
        for n in unmeasured:
            print(f"  {n}")
        print("Every entry names the androidTest class that measures it, and that class "
              "has to exist. The device list is where a file is measured, not an exemption.")
        return 1

    return both_figures(jvm_files, "the JVM report", ratchet=args.ratchet,
                        totals_json=args.totals_json, scope="jvm")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mode", choices=("merged", "jvm"), default="merged")
    ap.add_argument("--report")
    ap.add_argument("--device-list", default=DEVICE_LIST)
    ap.add_argument("--ratchet", action="store_true",
                    help="print the shortfalls but leave the verdict to ci/coverage_ratchet.py, "
                         "which holds the best this repository has recorded")
    ap.add_argument("--totals-json", default=None,
                    help="write the four measures of the scope judged, for the ratchet")
    ap.add_argument("--previous",
                    help="a second report of the same commit, from the previous run of "
                         "the same workflow; a counter that differs between the two is "
                         "refused as a measurement that depends on luck")
    args = ap.parse_args()
    if args.mode == "jvm":
        args.report = args.report or JVM_REPORT
        return check_jvm(args)
    args.report = args.report or DEFAULT_REPORT
    return check_merged(args)


if __name__ == "__main__":
    sys.exit(main())
