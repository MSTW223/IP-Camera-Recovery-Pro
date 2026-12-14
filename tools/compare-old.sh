#!/bin/bash
# Print the certificate of every APK still stored by earlier builds (public information).
set -uo pipefail
TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
hex() { tr -d ':' | tr 'A-F' 'a-f'; }
APK=app/build/outputs/apk/release/app-release.apk
KEY_SHA=none
[ -f "$APK" ] && KEY_SHA=$("$TOOLS/apksigner" verify --print-certs "$APK" | sed -n 's/^.*certificate SHA-256 digest: //p' | head -1)
# Compare with every APK still stored by earlier builds, and with the fingerprint the old app displayed.
CLAIMED=$(echo CD:39:CC:CB:6B:39:DE:3B:8F:DF:3B:EC:DB:98:64:ED:79:3E:E1:F2:46:D2:AE:67:4B:36:AD:1D:4C:41:CE:3F | hex)
if [ "$KEY_SHA" = none ]; then echo "COMPARE new release: NOT AVAILABLE (signing failed). Fingerprint shown by the old app: $CLAIMED"
elif [ "$KEY_SHA" = "$CLAIMED" ]; then echo "COMPARE old settings screen: MATCH"; else echo "COMPARE old settings screen: DIFFERENT ($CLAIMED)"; fi
gh api "repos/$GITHUB_REPOSITORY/actions/artifacts?per_page=100" \
  --jq '.artifacts[] | select(.name=="IP-Camera-Recovery-Pro" and .expired==false) | "\(.id) \(.created_at)"' |
while read -r id created; do
  d="$RUNNER_TEMP/old-$id"; mkdir -p "$d"
  gh api "repos/$GITHUB_REPOSITORY/actions/artifacts/$id/zip" > "$d/a.zip" && unzip -qo "$d/a.zip" -d "$d"
  for old in $(find "$d" -name '*.apk'); do
    sha=$("$TOOLS/apksigner" verify --print-certs "$old" | sed -n 's/^.*certificate SHA-256 digest: //p' | head -1)
    dn=$("$TOOLS/apksigner" verify --print-certs "$old" | sed -n 's/^.*certificate DN: //p' | head -1)
    info=$("$TOOLS/aapt2" dump badging "$old" | sed -n "s/^package: name='\([^']*\)' versionCode='\([^']*\)'.*/\1 versionCode=\2/p")
    same=DIFFERENT; [ "$sha" = "$KEY_SHA" ] && same=MATCH
    echo "COMPARE old build $created: $same $info sha256=$sha signer=[$dn]"
  done
done
