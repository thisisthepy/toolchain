#!/usr/bin/env bash
# Hot reload into the app `./gradlew run` started (SPEC §1.14, toolchain#184), run from usage-example/.
# The plugin gives Compose's `run` a dev-agent port and token and writes them to build/pythonDevAgent/run.json;
# hot_reload_check.sh then pushes an edited module to that app with a second Gradle build while `run` is still
# running, reads the new value back, and checks that a second push sends nothing.
#     bash desktop_run_hot_reload.sh [launcher...]     (CI: xvfb-run -a; a Mac with a display: nothing)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
connection=build/pythonDevAgent/run.json
mkdir -p build
rm -f "$connection" build/pythonDevAgent/run.digest.json
"$@" ../gradlew run --no-daemon --console=plain > build/desktop-run.log 2>&1 &
run_pid=$!
stop() {
  # The app runs in a JVM Gradle forked; take down that tree, not only the wrapper.
  pkill -P "$run_pid" 2> /dev/null || true
  kill "$run_pid" 2> /dev/null || true
  pkill -f 'org.thisisthepy.python.multiplatform.toolchain.example.MainKt' 2> /dev/null || true
}
trap stop EXIT
for _ in $(seq 1 600); do
  [ -s "$connection" ] && grep -q 'dev agent: listening' build/desktop-run.log && break
  kill -0 "$run_pid" 2> /dev/null || break
  sleep 1
done
if ! [ -s "$connection" ] || ! grep -q 'dev agent: listening' build/desktop-run.log; then
  cat build/desktop-run.log
  [ -s "$connection" ] || echo "./gradlew run wrote no $connection"
  echo "the dev agent of the app ./gradlew run started never listened"
  exit 1
fi
bash "$here/hot_reload_check.sh" run "$connection" || { cat build/desktop-run.log; exit 1; }
echo "desktop run: hotReloadPython pushed to the app ./gradlew run started"
