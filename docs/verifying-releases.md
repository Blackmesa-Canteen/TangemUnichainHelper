# Verifying a release

The card signs whatever the app asks it to sign, so a tampered APK can move your funds. Check
the APK on a computer before you install it. The commands below use version 2.0.0; replace it
with the release you downloaded.

## What a release contains

From 2.0.0 on, `.github/workflows/release.yml` attaches three files to every GitHub release:

| File                                   | What it is                                                                  |
| -------------------------------------- | --------------------------------------------------------------------------- |
| `tangem-unichain-helper-vX.Y.Z.apk`    | The signed release APK                                                      |
| `sbom.cdx.json`                        | CycloneDX SBOM of the release runtime classpath (`releaseRuntimeClasspath`) |
| `SHA256SUMS.txt`                       | SHA-256 of the APK and the SBOM                                             |

All three are covered by a GitHub build provenance attestation (Sigstore), recorded by the
workflow run that built them. Releases before 2.0.0 have none of these extras; only the
signing-certificate check below applies to them.

## 1. Checksum

```sh
v=2.0.0
base="https://github.com/Blackmesa-Canteen/TangemUnichainHelper/releases/download/v$v"
curl -fsSLO "$base/tangem-unichain-helper-v$v.apk"
curl -fsSLO "$base/SHA256SUMS.txt"
sha256sum -c SHA256SUMS.txt --ignore-missing    # macOS: shasum -a 256 -c SHA256SUMS.txt --ignore-missing
```

Expected: `tangem-unichain-helper-v2.0.0.apk: OK`. This catches a broken or swapped download. It
does not prove who built the file: `SHA256SUMS.txt` comes from the same release page.

## 2. Build provenance

Needs the [GitHub CLI](https://cli.github.com/).

```sh
gh attestation verify "tangem-unichain-helper-v$v.apk" \
  --repo Blackmesa-Canteen/TangemUnichainHelper \
  --signer-workflow Blackmesa-Canteen/TangemUnichainHelper/.github/workflows/release.yml
```

This proves the file was built by this repository's release workflow, from the commit the
attestation names. It does not prove that commit is safe; it ties the APK to public source.

## 3. Signing certificate

`apksigner` is part of the Android SDK build tools (`$ANDROID_HOME/build-tools/<version>/apksigner`).

```sh
apksigner verify --print-certs "tangem-unichain-helper-v$v.apk"
```

Expected output, among other lines:

```
Signer #1 certificate DN: CN=Worker, OU=996, O=Company, L=Tokyo, ST=Japan, C=JP
Signer #1 certificate SHA-256 digest: 847f7044fbaf20550f0c9dbd8163fe5c84607913501d7fce50e10e6182786065
```

The SHA-256 digest is what matters; the DN is a label anyone can copy. The value above was read
from the published v1.2.1 APK, and 2.0.0 is signed with the same key. Android refuses to update
an installed app with an APK signed by a different key, but nothing checks the first install;
2.0.0 is a first install, because its package name is new.

If any check fails, do not install the APK, and report it as described in
[SECURITY.md](../SECURITY.md).

## What the release workflow checks

`release.yml` runs when a `vX.Y.Z` tag is pushed. It refuses to build unless the tag matches
`VERSION_NAME` in `gradle.properties`, the tagged commit is on `main`, and `CHANGELOG.md` has a
non-empty `## [X.Y.Z]` section. The signing job runs in the `release` environment (manual
approval), and fails if the APK is unsigned, has more than one signer, is signed with the Android
debug certificate, or (when the variable `RELEASE_CERT_SHA256` is set) does not match the
expected certificate. The certificate DN and SHA-256 are printed in the run summary. The job
that publishes the release never sees the keystore.
