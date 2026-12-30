#!/bin/bash
# Alle controles die een wijziging moet doorstaan: stijl en fouten, alle tests, en geen sleutels in de git-geschiedenis.
set -euo pipefail
cd "$(dirname "$0")/.."
if command -v gitleaks > /dev/null; then
    gitleaks git --no-banner --redact .
else
    echo "gitleaks ontbreekt, dus er is niet op sleutels en wachtwoorden gecontroleerd (brew install gitleaks)."
fi
./gradlew --parallel --continue check koverLog
