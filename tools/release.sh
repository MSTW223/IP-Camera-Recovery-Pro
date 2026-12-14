#!/bin/bash
# Sign and verify a release with the EXISTING keystore. Never creates or changes a key.
# Only certificate fingerprints (public information) are printed. No "set -x" here.
set -euo pipefail
: "${KEYSTORE_BASE64:?secret KEYSTORE_BASE64 is empty}"
: "${KEYSTORE_PASSWORD:?secret KEYSTORE_PASSWORD is empty}"
: "${KEY_PASSWORD:?secret KEY_PASSWORD is empty}"
TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
umask 077
export RELEASE_STORE_FILE="$RUNNER_TEMP/release.jks"
trap 'rm -f "$RELEASE_STORE_FILE" "$RUNNER_TEMP/check.csr"' EXIT
fail() { echo "::error::$1"; echo "**FAILED:** $1" >> "$GITHUB_STEP_SUMMARY"; exit 1; }
hex() { tr -d ':' | tr 'A-F' 'a-f'; }

printf '%s' "$KEYSTORE_BASE64" | base64 -d > "$RELEASE_STORE_FILE" 2>/dev/null || fail "KEYSTORE_BASE64 is not valid base64"
diagnose() {
  local f="$RELEASE_STORE_FILE" magic type=unrecognised
  magic=$(head -c4 "$f" | od -An -tx1 | tr -d ' \n')
  case "$magic" in feedfeed) type=JKS ;; 3082*|3080*) type="PKCS12 (DER)" ;; esac
  echo "DIAG decoded file: $(stat -c%s "$f") bytes, type: $type"
  opens() { P="$1" keytool -list -keystore "$f" -storepass:env P >/dev/null 2>&1 && echo yes || echo no; }
  echo "DIAG opens with KEYSTORE_PASSWORD without surrounding spaces/newlines: $(opens "$(printf '%s' "$KEYSTORE_PASSWORD" | tr -d '\r\n' | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')")"
  echo "DIAG opens with KEY_PASSWORD used as store password: $(opens "$KEY_PASSWORD")"
  [ "$KEYSTORE_PASSWORD" = "$KEY_PASSWORD" ] && echo "DIAG the two password secrets are identical" || echo "DIAG the two password secrets differ"
}
LIST=$(keytool -J-Duser.language=en -list -v -keystore "$RELEASE_STORE_FILE" -storepass:env KEYSTORE_PASSWORD 2>&1) ||
  { diagnose; fail "keystore cannot be opened: $(grep -m1 'keytool error' <<<"$LIST" || echo 'unknown keytool error')"; }
[ "$(grep -c 'Entry type: PrivateKeyEntry' <<<"$LIST")" = 1 ] || fail "expected exactly one private key in the keystore"
export RELEASE_KEY_ALIAS=$(sed -n 's/^Alias name: //p' <<<"$LIST" | head -1)
KEY_SHA=$(sed -n 's/^[[:space:]]*SHA256: //p' <<<"$LIST" | head -1 | hex)

export RELEASE_STORE_PASSWORD="$KEYSTORE_PASSWORD"
export RELEASE_KEY_PASSWORD="$KEY_PASSWORD"
if ! keytool -certreq -alias "$RELEASE_KEY_ALIAS" -keystore "$RELEASE_STORE_FILE" -storepass:env KEYSTORE_PASSWORD \
     -keypass:env KEY_PASSWORD -file "$RUNNER_TEMP/check.csr" >/dev/null 2>&1; then
  fail "KEY_PASSWORD does not open the private key"
fi
echo "Keystore opened. Alias: $RELEASE_KEY_ALIAS  Certificate SHA-256: $KEY_SHA"

gradle assembleRelease bundleRelease
APK=app/build/outputs/apk/release/app-release.apk
AAB=app/build/outputs/bundle/release/app-release.aab
[ -f "$APK" ] && [ -f "$AAB" ] || fail "signed outputs are missing"
APK_SHA=$("$TOOLS/apksigner" verify --print-certs "$APK" | sed -n 's/^.*certificate SHA-256 digest: //p' | head -1)
jarsigner -verify "$AAB" | grep -q "jar verified" || fail "AAB signature does not verify"
AAB_SHA=$(keytool -J-Duser.language=en -printcert -jarfile "$AAB" | sed -n 's/^[[:space:]]*SHA256: //p' | head -1 | hex)
[ "$APK_SHA" = "$KEY_SHA" ] && [ "$AAB_SHA" = "$KEY_SHA" ] || fail "APK/AAB certificate differs from the keystore"
BADGING=$("$TOOLS/aapt2" dump badging "$APK")
PACKAGE=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$BADGING")
VERSION=$(sed -n "s/^package: .*versionCode='\([^']*\)' versionName='\([^']*\)'.*/\2 (\1)/p" <<<"$BADGING")
[ "$PACKAGE" = com.ipcamerarecovery.pro ] || fail "unexpected applicationId $PACKAGE"
grep -q application-debuggable <<<"$BADGING" && fail "release APK is debuggable"

{
  echo "### Release signing"
  echo "- APK and AAB built and signature verified"
  echo "- applicationId \`$PACKAGE\`, version $VERSION"
  echo "- key alias \`$RELEASE_KEY_ALIAS\`"
  echo "- certificate SHA-256 \`$KEY_SHA\`"
} >> "$GITHUB_STEP_SUMMARY"
echo "RELEASE applicationId=$PACKAGE version=$VERSION sha256=$KEY_SHA"

