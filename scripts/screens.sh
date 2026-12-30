#!/bin/bash
# Klikt door alle schermen op een kopie van testbestanden/ en bewaart de beelden in testbestanden/beelden.
cd "$(dirname "$0")/.."
SPACIO_DEMO="$PWD/testbestanden" SPACIO_SCREENS="$PWD/testbestanden/beelden" ./gradlew -q :app:test --tests '*ScreensTest*' --rerun
