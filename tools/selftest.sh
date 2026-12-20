#!/usr/bin/env bash
# Runs the pure-Kotlin engine tests on any PC with kotlinc + Java (no Android needed).
set -e
cd "$(dirname "$0")/.."
S=app/src/main/java/com/halo/ambient
kotlinc $S/Config.kt $S/ColorEngine.kt $S/LedProtocol.kt $S/LedSender.kt tools/SelfTest.kt -include-runtime -d /tmp/halo-selftest.jar
java -jar /tmp/halo-selftest.jar
