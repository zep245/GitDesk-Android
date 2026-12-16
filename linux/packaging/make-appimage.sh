#!/usr/bin/env bash
# Makes one AppImage.
# Usage: make-appimage.sh <jar-arch: x64|arm64> <appimage-arch: x86_64|aarch64> <runtime-file>
# Run from the repository root, after "gradle -p linux fatJar -Parch=...".
set -euo pipefail

JAR_ARCH="$1"
APPIMAGE_ARCH="$2"
RUNTIME="$3"

case "$JAR_ARCH" in
  x64) JRE_ARCH=x64 ;;
  arm64) JRE_ARCH=aarch64 ;;
  *) echo "unknown arch $JAR_ARCH"; exit 1 ;;
esac

WORK="appdir-$APPIMAGE_ARCH"
APPDIR="$WORK/GitDesk.AppDir"
rm -rf "$WORK"
mkdir -p "$APPDIR/usr/lib/gitdesk" "$APPDIR/usr/lib/jre"

# The app
cp "linux/build/libs/GitDesk-$JAR_ARCH.jar" "$APPDIR/usr/lib/gitdesk/GitDesk.jar"

# A Java 17 runtime for this CPU type (Eclipse Temurin)
curl -fsSL "https://api.adoptium.net/v3/binary/latest/17/ga/linux/$JRE_ARCH/jre/hotspot/normal/eclipse" -o "$WORK/jre.tar.gz"
tar -xzf "$WORK/jre.tar.gz" -C "$APPDIR/usr/lib/jre" --strip-components=1
rm "$WORK/jre.tar.gz"

# Launcher, menu entry, icon
cp linux/packaging/AppRun "$APPDIR/AppRun"
chmod +x "$APPDIR/AppRun"
cp linux/packaging/gitdesk.desktop "$APPDIR/gitdesk.desktop"
cp linux/src/main/resources/gitdesk.png "$APPDIR/gitdesk.png"
ln -s gitdesk.png "$APPDIR/.DirIcon"

ARCH="$APPIMAGE_ARCH" ./appimagetool --appimage-extract-and-run --no-appstream \
  --runtime-file "$RUNTIME" "$APPDIR" "GitDesk-$APPIMAGE_ARCH.AppImage"

ls -la "GitDesk-$APPIMAGE_ARCH.AppImage"
