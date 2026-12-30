#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mapfile -t STUBS < <(find "$ROOT/tools/kotlin_smoke_4_49" -name '*.kt' -type f | sort)
kotlinc \
  "${STUBS[@]}" \
  "$ROOT/app/src/main/java/com/pulse/messenger/security/MlsEncryptedRecordVault.kt" \
  "$ROOT/app/src/androidTest/java/com/pulse/messenger/security/MlsEncryptedRecordVaultTest.kt" \
  -d "$TMP/mls-vault-tests-smoke.jar"
echo "Kotlin vault + instrumentation test source compile PASS (minimal Android/AndroidX/JUnit stubs only; not Android SDK build or test execution)."
