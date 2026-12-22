#!/usr/bin/env bash
# Every view model in the source must have the Hilt module KSP generates for it: now and then KSP writes none for a
# module, the build still succeeds, and the app then stops at that screen ("Cannot create an instance of ...").
# Usage: scripts/verify-hilt.sh debug|release   (after the build of that variant)
set -euo pipefail
VARIANT="${1:?debug or release}"
cd "${2:-$(dirname "$0")/..}"
total=0; missing=0
for m in app feature/*; do
  [ -d "$m/src/main" ] || continue
  # The class named first after each annotation, whether it is imported or written in full.
  names=$(find "$m/src/main" -name '*.kt' -exec awk '
    /^[[:space:]]*@(dagger\.hilt\.android\.lifecycle\.)?HiltViewModel/ { want = 1 }
    want && match($0, /(^|[[:space:]])class [A-Za-z0-9_]+/) { s = substr($0, RSTART, RLENGTH); sub(/.*class /, "", s); print s; want = 0 }
  ' {} \;)
  for c in $names; do
    total=$((total + 1))
    if [ -z "$(find "$m/build/generated/ksp/$VARIANT" -name "${c}_HiltModules.java" -print -quit 2>/dev/null)" ]; then
      echo "FAIL: no Hilt module for $c in $m ($VARIANT)"; missing=$((missing + 1))
    fi
  done
done
[ "$total" -gt 0 ] || { echo "FAIL: no view models found (the search is broken)"; exit 1; }
[ "$missing" -eq 0 ] || exit 1
echo "ok   Hilt modules for all $total view models ($VARIANT)"
