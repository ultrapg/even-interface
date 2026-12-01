#!/usr/bin/env bash
set -euo pipefail

SIGNING_DIR="${INTERFACE_SIGNING_DIR:-$HOME/.config/even-interface/signing}"
KEYSTORE_PATH="$SIGNING_DIR/interface-release.jks"
PROPS_PATH="$SIGNING_DIR/signing.properties"
KEY_ALIAS="${INTERFACE_KEY_ALIAS:-interface-release}"

mkdir -p "$SIGNING_DIR"
chmod 700 "$SIGNING_DIR"

if [[ -f "$KEYSTORE_PATH" && -f "$PROPS_PATH" ]]; then
  echo "Reusing existing Interface release keystore at $KEYSTORE_PATH"
  chmod 600 "$KEYSTORE_PATH" "$PROPS_PATH"
  exit 0
fi

# Generate strong random password if not provided
GEN_PASS=$(python3 -c 'import secrets; print(secrets.token_urlsafe(24))')
STORE_PASS="${INTERFACE_STORE_PASSWORD:-$GEN_PASS}"
KEY_PASS="${INTERFACE_KEY_PASSWORD:-$STORE_PASS}"

if [[ ! -f "$KEYSTORE_PATH" ]]; then
  keytool -genkeypair \
    -v \
    -keystore "$KEYSTORE_PATH" \
    -storetype PKCS12 \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 4096 \
    -validity 9125 \
    -dname "CN=Interface Release, O=Even Interface Contributors, C=DE" \
    -storepass "$STORE_PASS" \
    -keypass "$KEY_PASS"
fi

cat > "$PROPS_PATH" <<EOF
storeFile=$KEYSTORE_PATH
storePassword=$STORE_PASS
keyAlias=$KEY_ALIAS
keyPassword=$KEY_PASS
EOF

chmod 600 "$KEYSTORE_PATH" "$PROPS_PATH"
echo "Created local release signing keystore at $KEYSTORE_PATH"
echo "Created local signing config at $PROPS_PATH"
