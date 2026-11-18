#!/usr/bin/env bash
# Verifies a release APK: signature, debuggability, exported components, permissions, SDK levels,
# zip alignment and 16 KB ELF page alignment of native libraries (required for 16 KB-page devices).
# Usage: scripts/verify-release.sh path/to/app-release.apk
set -euo pipefail
APK="${1:?apk path}"
SDK="${ANDROID_HOME:-$(grep '^sdk.dir=' "$(dirname "$0")/../local.properties" | cut -d= -f2)}"
BT="$(ls -d "$SDK"/build-tools/*/ | sort -V | tail -1)"
fail() { echo "FAIL: $*"; exit 1; }
ok() { echo "ok   $*"; }

echo "== $APK ($(du -h "$APK" | cut -f1))"
"$BT/apksigner" verify --verbose "$APK" | grep -E "Verified using v(2|3) scheme.*true" >/dev/null || fail "not signed with v2/v3"
ok "signature (v2/v3): $("$BT/apksigner" verify --print-certs "$APK" | grep 'certificate SHA-256' | head -1 | sed 's/.*: //')"

MANIFEST="$("$BT/aapt2" dump xmltree "$APK" --file AndroidManifest.xml)"
echo "$MANIFEST" | grep -q 'android:debuggable.*=true' && fail "debuggable" || ok "not debuggable"
echo "$MANIFEST" | grep -q 'android:allowBackup.*=false' && ok "allowBackup=false" || fail "allowBackup not false"
# Every exported component must be the launcher activity or guarded by a permission.
echo "$MANIFEST" | python3 -c '
import re, sys
comps, cur = [], None
for line in sys.stdin:
    m = re.match(r"\s*E: (activity|activity-alias|service|receiver|provider) ", line)
    if m: cur = {"type": m.group(1)}; comps.append(cur); continue
    if re.match(r"\s*E: ", line) and cur is not None and not re.match(r"\s*E: (intent-filter|action|category|data|meta-data)", line): cur = None
    if cur is None: continue
    a = re.search(r":(name|permission|exported)\(0x[0-9a-f]+\)=(\"?)([^\"\s]+)", line)
    if a and a.group(1) not in cur: cur[a.group(1)] = a.group(3)
bad = []
for c in comps:
    if c.get("exported") != "true": continue
    label = c.get("name", "?") + (" [" + c["permission"] + "]" if "permission" in c else "")
    print("     exported:", label)
    if c.get("name") != "com.magstrem.tv.MainActivity" and "permission" not in c: bad.append(label)
# Sanity check: the launcher must be seen as exported, or the parser is broken and the check proves nothing.
if not any(c.get("name") == "com.magstrem.tv.MainActivity" and c.get("exported") == "true" for c in comps):
    print("FAIL: could not find the exported launcher activity (manifest parse failed)"); sys.exit(1)
if bad: print("FAIL: unguarded exported components:", bad); sys.exit(1)
' || fail "exported components"
ok "exported components: launcher activity + permission-guarded library components only"
echo "permissions:"; echo "$MANIFEST" | grep -A1 'E: uses-permission' | grep -o '"android.permission[^"]*"' | sort -u | sed 's/^/     /'
"$BT/aapt2" dump badging "$APK" | grep -E "^(package|sdkVersion|targetSdkVersion)" | sed 's/^/     /'

"$BT/zipalign" -c -P 16 4 "$APK" && ok "zip alignment (4, native libs 16 KB)" || fail "zipalign -P 16"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
unzip -q -o "$APK" 'lib/*' -d "$TMP" || true
SOS=$(find "$TMP/lib/arm64-v8a" -name '*.so' 2>/dev/null || true)
[ -n "$SOS" ] || fail "no arm64-v8a native libraries found (expected FFmpeg/dav1d)"
for so in $SOS; do
  bad=$(readelf -lW "$so" | awk '$1=="LOAD"{print $NF}' | grep -v -E '^0x(4000|10000)$' || true)
  [ -z "$bad" ] || fail "$(basename "$so") LOAD alignment $bad (< 16 KB)"
done
ok "arm64 native libraries ($(echo "$SOS" | wc -l)): LOAD segments 16 KB aligned"
# The native playlist/guide parsers (rust_core) for both ABIs; without them the app silently uses the Kotlin parsers.
for abi in arm64-v8a armeabi-v7a; do
  [ -f "$TMP/lib/$abi/libmagstrem_core.so" ] || fail "libmagstrem_core.so missing for $abi"
done
ok "native parsers: libmagstrem_core.so for arm64-v8a and armeabi-v7a"
echo "PASS"
