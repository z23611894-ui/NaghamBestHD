#!/usr/bin/env sh
# Lightweight Gradle bootstrapper for this project (the binary wrapper JAR is not required).
set -eu
PROJECT_DIR="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
GRADLE_VERSION="8.13"
GRADLE_USER_HOME="${GRADLE_USER_HOME:-$HOME/.gradle}"
INSTALL_DIR="$GRADLE_USER_HOME/nagham-wrapper/gradle-$GRADLE_VERSION"
GRADLE_BIN="$INSTALL_DIR/bin/gradle"

if [ -x "$GRADLE_BIN" ]; then
  exec "$GRADLE_BIN" -p "$PROJECT_DIR" "$@"
fi
if command -v gradle >/dev/null 2>&1; then
  exec gradle -p "$PROJECT_DIR" "$@"
fi

mkdir -p "$GRADLE_USER_HOME/nagham-wrapper"
ARCHIVE="$GRADLE_USER_HOME/nagham-wrapper/gradle-$GRADLE_VERSION-bin.zip"
URL="https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
echo "Gradle $GRADLE_VERSION غير موجود؛ سيتم تنزيله لأول مرة من الموقع الرسمي."
if command -v curl >/dev/null 2>&1; then
  curl -fL --retry 2 "$URL" -o "$ARCHIVE"
elif command -v wget >/dev/null 2>&1; then
  wget -O "$ARCHIVE" "$URL"
else
  echo "يلزم تثبيت curl أو wget لتنزيل Gradle." >&2
  exit 1
fi
if ! command -v unzip >/dev/null 2>&1; then
  echo "يلزم تثبيت unzip لفك Gradle." >&2
  exit 1
fi
TMP="$GRADLE_USER_HOME/nagham-wrapper/unpack"
rm -rf "$TMP"
mkdir -p "$TMP"
unzip -q "$ARCHIVE" -d "$TMP"
rm -rf "$INSTALL_DIR"
mv "$TMP/gradle-$GRADLE_VERSION" "$INSTALL_DIR"
rm -rf "$TMP"
exec "$GRADLE_BIN" -p "$PROJECT_DIR" "$@"
