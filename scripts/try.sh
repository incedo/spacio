#!/bin/bash
# Start de gebouwde app met de nagebootste thuismap uit testbestanden/, los van je eigen bestanden en instellingen.
cd "$(dirname "$0")/.."
[ -d testbestanden/mac ] || python3 scripts/test-files.py testbestanden
export SPACIO_HOME="$PWD/testbestanden/mac" SPACIO_DATA_DIR="$PWD/testbestanden/data"
[ -d /Applications/Spacio.app ] || scripts/build-app.sh
exec /Applications/Spacio.app/Contents/MacOS/Spacio
