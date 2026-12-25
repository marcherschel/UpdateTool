#!/usr/bin/env bash
# Checks a standalone GUI build (packaging/standalone.sh):
#  1. its bundled runtime is Java 25+ and can run the UpdateTool jar, which is exactly how the
#     GUI starts the tool (bin/java of its own runtime, see App.javaLauncher);
#  2. the GUI starts and keeps running without logging an exception.
# Usage: packaging/smoke-test.sh <path to UpdateTool-X.jar>
set -uo pipefail
tool_jar=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
cd "$(dirname "$0")/../updatetool-gui/build/standalone"

for app in image/UpdateTool-GUI/bin/UpdateTool-GUI image/UpdateTool-GUI/UpdateTool-GUI.exe image/UpdateTool-GUI.app/Contents/MacOS/UpdateTool-GUI; do
    [ -f "$app" ] && break
done
for java in image/UpdateTool-GUI/lib/runtime/bin/java image/UpdateTool-GUI/runtime/bin/java.exe image/UpdateTool-GUI.app/Contents/runtime/Contents/Home/bin/java; do
    [ -f "$java" ] && break
done
[ -f "$app" ] || { echo "No standalone app found."; exit 1; }
[ -f "$java" ] || { echo "The bundled runtime has no java launcher, the GUI could not start UpdateTool."; exit 1; }

"$java" -version 2>&1 | tee java-version.log
major=$(sed -nE 's/.*version "([0-9]+).*/\1/p' java-version.log | head -1)
if [ "${major:-0}" -lt 25 ]; then echo "The bundled runtime is Java ${major:-?}, UpdateTool needs 25."; exit 1; fi

# UpdateTool without arguments prints its help (and exits non-zero, as for any wrong invocation).
java_path=$PWD/$java
(cd "$(mktemp -d)" && "$java_path" -jar "$tool_jar") > tool.log 2>&1
head -3 tool.log
if ! grep -q "UpdateTool - v:" tool.log; then cat tool.log; echo "The bundled runtime could not run UpdateTool."; exit 1; fi

"$app" > smoke-test.log 2>&1 &
pid=$!
sleep 25
alive=true
kill -0 "$pid" 2>/dev/null || alive=false
kill "$pid" 2>/dev/null
cat smoke-test.log

if [ "$alive" = false ]; then echo "The GUI exited early."; exit 1; fi
# A crash leaves a stack trace. Handled problems such as GitHub being briefly unavailable are logged
# as one-line warnings and are fine: the GUI has to cope with them.
if grep -qE '^(Exception in thread|[[:space:]]+at [a-zA-Z]|Caused by: )' smoke-test.log; then echo "The GUI logged an uncaught exception."; exit 1; fi
echo "The standalone GUI started, kept running and its runtime runs UpdateTool."
