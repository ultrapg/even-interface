# Android Release Signing

Release builds of **Interface Connect** (`connect`) and the 4 **example apps** (`examples/*`) are signed using a local PKCS12 keystore stored **outside** the repository.

## Generating / Reusing the Local Keystore

Run the helper script once:

```bash
./scripts/setup-signing.sh
```

This creates (with `0700` directory and `0600` file permissions):

- `~/.config/even-interface/signing/interface-release.jks` (RSA 4096, SHA384withRSA, 25-year validity)
- `~/.config/even-interface/signing/signing.properties`

To point Gradle at an alternate signing config file:

```bash
./gradlew assembleRelease -Pinterface.signing.file=/path/to/signing.properties
# or
INTERFACE_SIGNING_FILE=/path/to/signing.properties ./gradlew assembleRelease
```

## Verifying Release APK Signatures

```bash
./scripts/verify-release.sh
```

This runs `apksigner verify --verbose --print-certs` on all 5 release APKs.

> **Security rule:** Never commit `.jks`, `.keystore`, or `signing.properties` files, and never upload signing keys as GitHub release assets. Preserve `~/.config/even-interface/signing/interface-release.jks` locally so future updates remain upgrade-compatible.
