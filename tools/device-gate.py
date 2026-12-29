#!/usr/bin/env python3
"""The device gate: the merged report, minus what a list of located entries explains.

Why this is a script and not jacoco's rule
------------------------------------------
jacoco's violationRules judge a whole bundle against one ratio, and they cannot subtract a
single line. The merged report is the only one that holds the code that runs only on a
device, so it is the report this gate reads - but part of that code cannot run on a working
phone: an EGL check that exists for a driver that misbehaves, a stall deadline that exists
for a codec that hangs. A ratio gate can only answer those by excluding a whole file, which
is a lie about a file that is mostly measured.

So the allowance is located rather than blanket. tools/unreachable-ranges.json names the
file, the measure, the line, how many that measure is short there, and what would have to
break for the line to run. This gate subtracts exactly what the list explains and fails on
everything else. With an empty list it is the same 1.0 on lines and branches, over the same
report, that jacoco's rule was.

What keeps the list honest
--------------------------
- A file short by more than the list explains fails, naming the lines it is short on, so a
  new gap cannot hide behind an old entry.
- An entry whose lines are no longer missed fails: the list cannot go stale.
- An entry must explain exactly the lines it names. `short` is checked against the report
  rather than trusted, so an entry cannot claim a count its own lines do not carry.
- An entry for a file the report does not contain fails, so a renamed or deleted file drops
  out visibly instead of sitting in the list forever.
- A reason is required, and it has to say what would have to break for the line to run. An
  entry that cannot say that is a line nobody has understood, not a line nobody can reach.
- An entry may carry an `unverified` block instead of a proof, for a line whose trigger is a crafted
  input whose platform behaviour nobody has watched. It must name the issue it is recorded under and
  what would settle it, and the run reports how many explained lines and branches are unverified
  separately from the grounded ones - so a doubt is visible as a doubt and its count cannot grow
  quietly behind a healthy total.
- A single line inside a grounded entry can carry its own `unverified` block, with the same two
  fields. A file that has both kinds of line needs one entry, not two, so the doubt has to be
  sayable per line; without that the choice was to mark a grounded proof a doubt or to leave the
  doubt dark, and both are worse than the truth.
"""

import argparse
import json
import os
import sys
import xml.etree.ElementTree as ET

MEASURES = ("lines", "branches")
DEFAULT_REPORT = "app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"
DEFAULT_LIST = "tools/unreachable-ranges.json"


def read_report(path):
    """Per source file: the lines carrying a missed instruction, and missed branches by line.

    A line is counted as missed for this gate when any instruction on it was missed, which is
    the finer reading of the two the report supports: the LINE ratio calls a line covered when
    one instruction on it ran, so a line can be half measured and still count as covered.
    """
    files = {}
    root = ET.parse(path).getroot()
    for package in root.iter("package"):
        name = package.get("name") or ""
        for source in package.iter("sourcefile"):
            key = f"{name}/{source.get('name')}"
            instructions = {}
            bare = set()
            branches = {}
            for line in source.iter("line"):
                nr = int(line.get("nr"))
                missed = int(line.get("mi") or 0)
                if missed:
                    instructions[nr] = missed
                if int(line.get("ci") or 0) == 0:
                    bare.add(nr)
                missed_branches = int(line.get("mb") or 0)
                if missed_branches:
                    branches[nr] = missed_branches
            files[key] = {"lines": instructions, "bare": bare, "branches": branches}
    return files


def bundle_totals(path):
    """The two counters the gate is stated over, for the run's own record."""
    totals = {}
    root = ET.parse(path).getroot()
    for counter in root.findall("counter"):
        kind = (counter.get("type") or "").lower()
        if kind in ("line", "branch"):
            missed = int(counter.get("missed") or 0)
            covered = int(counter.get("covered") or 0)
            totals[kind] = (covered, missed + covered)
    return totals


