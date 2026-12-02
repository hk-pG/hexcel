#!/usr/bin/env bash
# Manual code health check. Exit status follows Maven:
# 0 when the build and tests pass, even if PMD or CPD report findings.
# Bash 3.2 (macOS) and Linux. Parsing uses the JDK already required to build.
set -u
script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
cd -- "$script_dir/.." || exit 1

mvn -B -Pmetrics clean test pmd:pmd pmd:cpd
status=$?

java scripts/HealthSummary.java "$PWD"
summary_status=$?
if [ "$summary_status" -ne 0 ] && [ "$status" -eq 0 ]; then
  status=$summary_status
fi

exit "$status"
