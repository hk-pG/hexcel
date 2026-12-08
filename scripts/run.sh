#!/usr/bin/env bash
# Build and launch Hexcel.
# Runs `mvn install` from the repository root, then starts the jar found in
# target/. The jar name follows the version in pom.xml, so it is resolved at
# runtime instead of being hard-coded. Extra arguments are passed to the app:
#
#   scripts/run.sh path/to/file.bin
set -eu
script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
cd -- "$script_dir/.." || exit 1

if ! command -v mvn >/dev/null 2>&1; then
  echo "mvn not found on PATH." >&2
  exit 1
fi

mvn install

jar=
while IFS= read -r candidate; do
  if [ -z "$jar" ] || [ "$candidate" -nt "$jar" ]; then
    jar=$candidate
  fi
done < <(find target -maxdepth 1 -type f -name '*.jar' \
  ! -name '*-sources.jar' ! -name '*-javadoc.jar' ! -name 'original-*')

if [ -z "$jar" ]; then
  echo "No application jar found in target/." >&2
  exit 1
fi

echo "Launching $jar"
exec java -jar "$jar" "$@"
