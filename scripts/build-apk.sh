#!/usr/bin/env bash
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
LOG_FILE="$ROOT/build-apk.log"

if ! command -v java >/dev/null 2>&1; then
  echo "❌ لم يتم العثور على Java. ثبّت JDK 17 أولاً."
  exit 2
fi

JAVA_VERSION="$(java -version 2>&1 | head -n 1)"
echo "🔧 بيئة البناء: $JAVA_VERSION"
echo "🏗️ بدء بناء APK تجريبي..."

set +e
./gradlew --no-daemon clean assembleDebug 2>&1 | tee "$LOG_FILE"
BUILD_STATUS=${PIPESTATUS[0]}
set -e

APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
if [[ $BUILD_STATUS -eq 0 && -s "$APK" ]]; then
  echo "✅ اكتمل البناء بنجاح."
  echo "📦 ملف APK: $APK"
  exit 0
fi

echo "❌ فشل بناء APK. لم يتم إنشاء ملف صالح."
echo "🧾 سجل التفاصيل: $LOG_FILE"
exit 1
