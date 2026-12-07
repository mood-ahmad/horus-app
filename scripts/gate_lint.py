#!/usr/bin/env python3
"""Lint gate for the Horus release build.

The tree carries a long tail of existing lint findings, most of them translations that were never
written for the nine locales. Blocking a build on those would block every build forever, and
ignoring lint entirely would let a real error through. So this compares the report against
`scripts/lint-baseline.txt`, which records the findings that already existed when the gate was
written, and fails only on findings that are new.

Refresh the baseline only when a finding is deliberately accepted; never to make a build pass.

Usage: python3 scripts/gate_lint.py <lint-results.xml>
"""
import sys
import xml.etree.ElementTree as ET
import os

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASELINE = os.path.join(REPO, "scripts", "lint-baseline.txt")
BLOCKING = ("Fatal", "Error")


def load_baseline():
    if not os.path.isfile(BASELINE):
        return set()
    with open(BASELINE) as handle:
        return {line.strip() for line in handle if line.strip()}


def main():
    if len(sys.argv) < 2 or not os.path.isfile(sys.argv[1]):
        print("FAIL lint - no lint report was produced")
        return 1

    known = load_baseline()
    root = ET.parse(sys.argv[1]).getroot()
    new_issues = []
    known_blocking = 0
    warnings = 0
    for issue in root.findall("issue"):
        severity = issue.get("severity")
        if severity == "Warning":
            warnings += 1
        if severity not in BLOCKING:
            continue
        loc = issue.find("location")
        if loc is None:
            new_issues.append("%s (no location): %s" % (issue.get("id"), issue.get("message")))
            continue
        path = loc.get("file", "")
        rel = path.split("/horus-app/")[-1] if "/horus-app/" in path else path
        key = "%s|%s|%s" % (issue.get("id"), rel, loc.get("line", ""))
        if key in known:
            known_blocking += 1
        else:
            new_issues.append("%s at %s:%s: %s" % (issue.get("id"), rel, loc.get("line", ""), issue.get("message")))

    if new_issues:
        for item in new_issues:
            print("FAIL lint - " + item)
        print("FAIL lint - %d new blocking findings, %d known" % (len(new_issues), known_blocking))
        return 1

    print("PASS lint - 0 new blocking findings (%d known and accepted), %d warnings" % (known_blocking, warnings))
    return 0


if __name__ == "__main__":
    sys.exit(main())
