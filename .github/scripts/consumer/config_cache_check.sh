#!/usr/bin/env bash
# The plugin's tasks under Gradle's configuration cache (toolchain#186), run from usage-example/. The first pass
# stores the cache and re-runs every task, so each task action executes; the second reuses the cache, which also
# fingerprints every @InputFiles getter again. Any configuration-cache problem (a task calling Task.project at
# execution time, a field that cannot be serialized) fails the build.
#     bash config_cache_check.sh
set -euo pipefail
# typedpythonCheck, buildPython (host), packagePython, stagePythonBundleDesktop, then the Android staging and its
# runtime libraries.
tasks=(packagePython stagePythonBundleDesktop stagePythonAndroidRuntimeLibraries)
mkdir -p build
for pass in store reuse; do
  extra=()
  [ "$pass" = store ] && extra=(--rerun-tasks)
  ../gradlew "${tasks[@]}" "${extra[@]+"${extra[@]}"}" --configuration-cache --configuration-cache-problems=fail \
    --console=plain > "build/config-cache-$pass.log" 2>&1 || { cat "build/config-cache-$pass.log"; exit 1; }
done
grep -q 'Configuration cache entry stored' build/config-cache-store.log \
  || { cat build/config-cache-store.log; echo "the first pass did not store a configuration cache entry"; exit 1; }
grep -q 'Reusing configuration cache' build/config-cache-reuse.log \
  || { cat build/config-cache-reuse.log; echo "the second pass did not reuse the configuration cache"; exit 1; }
for task in typedpythonCheck packagePython stagePythonBundleDesktop stagePythonAndroidRuntimeLibraries; do
  grep -Eq "> Task :$task( |$)" build/config-cache-store.log || { cat build/config-cache-store.log; echo "$task did not run"; exit 1; }
done
grep -Eq '> Task :buildPython[A-Za-z0-9]*( |$)' build/config-cache-store.log \
  || { cat build/config-cache-store.log; echo "no buildPython task ran"; exit 1; }
echo "configuration cache: stored with every task executing, then reused"
