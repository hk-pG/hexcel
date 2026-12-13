#!/usr/bin/env bash
# Only needed after editing site/logo.svg. Requires Inkscape and ImageMagick.
set -eu
cd "$(dirname "$0")/.."
out=src/main/resources/icons
mkdir -p "$out"
files=()
for size in 16 24 32 48 64 128 256; do
    file="$out/hexcel-$size.png"
    inkscape site/logo.svg --export-width="$size" --export-filename="$file"
    files+=("$file")
done
convert "${files[@]}" config/hexcel.ico
