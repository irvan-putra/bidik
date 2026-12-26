#!/usr/bin/env python3
"""Write this run's coverage point into coverage-history.json through the contents API.

The record step in the coverage workflow does not commit anything. It writes this run's
point to an artifact, and this script - run by the recorder workflow from the default
branch - puts that one file into the repository with a single-file commit.

Irvan, app chat 2026-12-27 01:20: a workflow can only run the tree of the commit that was
pushed, so a guard inside the checkout can be reverted by the very checkout that needs it,
which is what deleted test files in sapa and bidik three times on 27 December 2026. This
script never checks out a tree and never commits one: it reads the file through the API,
appends the points that are not there yet, and writes that file back. It can touch nothing
else by construction, and its own definition comes from the default branch.

    python3 tools/record_coverage_point.py --point point/point.json

Environment: GITHUB_TOKEN (contents: write), GITHUB_REPOSITORY, GITHUB_API_URL.
Exits non-zero on any failure. There is no fallback that commits a tree.
"""
import argparse
import base64
import json
import os
import sys
import urllib.error
import urllib.request

HISTORY = "coverage-history.json"


def api(method, url, token, body=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Authorization", "Bearer " + token)
    req.add_header("Accept", "application/vnd.github+json")
    if data is not None:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")
        raise SystemExit("record_coverage_point: %s %s failed: HTTP %s %s"
                         % (method, url, e.code, detail))
    except urllib.error.URLError as e:
        raise SystemExit("record_coverage_point: %s %s failed: %s" % (method, url, e.reason))


def main(argv=None):
    ap = argparse.ArgumentParser(description="write this run's coverage point through the API")
    ap.add_argument("--point", required=True, help="the artifact this run uploaded")
    ap.add_argument("--history", default=HISTORY)
    ap.add_argument("--branch", default=None, help="defaults to the repository's default branch")
    args = ap.parse_args(argv)

    token = os.environ.get("GITHUB_TOKEN")
    repo = os.environ.get("GITHUB_REPOSITORY")
    if not token or not repo:
        print("record_coverage_point: GITHUB_TOKEN and GITHUB_REPOSITORY are required", file=sys.stderr)
        return 2
    api_url = os.environ.get("GITHUB_API_URL", "https://api.github.com")

    if not os.path.exists(args.point):
        # A coverage run that measured nothing - no report to read - uploads no artifact, and that
        # is not a failure of the recorder. Anything else about the file is.
        print("record_coverage_point: this run uploaded no point, so nothing is recorded")
        return 0
    try:
        with open(args.point, encoding="utf-8") as f:
            incoming = json.load(f)
    except (OSError, ValueError) as e:
        print("record_coverage_point: cannot read %s: %s" % (args.point, e), file=sys.stderr)
        return 1
    points = incoming.get("points") or []
    if not points:
        print("record_coverage_point: %s carries no point, so nothing is recorded" % args.point,
              file=sys.stderr)
        return 1

    branch = args.branch
    if not branch:
        info = api("GET", "%s/repos/%s" % (api_url, repo), token)
        branch = info.get("default_branch") or "main"

    url = "%s/repos/%s/contents/%s?ref=%s" % (api_url, repo, args.history, branch)
    try:
        current = api("GET", url, token)
        content = base64.b64decode(current["content"]).decode("utf-8")
        doc = json.loads(content)
        sha = current["sha"]
    except SystemExit as e:
        if "HTTP 404" not in str(e):
            raise
        doc, sha = {"started": points[0].get("run_at", "")[:10], "points": []}, None

    have = {p.get("run_id") for p in doc.get("points", [])}
    added = [p for p in points if p.get("run_id") not in have]
    if not added:
        print("record_coverage_point: run %s is already recorded" % points[0].get("run_id"))
        return 0
    doc.setdefault("points", []).extend(added)
    doc["points"].sort(key=lambda p: (p.get("run_at") or "", p.get("run_id") or ""))

    body = {
        "message": "chore: record this run's coverage",
        "content": base64.b64encode((json.dumps(doc, indent=1) + "\n").encode("utf-8")).decode("ascii"),
        "branch": branch,
    }
    if sha:
        body["sha"] = sha
    api("PUT", "%s/repos/%s/contents/%s" % (api_url, repo, args.history), token, body)
    print("record_coverage_point: wrote %d point(s) for run %s into %s"
          % (len(added), added[0].get("run_id"), args.history))
    return 0


if __name__ == "__main__":
    sys.exit(main())