def ratio(covered, total):
    return f"{covered}/{total} = {100.0 * covered / total:.2f}%" if total else f"{covered}/{total}"


def load_list(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def entry_problems(entry, files):
    """Everything wrong with one entry, in the words the next person needs."""
    key = entry.get("file")
    measure = entry.get("measure")
    if not key:
        return ["an entry names no file"]
    if measure not in MEASURES:
        return [f"{key}: measure {measure!r} is not one of {', '.join(MEASURES)}"]
    if key not in files:
        return [f"{key}: the report has no such file (renamed, deleted, or not compiled)"]
    ranges = entry.get("ranges") or []
    if not ranges:
        return [f"{key} {measure}: the entry names no line"]

    problems = []
    counted = 0
    for one in ranges:
        line = one.get("line")
        reason = (one.get("reason") or "").strip()
        if not isinstance(line, int):
            problems.append(f"{key} {measure}: a range has no line number")
            continue
        if not reason:
            problems.append(f"{key} {measure} line {line}: no reason saying what has to break")
        one_unverified = one.get("unverified")
        if one_unverified is not None:
            if not isinstance(one_unverified, dict):
                problems.append(
                    f"{key} {measure} line {line}: `unverified` must name an issue and what would settle it"
                )
            else:
                if not isinstance(one_unverified.get("issue"), int):
                    problems.append(
                        f"{key} {measure} line {line}: an unverified line must carry the issue it is recorded under"
                    )
                if not (one_unverified.get("settle") or "").strip():
                    problems.append(
                        f"{key} {measure} line {line}: an unverified line must say what would settle it"
                    )
        if measure == "lines":
            if line not in files[key]["lines"]:
                problems.append(f"{key} lines {line}: that line is not missed any more")
            else:
                counted += 1
        else:
            missed = files[key]["branches"].get(line, 0)
            if not missed:
                problems.append(f"{key} branches {line}: no branch is missed there any more")
            counted += missed

    unverified = entry.get("unverified")
    if unverified is not None:
        if not isinstance(unverified, dict):
            problems.append(f"{key} {measure}: `unverified` must name an issue and what would settle it")
        else:
            issue = unverified.get("issue")
            settle = (unverified.get("settle") or "").strip()
            if not isinstance(issue, int):
                problems.append(f"{key} {measure}: an unverified entry must carry the issue number it is recorded under")
            if not settle:
                problems.append(f"{key} {measure}: an unverified entry must say what would settle it")

    short = entry.get("short")
    if short != counted:
        problems.append(
            f"{key} {measure}: the entry says {short} short but its own lines carry {counted}"
        )
    return problems


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--report", default=DEFAULT_REPORT, help="the merged jacoco XML")
    parser.add_argument("--list", default=DEFAULT_LIST, help="the located entries")
    args = parser.parse_args()

    if not os.path.exists(args.report):
        print(f"no merged report at {args.report}: the device step produced nothing to judge")
        return 1
    if not os.path.exists(args.list):
        print(f"no located list at {args.list}: a located gap cannot be told from an unexplained one")
        return 1

    files = read_report(args.report)
    entries = load_list(args.list).get("ranges") or []

    problems = []
    seen = set()
    allowed_lines = {}
    allowed_branches = {}
    for entry in entries:
        key = (entry.get("file"), entry.get("measure"))
        if key in seen:
            problems.append(f"{key[0]} {key[1]}: more than one entry for the same file and measure")
        seen.add(key)
        problems.extend(entry_problems(entry, files))
        if key[1] == "lines":
            allowed_lines.setdefault(key[0], set()).update(
                one["line"] for one in entry.get("ranges") or [] if isinstance(one.get("line"), int)
            )
        elif key[1] == "branches":
            allowed_branches.setdefault(key[0], set()).update(
                one["line"] for one in entry.get("ranges") or [] if isinstance(one.get("line"), int)
            )

    totals = bundle_totals(args.report)
    covered_lines, total_lines = totals.get("line", (0, 0))
    covered_branches, total_branches = totals.get("branch", (0, 0))
    explained_lines = sum(len(lines) for lines in allowed_lines.values())
    explained_branches = sum(
        files[key]["branches"].get(line, 0)
        for key, lines in allowed_branches.items()
        for line in lines
    )
    def entry_unverified_lines(entry):
        ranges = [one for one in entry.get("ranges") or [] if isinstance(one.get("line"), int)]
        if entry.get("unverified") is not None:
            return len(ranges)
        return len([one for one in ranges if one.get("unverified") is not None])

    unverified_lines = sum(
        entry_unverified_lines(entry)
        for entry in entries
        if entry.get("measure") == "lines"
    )
    unverified_branches = sum(
        files[entry["file"]]["branches"].get(one["line"], 0)
        for entry in entries
        if entry.get("measure") == "branches"
        for one in entry.get("ranges") or []
        if isinstance(one.get("line"), int)
        and (entry.get("unverified") is not None or one.get("unverified") is not None)
    )
    missed_lines = sum(len(f["lines"]) for f in files.values())
    missed_branches = sum(sum(f["branches"].values()) for f in files.values())

    print(f"merged report: lines {ratio(covered_lines, total_lines)}, "
          f"branches {ratio(covered_branches, total_branches)}")
    print(f"missed, as this gate reads it: {missed_lines} lines carry a missed instruction, "
          f"{missed_branches} branches are missed")
    print(f"located entries explain {explained_lines} of those lines and "
          f"{explained_branches} of those branches")
    if unverified_lines or unverified_branches:
        issues = set()
        for entry in entries:
            block = entry.get("unverified")
            if isinstance(block, dict) and isinstance(block.get("issue"), int):
                issues.add(block["issue"])
            for one in entry.get("ranges") or []:
                block = one.get("unverified")
                if isinstance(block, dict) and isinstance(block.get("issue"), int):
                    issues.add(block["issue"])
        named = ", ".join(f"#{i}" for i in sorted(issues)) or "no issue named"
        print(f"  of those, {unverified_lines} lines and {unverified_branches} branches are "
              f"UNVERIFIED - a doubt recorded under {named}, not a proof")
    explained_instructions = sum(
        1
        for key, lines in allowed_lines.items()
        for line in lines
        if line in files[key]["bare"]
    )
    explained_branch_misses = sum(
        files[key]["branches"].get(line, 0)
        for key, lines in allowed_branches.items()
        for line in lines
    )

    shortfalls = []
    for key in sorted(files):
        unexplained_lines = sorted(set(files[key]["lines"]) - allowed_lines.get(key, set()))
        unexplained_branches = sum(
            missed
            for line, missed in files[key]["branches"].items()
            if line not in allowed_branches.get(key, set())
        )
        if unexplained_lines:
            shortfalls.append(
                f"  {key} lines: {len(unexplained_lines)} missed and not explained "
                f"(lines {', '.join(str(n) for n in unexplained_lines)})"
            )
        if unexplained_branches > 0:
            shortfalls.append(
                f"  {key} branches: {unexplained_branches} missed and not explained"
            )

    if problems or shortfalls:
        print("device gate FAILED")
        for message in problems:
            print("  list: " + message)
        for message in shortfalls:
            print(message)
        if shortfalls:
            print(
                "Every line and branch of every file is either covered or explained by a located "
                "entry that says what would have to break for it to run: write the test, or add "
                "the entry with its reason."
            )
        return 1

    if explained_lines or explained_branches:
        print(
            f"judged as if explained: lines "
            f"{ratio(covered_lines + explained_instructions, total_lines)}, "
            f"branches {ratio(covered_branches + explained_branch_misses, total_branches)}"
        )
    print("device gate ok: every line and branch is covered or explained by a located entry")
    return 0


if __name__ == "__main__":
    sys.exit(main())
