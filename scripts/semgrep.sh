#!/usr/bin/env bash
# Static security scan of the app's main sources with Semgrep (LGPL engine) and the community rules
# (semgrep/semgrep-rules, Semgrep Rules License v1.0: fine for scanning your own code; nothing is vendored here).
#
# Reproducible: the engine version and the rules commit are pinned below, both are fetched into .semgrep/
# (gitignored) and reused. Nothing is sent anywhere: metrics and version checks are off, and the rules are read
# from the local checkout, not from the semgrep.dev registry.
#
# Fails on any finding that is not in scripts/semgrep-baseline.txt (reviewed, accepted findings, each with its
# reason), and on any scan error. Baseline entries that no longer match are reported so they can be removed.
#
#   scripts/semgrep.sh            scan and check against the baseline
set -euo pipefail

SEMGREP_VERSION=1.187.0
RULES_COMMIT=a5ad1714f00c9f7fde980cab0ea1d6dc6d414fd2
RULE_SETS=(kotlin java/android generic/secrets)

root=$(cd "$(dirname "$0")/.." && pwd)
cache="$root/.semgrep"
venv="$cache/venv-$SEMGREP_VERSION"
rules="$cache/rules-$RULES_COMMIT"
baseline="$root/scripts/semgrep-baseline.txt"
report="$cache/report.json"
mkdir -p "$cache"

if [[ ! -x "$venv/bin/semgrep" ]]; then
  echo "semgrep: installing $SEMGREP_VERSION into $venv"
  python3 -m venv "$venv"
  "$venv/bin/pip" install --quiet --disable-pip-version-check "semgrep==$SEMGREP_VERSION"
fi

if [[ ! -d "$rules/.git" ]]; then
  echo "semgrep: fetching rules at $RULES_COMMIT"
  rm -rf "$rules.tmp" && mkdir -p "$rules.tmp"
  git -C "$rules.tmp" init --quiet
  GIT_LFS_SKIP_SMUDGE=1 git -C "$rules.tmp" fetch --quiet --depth 1 https://github.com/semgrep/semgrep-rules "$RULES_COMMIT"
  git -C "$rules.tmp" checkout --quiet FETCH_HEAD
  [[ $(git -C "$rules.tmp" rev-parse HEAD) == "$RULES_COMMIT" ]] || { echo "semgrep: rules commit mismatch" >&2; exit 1; }
  mv "$rules.tmp" "$rules"
fi

configs=()
for set in "${RULE_SETS[@]}"; do configs+=(--config "$rules/$set"); done

cd "$root"
"$venv/bin/semgrep" scan --metrics=off --disable-version-check --quiet "${configs[@]}" \
  --exclude '**/test/**' --exclude '**/androidTest/**' --exclude '**/build/**' --exclude '.semgrep' \
  --exclude '*.test.yaml' --json -o "$report" . || true

python3 -I - "$report" "$baseline" <<'EOF'
import json, sys
report, baseline_file = sys.argv[1], sys.argv[2]
try:
    data = json.load(open(report))
except (OSError, ValueError) as e:
    print(f"semgrep: no usable report ({e})"); sys.exit(1)
errors = data.get("errors", [])
for e in errors:
    print("semgrep error:", str(e.get("message", e))[:300])
accepted = set()
for line in open(baseline_file):
    line = line.split("#", 1)[0].strip()
    if line:
        rule, path = line.split()
        accepted.add((rule, path))
seen, new = set(), []
for r in data.get("results", []):
    key = (r["check_id"].split(".")[-1], r["path"])
    seen.add(key)
    if key not in accepted:
        new.append(f'{r["path"]}:{r["start"]["line"]}  {r["check_id"]}  {r["extra"].get("message", "").strip()[:200]}')
files = len(data.get("paths", {}).get("scanned", []))
print(f"semgrep: {files} files, {len(data.get('results', []))} findings, {len(new)} new, {len(errors)} errors")
for n in new:
    print("NEW", n)
for rule, path in sorted(accepted - seen):
    print(f"semgrep: baseline entry no longer matches, remove it: {rule} {path}")
sys.exit(1 if new or errors or files == 0 else 0)
EOF
