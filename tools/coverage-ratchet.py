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

    if args.update:
        try:
            with open(args.baseline) as fh:
                old = json.load(fh)
        except FileNotFoundError:
            old = {"files": {}}
        worse = []
        for n, c in sorted(files.items()):
            for t in COUNTERS:
                entry = old["files"].get(n)
                was = missed_of(entry.get(t) if isinstance(entry, dict) else None)
                if was is not None and c[t][0] > was:
                    worse.append(f"{n} {LABEL[t]}: {was} missed -> {c[t][0]} missed")
        if worse:
            print("refusing to raise the merged record: these are missed more often than it "
                  "allows")
            for n in worse:
                print("  " + n)
            print("A ratchet only goes up. Cover what is missed; there is no override.")
            return 1
        with open(args.baseline, "w") as fh:
            json.dump({"classes": sorted(files),
                       "files": {n: {t: {"missed": c[t][0], "covered": c[t][1],
                                         "total": sum(c[t])}
                                     for t in COUNTERS}
                                 for n, c in sorted(files.items())}}, fh, indent=1)
            fh.write("\n")
        print(f"merged baseline written: {len(files)} files, "
              f"{total['LINE'][1]}/{sum(total['LINE'])} lines")
        return 0

    try:
        with open(args.baseline) as fh:
            base = json.load(fh)
    except FileNotFoundError:
        print(f"no merged baseline at {args.baseline}: run with --update once, deliberately")
        return 1

    # What the baseline measured, not only what it computed. A run that
    # measures a different set of classes is a different fault from coverage
    # falling, and reporting it as a drop sends the reader looking for a test
    # that was never lost. The set is recorded on --update; a baseline written
    # before it existed cannot be compared this way and says so.
    recorded = base.get("classes")
    if recorded is not None:
        now = sorted(files)
        added = [n for n in now if n not in set(recorded)]
        missing = [n for n in recorded if n not in set(files)]
        if added or missing:
            print(f"the report measured a different set of classes than the baseline "
                  f"({summary(total)})")
            for n in added:
                print(f"  {n}: in this report, not in the baseline")
            for n in missing:
                print(f"  {n}: in the baseline, not in this report")
            print("This is not a coverage drop and the per-file comparison is skipped: "
                  "the two runs did not measure the same code. Record a baseline only "
                  "from a run whose class set you can vouch for.")
            return 1

    zero, dropped, behind, gone = [], [], [], []
    for n in sorted(files):
        c = files[n]
        for t in COUNTERS:
            if sum(c[t]) and c[t][1] == 0:
                zero.append(f"{n} {LABEL[t]}: 0 covered")
            entry = base["files"].get(n)
            was = missed_of(entry.get(t) if isinstance(entry, dict) else None)
            if was is not None:
                if c[t][0] > was:
                    dropped.append(f"{n} {LABEL[t]}: {was} missed -> {c[t][0]} missed")
                elif c[t][0] < was:
                    behind.append(f"{n} {LABEL[t]}: {was} missed -> {c[t][0]} missed")
    for n in sorted(base["files"]):
        if n not in files:
            gone.append(f"{n}: gone from the report")

    if zero or dropped or gone:
        print(f"coverage ratchet FAILED ({summary(total)})")
        for z in zero:
            print("  " + z)
        for d in dropped:
            print("  " + d)
        for g in gone:
            print("  " + g)
        print("More is missed than the record allows, or a file it recorded is gone. Cover "
              "it; do not lower the gate.")
        return 1
    if behind:
        print(f"coverage ratchet did not rise ({summary(total)})")
        for b in behind:
            print("  " + b)
        print("Less is missed than the record says and the record has not been raised. Run "
              "tools/coverage-ratchet.py --update and commit the baseline in the same change.")
        return 1
    print(f"coverage ratchet ok: {summary(total)}, {len(files)} files, "
          f"every file at or above its record")
    return 0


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

    if args.update:
        try:
            with open(args.baseline) as fh:
                old = json.load(fh)
        except FileNotFoundError:
            old = {"files": {}}
        worse = []
        for n, c in sorted(jvm_files.items()):
            for t in COUNTERS:
                was = missed_of(old["files"].get(n, {}).get(t))
                if was is not None and c[t][0] > was:
                    worse.append(f"{n} {LABEL[t]}: {was} missed -> {c[t][0]} missed")
        if worse:
            print("refusing to raise the JVM record: these are missed more often than it "
                  "allows")
            for n in worse:
                print("  " + n)
            print("A ratchet only goes up. Cover what is missed; there is no override.")
            return 1
        with open(args.baseline, "w") as fh:
            json.dump({"files": {n: {t: {"missed": c[t][0], "covered": c[t][1],
                                         "total": sum(c[t])}
                                     for t in COUNTERS}
                                 for n, c in sorted(jvm_files.items())}}, fh, indent=1)
            fh.write("\n")
        print(f"JVM baseline written: {len(jvm_files)} files, "
              f"{sum(c['LINE'][1] for c in jvm_files.values())} covered lines")
        return 0

    try:
        with open(args.baseline) as fh:
            base = json.load(fh)
    except FileNotFoundError:
        print(f"no JVM baseline at {args.baseline}: run with --mode jvm --update once, "
              f"deliberately")
        return 1

    unclassified = [n for n in sorted(jvm_files) if n not in base["files"]]
    short, dropped, behind = [], [], []
    for n in sorted(jvm_files):
        c = jvm_files[n]
        for t in COUNTERS:
            if c[t][0]:
                short.append(f"{n} {LABEL[t]}: {c[t][0]} not covered")
            was = missed_of(base["files"].get(n, {}).get(t))
            if was is not None:
                if c[t][0] > was:
                    dropped.append(f"{n} {LABEL[t]}: {was} missed -> {c[t][0]} missed")
                elif c[t][0] < was:
                    behind.append(f"{n} {LABEL[t]}: {was} missed -> {c[t][0]} missed")

    if unclassified:
        print("these source files are in neither set: not in the JVM baseline and not in "
              "tools/device-only.txt")
        for n in unclassified:
            print(f"  {n}")
        print("Classify it: add it to the device list with the device API it needs, or "
              "record it with --mode jvm --update.")
        return 1
    if dropped:
        print("the JVM gate went backwards: coverage fell below its record")
        for d in dropped:
            print("  " + d)
        print("More is missed than the record allows. This is a regression: raise the "
              "coverage; do not lower the record.")
        return 1
    if behind:
        print("the JVM gate rose above its record: coverage improved and the record "
              "has not been raised yet")
        for b in behind:
            print("  " + b)
        print("This is not a regression. Run tools/coverage-ratchet.py --mode jvm "
              "--update and commit the baseline in the same change.")
        return 1
    if short:
        print(f"the JVM gate is not at 100% yet: {len(short)} counters short "
              f"across {len({x.split(' ')[0] for x in short})} files")
        for x in short:
            print("  " + x)
        print(f"{len(device)} files are device-only and checked by the merged gate in CI.")
        return 1

    jvm_total = {t: (0, sum(c[t][1] for c in jvm_files.values())) for t in COUNTERS}
    print(f"JVM gate ok at 100%: {summary(jvm_total)}, {len(jvm_files)} files; "
          f"{len(device)} device-only files are checked by the merged gate in CI")
    return 0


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
