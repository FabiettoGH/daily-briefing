#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

cd "$ANDROID_DIR"

echo "==> [1/3] Running Android unit tests & dumping real injected HTML..."
./gradlew testDebugUnitTest

echo "==> [2/3] Running headless Chromium WebView simulation (JS + Geometry + Screenshots)..."
node "$SCRIPT_DIR/verify_webview_chrome.mjs" "$ANDROID_DIR/app/build/webview-verify"

echo "==> [3/3] Assembling debug APK..."
./gradlew assembleDebug

echo "ALL CHECKS PASSED. APK ready at: $ANDROID_DIR/app/build/outputs/apk/debug/app-debug.apk"
