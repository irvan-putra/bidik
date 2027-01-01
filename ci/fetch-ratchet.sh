#!/bin/sh
# Fetch the one coverage ratchet from patuh, at the commit RATCHET_REF names.
#
# The ratchet is not carried in this repository. It is one file, in patuh, fetched at run time, so a
# fix reaches every repository through one bump instead of eight copies drifting apart. The pin is
# the RATCHET_REF line in .github/workflows/coverage.yml, moved by patuh's tools/bump_pins.py in the
# same run that moves the guard pins, and patuh's tools/ratchet_dry_run.py replays the new file
# against every repository's history before that bump.
#
# Writes $RUNNER_TEMP/coverage_ratchet.py (or /tmp outside Actions) and prints the sha it fetched and
# the ref it came from, so a run's log says which file judged it. A fetch that fails exits non-zero:
# a gate that could not be fetched must not read as a gate that passed.
set -eu

ref="${RATCHET_REF:?RATCHET_REF is not set; the pin lives in .github/workflows/coverage.yml}"
out="${RUNNER_TEMP:-/tmp}/coverage_ratchet.py"
url="https://raw.githubusercontent.com/irvan-putra/patuh/$ref/tools/coverage_ratchet.py"

curl -fsSL --retry 3 --retry-delay 2 "$url" -o "$out"
echo "ratchet $(sha256sum "$out" | cut -c1-12) from patuh $ref"
