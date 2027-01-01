#!/bin/bash
# Maakt de beelden voor de site opnieuw, in docs/images. Gebruikt een verzonnen thuismap en raakt je eigen bestanden niet.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
python3 scripts/site-files.py "$work/home" > /dev/null
SPACIO_SITE_HOME="$work/home" SPACIO_SITE_SCREENS="$work/beelden" ./gradlew -q :app:test --tests '*SiteScreensTest' --rerun
mkdir -p docs/images
for image in "$work"/beelden/*.png; do
    sips -s format jpeg -s formatOptions 82 "$image" --out "docs/images/$(basename "$image" .png).jpg" > /dev/null
done
ls -lh docs/images
