#!/bin/bash
# Bouwt de app, ondertekent hem en zet hem in /Applications.
# Met een Apple Development-certificaat herkent macOS een nieuwe versie als dezelfde app en blijft de schijftoegang staan.
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew -q :app:createDistributable
app=$(ls -d app/build/uitvoer/main/app/*.app)
name=$(basename "$app")
certificate=$(security find-identity -v -p codesigning | awk '/"Apple Development:/ { print $2; exit }')
if [ -n "$certificate" ]; then
    codesign --force --deep --options runtime --preserve-metadata=entitlements --sign "$certificate" "$app"
else
    echo "Geen Apple Development-certificaat gevonden. De schijftoegang vervalt bij deze versie."
fi
codesign --verify --deep --strict "$app"
# Een ander exemplaar mag blijven draaien. Alleen wat zelf uit /Applications draait, wordt nooit onder de gebruiker vervangen.
if pgrep -f "^/Applications/$name/Contents/MacOS/" > /dev/null; then
    ditto -c -k --keepParent "$app" "app/build/uitvoer/${name%.app}.zip"
    rm -rf "$app"
    echo "$name draait nog. Sluit hem en start dit script opnieuw. De nieuwe versie staat zolang ingepakt in app/build/uitvoer."
    exit 1
fi
# Eén exemplaar op een vaste plek, want daar hoort de schijftoegang bij.
rm -rf "/Applications/$name"
ditto "$app" "/Applications/$name"
rm -rf "$app"
echo "Klaar: /Applications/$name"
