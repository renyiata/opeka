#!/usr/bin/env bash
# Signs a release APK and checks that it carries the expected certificate (docs/architecture.md section 8).
# Usage: sign-release.sh UNSIGNED_APK SIGNED_APK
#
# The key and password come from the environment and are never printed or put in a command's arguments.
# Never add "set -x" here.
set -euo pipefail
umask 077

unsigned=$1
signed=$2

for name in KEYSTORE_BASE64 KEYSTORE_PASSWORD KEY_ALIAS SIGNING_CERT_SHA256; do
  if [[ -z "${!name:-}" ]]; then
    echo "::error::$name is not set in the repository's Actions settings (docs/setup.md part 5)."
    exit 1
  fi
done

# Accepts the value as keytool prints it, with colons and in capitals.
expected=$(printf '%s' "$SIGNING_CERT_SHA256" | tr -d ':[:space:]' | tr '[:upper:]' '[:lower:]')
if [[ ! "$expected" =~ ^[0-9a-f]{64}$ ]]; then
  echo "::error::SIGNING_CERT_SHA256 is not a SHA-256 value."
  exit 1
fi

# Leaves out previews such as 37.0.0-rc1.
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d -name '[0-9]*' ! -name '*-*' | sort -V | tail -1)

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
if ! printf '%s' "$KEYSTORE_BASE64" | base64 -d > "$work/key.p12" 2>/dev/null; then
  echo "::error::KEYSTORE_BASE64 is not valid base64."
  exit 1
fi

"$tools/zipalign" -P 16 4 "$unsigned" "$work/aligned.apk"
"$tools/apksigner" sign \
  --ks "$work/key.p12" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEYSTORE_PASSWORD \
  --v4-signing-enabled false \
  --out "$work/signed.apk" "$work/aligned.apk"

# A different key would force an uninstall, which deletes unsynced rides.
"$tools/apksigner" verify --print-certs "$work/signed.apk" > "$work/certs.txt"
found=$(sed -nE 's/.*certificate SHA-256 digest: ([0-9a-f]{64})$/\1/p' "$work/certs.txt" | sort -u)
if [[ "$found" != "$expected" ]]; then
  echo "::error::The APK's certificate does not match SIGNING_CERT_SHA256. Nothing was released."
  exit 1
fi

cp "$work/signed.apk" "$signed"
chmod 644 "$signed"
echo "Signed $(basename "$signed"). The certificate matches."
