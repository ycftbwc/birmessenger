#!/usr/bin/env bash
set -euo pipefail

KEYSTORE_PATH="${1:-$HOME/.config/birmessenger/release.jks}"
KEY_ALIAS="${KEY_ALIAS:-birmessenger-release}"
REPO="${GITHUB_REPO:-ycftbwc/birmessenger}"

mkdir -p "$(dirname "$KEYSTORE_PATH")"
if [ -f "$KEYSTORE_PATH" ]; then
  echo "ERROR: Keystore already exists at $KEYSTORE_PATH" >&2
  echo "Refusing to overwrite an existing signing key." >&2
  exit 1
fi

STORE_PASS="$(openssl rand -base64 24 | tr -d '\n/+=' | cut -c1-24)"
KEY_PASS="$STORE_PASS"

keytool -genkeypair -noprompt \
  -storetype PKCS12 \
  -keystore "$KEYSTORE_PATH" \
  -storepass "$STORE_PASS" \
  -keypass "$KEY_PASS" \
  -alias "$KEY_ALIAS" \
  -keyalg RSA \
  -keysize 2048 \
  -validity 9125 \
  -dname "CN=BirMessenger Release, O=BirMessenger, C=XX"

chmod 600 "$KEYSTORE_PATH"

PASS_FILE="${KEYSTORE_PATH}.pass"
umask 077
printf 'SIGNING_KEY_ALIAS=%s\nSIGNING_KEYSTORE_PASSWORD=%s\nSIGNING_KEY_PASSWORD=%s\n' \
  "$KEY_ALIAS" "$STORE_PASS" "$KEY_PASS" > "$PASS_FILE"

B64_FILE="${KEYSTORE_PATH}.b64"
base64 -w 0 "$KEYSTORE_PATH" > "$B64_FILE"

cat <<EOF
Created persistent release keystore (KEEP THIS SAFE — do NOT commit to git):
  Keystore:   $KEYSTORE_PATH
  Passwords:  $PASS_FILE (mode 600)
  Base64:     $B64_FILE (mode 600 — upload then delete if desired)

Set these 4 secrets in GitHub Actions:
  https://github.com/$REPO/settings/secrets/actions

  1. SIGNING_KEYSTORE_BASE64    -> contents of $B64_FILE
  2. SIGNING_KEYSTORE_PASSWORD  -> value of SIGNING_KEYSTORE_PASSWORD in $PASS_FILE
  3. SIGNING_KEY_ALIAS          -> $KEY_ALIAS
  4. SIGNING_KEY_PASSWORD       -> value of SIGNING_KEY_PASSWORD in $PASS_FILE

Or, if you have the GitHub CLI (gh) logged in with secrets write permission:
  gh secret set SIGNING_KEYSTORE_BASE64 --repo "$REPO" < "$B64_FILE"
  gh secret set SIGNING_KEY_ALIAS --repo "$REPO" --body "$KEY_ALIAS"
  gh secret set SIGNING_KEYSTORE_PASSWORD --repo "$REPO" --body "<from $PASS_FILE>"
  gh secret set SIGNING_KEY_PASSWORD --repo "$REPO" --body "<from $PASS_FILE>"

Once configured, .github/workflows/ci.yml automatically stops using the ephemeral
keystore so every future release upgrades in-place without uninstalling.
EOF
