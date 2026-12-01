# EHPK Packaging & Even Hub Private Deployment

## Validating & Packing Interface Link

1. Build the production bundle and validate TypeScript + unit tests:

```bash
cd link
npm run typecheck
npm test
npm run build
```

2. Pack into `.ehpk` using the exact Even Hub SDK version (`0.0.16`):

```bash
mkdir -p dist-pkg
evenhub pack app.json dist -o dist-pkg/interface-link-0.1.1.ehpk --sdk-ver 0.0.16 --json
```

3. Verify the generated icon (`link/icon.png`) obeys Even Hub rules (24×24 RGBA PNG, opaque `#F4F4F4` or fully transparent only, raster-aligned 2×2 blocks). Regenerate if needed with `python3 scripts/generate-icon.py`.

## Private Build Upload (Even Hub CLI)

Check authentication and existing apps first:

```bash
evenhub self-check --json
evenhub ls --json
```

Create the initial Private Build (or upload a new version if `com.eveninterface.link` already exists):

```bash
# Initial upload
evenhub create link/dist-pkg/interface-link.ehpk \
  --name "Interface Link" \
  --tagline "Native Android hardware bridge for G2 & R1" \
  --description-file link/STORE_DESCRIPTION.md \
  --icon link/icon.png \
  --json

# Subsequent versions (after bumping version in link/app.json)
evenhub upload link/dist-pkg/interface-link-0.1.1.ehpk -m "Release v0.1.1" --json
```

Verify status (must remain Private, **not** Beta or Public):

```bash
evenhub ls com.eveninterface.link --verbose --json
```

## Installing Private Builds on Your Glasses

1. Open the **Even Realities** app on your smartphone.
2. Enable **Developer Mode** under the Even Hub tab.
3. Go to **Me -> Apps -> Private builds**.
4. Tap **Interface Link** and select **Install**, then launch it from the phone app.
