#!/usr/bin/env bash
# Packages a platform GUI jar with its own Java runtime, so no installed Java is required.
# jpackage can't cross-build: this has to run on the platform the jar is for.
#
# Usage: packaging/standalone.sh <platform> <version>
#   platform: linux, linux-aarch64, mac, mac-aarch64 or win
set -euo pipefail

platform=$1
version=$2
cd "$(dirname "$0")/.."

work=updatetool-gui/build/standalone
out=updatetool-gui/build/dist
rm -rf "$work"
mkdir -p "$work/input" "$work/image" "$out"
cp "updatetool-gui/build/libs/UpdateTool-GUI-$platform-$version.jar" "$work/input/updatetool-gui.jar"

# macOS only accepts numeric versions: 1.0.9a => 1.0.9
app_version=$(printf '%s' "$version" | sed -E 's/^([0-9]+(\.[0-9]+){0,2}).*/\1/')

# Icons made from updatetool-gui/src/main/resources/icon.png (packaging/icons/README.md).
args=()
case $platform in
    mac*) args+=(--icon packaging/icons/UpdateTool-GUI.icns --mac-package-identifier io.github.marcherschel.updatetool.gui) ;;
    win*) args+=(--icon packaging/icons/UpdateTool-GUI.ico) ;;
    *)    args+=(--icon packaging/icons/UpdateTool-GUI.png) ;;
esac

# The GUI starts UpdateTool (tool.jar, downloaded at runtime) with this bundled runtime's own
# bin/java, so the runtime keeps its launcher (no --strip-native-commands) and gets the whole
# Java SE platform: a newer tool.jar may use modules the GUI itself doesn't.
jpackage \
    --type app-image \
    --name UpdateTool-GUI \
    --app-version "$app_version" \
    --vendor "Marc Herschel" \
    --input "$work/input" \
    --main-jar updatetool-gui.jar \
    --main-class updatetool.gui.Starter \
    --java-options --enable-native-access=ALL-UNNAMED \
    --add-modules java.se,jdk.unsupported,jdk.unsupported.desktop,jdk.jsobject,jdk.zipfs,jdk.net,jdk.charsets,jdk.crypto.cryptoki \
    --jlink-options "--strip-java-debug-attributes --no-header-files --no-man-pages --compress zip-6" \
    --dest "$work/image" \
    "${args[@]}"

name=$PWD/$out/UpdateTool-GUI-$platform-$version-standalone
cd "$work/image"
case $platform in
    mac*) ditto -c -k --keepParent UpdateTool-GUI.app "$name.zip" ;;
    win*) 7z a -tzip -bso0 "$name.zip" UpdateTool-GUI ;;
    *)    tar czf "$name.tar.gz" UpdateTool-GUI ;;
esac
echo "packaged ${name##*/}"
