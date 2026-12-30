#!/bin/bash
# Test archiveren op drie tijdelijke schijfkopieën. De NAS-schijf is exFAT, zodat ook een bestandssysteem
# zonder alle Mac-kenmerken aan bod komt. Aan het eind verdwijnen de volumes weer.
set -euo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d "${TMPDIR:-/tmp}/spacio-volumes.XXXXXX")
work=$(cd "$work" && pwd -P)
cleanup() {
    for name in mac nas backup; do
        if mount | grep -qF " on $work/$name "; then hdiutil detach -force "$work/$name" >/dev/null || true; fi
    done
    if ! mount | grep -qF " on $work/"; then rm -rf "$work"; fi
}
trap cleanup EXIT
for spec in mac:APFS nas:ExFAT backup:APFS; do
    name=${spec%%:*}
    mkdir "$work/$name"
    hdiutil create -quiet -size 60m -fs "${spec##*:}" -volname "SPACIO$name" "$work/$name.dmg"
    hdiutil attach -quiet -nobrowse -mountpoint "$work/$name" "$work/$name.dmg"
done
SPACIO_TEST_VOLUMES="$work" ./gradlew :core:jvmTest --tests '*RealVolumesTest*' --tests '*FreezerTest*' --rerun
