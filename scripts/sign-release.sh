#!/usr/bin/env bash
set -euo pipefail
: "${KEYSTORE_BASE64:?}" "${STORE_PASSWORD:?}" "${KEY_ALIAS:?}" "${KEY_PASSWORD:?}"
tools="$ANDROID_HOME/build-tools/37.0.0"
: "${SIGNER_SHA256:?}"
key=$(mktemp)
trap 'rm -f "$key"' EXIT
printf '%s' "$KEYSTORE_BASE64" | tr -d '\r\n' | base64 --decode > "$key"
unset KEYSTORE_BASE64
"$tools/apksigner" sign --ks "$key" --ks-key-alias "$KEY_ALIAS" \
    --ks-pass env:STORE_PASSWORD --key-pass env:KEY_PASSWORD --out Nibble.apk \
    android/app/build/outputs/apk/release/app-release-unsigned.apk
certificate=$("$tools/apksigner" verify --print-certs Nibble.apk |
    sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
[[ "$certificate" =~ ^[0-9a-f]{64}$ && "$certificate" == "$SIGNER_SHA256" ]] || {
    echo "Unexpected APK signing certificate." >&2
    exit 1
}
jarsigner -keystore "$key" -storepass:env STORE_PASSWORD -keypass:env KEY_PASSWORD \
    -signedjar Nibble.aab android/app/build/outputs/bundle/release/app-release.aab "$KEY_ALIAS"
jarsigner -verify -strict -keystore "$key" -storepass:env STORE_PASSWORD Nibble.aab "$KEY_ALIAS"
sha256sum Nibble.apk Nibble.aab > SHA256SUMS
