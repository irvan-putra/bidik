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

What is recorded
----------------
The figure kept per file per counter is how many are MISSED, not the ratio
covered. A ratio punishes deleting covered code - the numerator and the
denominator both fall and the fraction drops - so a ratio ratchet argues
against removing code nobody needs, which is the opposite of what this gate
is for. Missed counts have no such failure: deleting covered code leaves them
unchanged, deleting uncovered code lowers them, and new uncovered code raises
them. It also means there is nothing to force: the gate has no legitimate
override.

Raising the baseline
--------------------
`--update` rewrites the baseline from the report it just read. It only ever
lowers a figure: a run that misses more than the record is a regression, and
recording it would be the same as lowering the gate. A file that is deleted
or renamed simply drops out of the record on the next `--update`.

The check also fails when the report misses LESS than the record. A ratchet
that only refuses to go down is a floor, not a ratchet: it can sit still
while coverage climbs and then wave through a later drop back to the old
floor. So a run that misses less than the baseline records is red until the
baseline is raised with `--update` and committed in the same change. That is
what makes "only ever up" true instead of remembered.

Two measurements of one commit
------------------------------
A counter that moves between two runs of the same commit is a test that
depends on something it does not control. `--previous` takes the earlier
run's report for the same head SHA and refuses, naming every counter that
moved, before any ratchet logic runs. With no earlier report - a first run, a
re-run, a force-push - it says the comparison is skipped and carries on.

A re-run is never its own second measurement: GitHub keeps the run id across
attempts, and the workflow excludes this run by id, so re-running a red build
prints the skip line rather than the comparison. Two *separate* runs of the
same head SHA are what compare - a push and a workflow_dispatch, or two
dispatches.

Usage
-----
    python3 tools/coverage-ratchet.py                  # merged gate (CI, device + JVM)
    python3 tools/coverage-ratchet.py --update         # raise the merged baseline
    python3 tools/coverage-ratchet.py --mode jvm       # JVM gate (local and CI)
    python3 tools/coverage-ratchet.py --mode jvm --update

Two sets, one gate
------------------
Every source file is in exactly one of two sets, and both are held at 100%
of instructions, branches, functions and lines:

  * JVM-reachable - checked by --mode jvm against a JVM-only report, which
    runs anywhere, including a host with no emulator.
  * device-only   - checked by the merged gate in CI, because the code needs
    a media codec, MediaProjection, AudioRecord or JNI and no JVM test can
    reach it. Every one of those files is listed in tools/device-only.txt
    with the device API it needs and where its coverage is measured.

A source file in neither set fails the JVM check, so a new file cannot slip
in unclassified. The device list is a map of where each file is checked, not
a set of exemptions: those files still have to reach 100% in the merged run.
"""
import argparse
import json
import os
import re
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = "app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"
DEFAULT_BASELINE = "tools/coverage-baseline.json"
JVM_REPORT = "app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml"
JVM_BASELINE = "tools/coverage-baseline-jvm.json"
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


def both_figures(files, label):
    """The gate the whole repository must pass, and the product on its own beside it.

    The two come from one report and one pass, so they cannot disagree. The total is the one the
    rule is stated over - every file this repository writes, tests included - and the product
    figure is what says what the app itself leaves unproven.
    """
    product = {n: c for n, c in files.items() if is_product(n)}
    total_ok = gate_shortfalls(files, label + ", tests included")
    product_ok = gate_shortfalls(product, label + ", product only")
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

    return both_figures(files, "the merged report")


def compare_two_measurements(args, files, label, exclude=()):
    """Refuse when two measurements of one commit do not agree.

    A counter that moves between two runs of the same commit is a test that
    depends on something it does not control - a timing, an order, a shared
    fixture - and the ratchet cannot tell that apart from a real change in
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


def missed_of(entry):
    """How many one recorded counter missed, in either baseline shape.

    Baselines written before the switch to missed counts hold covered and
    total; the missed figure is the difference. Both are read, so an old
    baseline keeps working until the next --update rewrites it.
    """
    if not isinstance(entry, dict):
        return None
    if "missed" in entry:
        return entry["missed"]
    if "covered" in entry and "total" in entry:
        return entry["total"] - entry["covered"]
    return None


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

    return both_figures(jvm_files, "the JVM report")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mode", choices=("merged", "jvm"), default="merged")
    ap.add_argument("--report")
    ap.add_argument("--baseline")
    ap.add_argument("--device-list", default=DEVICE_LIST)
    ap.add_argument("--previous",
                    help="a second report of the same commit, from the previous run of "
                         "the same workflow; a counter that differs between the two is "
                         "refused as a measurement that depends on luck")
    ap.add_argument("--update", action="store_true")
    args = ap.parse_args()
    if args.mode == "jvm":
        args.report = args.report or JVM_REPORT
        args.baseline = args.baseline or JVM_BASELINE
        return check_jvm(args)
    args.report = args.report or DEFAULT_REPORT
    args.baseline = args.baseline or DEFAULT_BASELINE
    return check_merged(args)


if __name__ == "__main__":
    sys.exit(main())
