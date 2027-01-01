#!/usr/bin/env python3
"""Fill `source` on the points already recorded in this repository's coverage history, once.

Every point already carries the commit it was measured at, so its source hash can be computed
after the fact with the same function the recorder uses, over the same measured paths. This runs
one time, in a full clone, when the ratchet starts comparing by source: without it every point
is incomparable and the tolerance stays at 0.00 until two runs happen to share a source.

It adds one key per point and nothing else. No figure, no floor and no scope is touched, and a
point whose commit or path cannot be resolved here is left exactly as it was and counted, never
guessed.

    python3 ci/backfill_source.py --source-path app
    python3 ci/backfill_source.py --source-path pieces/grow/src --source-path plugins/animate
"""
import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(ROOT, "tools"))

import coverage_point  # noqa: E402


def main(argv=None):
    ap = argparse.ArgumentParser(description="fill the source hash on recorded coverage points")
    ap.add_argument("--history", default=os.path.join(ROOT, "coverage-history.json"))
    ap.add_argument("--source-path", action="append", default=[], required=True,
                    help="a path this repository's coverage tool measures, or SLICE=PATH for one "
                         "slice of a multi-slice point (repeatable)")
    ap.add_argument("--dry-run", action="store_true", help="report what would be filled, write nothing")
    args = ap.parse_args(argv)

    with open(args.history, encoding="utf-8") as handle:
        document = json.load(handle)

    plain = [value for value in args.source_path if "=" not in value]
    by_slice = {}
    for value in args.source_path:
        if "=" in value:
            name, path = value.split("=", 1)
            by_slice.setdefault(name, []).append(path)

    filled = 0
    already = 0
    unresolved = 0
    for point in document.get("points", []):
        commit = point.get("commit")
        wanted = [("point", point, plain)]
        for entry in point.get("slices") or []:
            wanted.append((entry.get("slice"), entry, by_slice.get(entry.get("slice"), [])))
        for name, target, paths in wanted:
            if target.get("source") or not paths:
                if target.get("source"):
                    already += 1
                continue
            source = coverage_point.source_hash(commit, paths)
            if not source:
                unresolved += 1
                continue
            target["source"] = source
            filled += 1

    if not args.dry_run and filled:
        with open(args.history, "w", encoding="utf-8") as handle:
            json.dump(document, handle, indent=1)
            handle.write("\n")

    print("backfill_source: %d filled, %d already carried one, %d could not be resolved"
          % (filled, already, unresolved))
    if unresolved:
        print("backfill_source: the unresolved points are left exactly as they were; their commit "
              "or a measured path is not in this clone")
    return 0


if __name__ == "__main__":
    sys.exit(main())
