# Contributing

## The signing path

This app moves real funds, and the card signs whatever hash the app gives it. The signing path
is:

- `core/TransactionSigner.kt`
- `core/TangemManager.kt`
- the sign, encode and broadcast steps of `ui/MainViewModel.kt` (`executeTransfer`), together
  with the signing hash in `core/Web3Manager.kt` (`getTransactionHashForTangemSigning`)

A change there needs two things in the pull request: evidence from the Tangem SDK or web3j
source (file, version and what it shows) for why the change is right, and a unit test that fails
without it. Every unusual part of this code exists because the simpler version failed; read
[docs/signing-design.md](docs/signing-design.md) first. Changes to signing, NFC or the Tangem SDK
version also need a test with a real card, reported in the pull request.

## Setup

Requirements: JDK 21 and the Android SDK with platform 37. Details, the architecture and the
transfer flow: [docs/development.md](docs/development.md).

```sh
./gradlew test lint assembleDebug
```

Run that before pushing. Unit tests never touch a card or a network.

Adding a chain or a token:
[docs/development.md](docs/development.md#adding-a-chain) and
[docs/development.md](docs/development.md#adding-a-token). Take chain IDs and contract addresses
from official sources and say where they came from in the pull request.

## Checks on pull requests

| Workflow                | Job name                | What it does                                                            |
| ----------------------- | ----------------------- | ----------------------------------------------------------------------- |
| `ci.yml`                | Test, lint, assemble    | `./gradlew test lint assembleDebug`; required to merge                   |
| `codeql.yml`            | Analyze (java-kotlin)   | CodeQL `security-extended` queries; required to merge                   |
| `dependency-review.yml` | Dependency review       | Fails on new dependencies with known moderate or worse vulnerabilities, or GPL/AGPL licences; required to merge |

Do not rename these three jobs: branch protection refers to them by name.

## Dependencies

Explain any new dependency in the pull request. Gradle verifies dependency checksums; see
[docs/dependency-verification.md](docs/dependency-verification.md) for how to update them.
Dependabot proposes Gradle and GitHub Actions updates weekly, after a 7-day cooldown. Some
versions are held on purpose (kotlinx-coroutines is strictly 1.8.1 because of the Tangem SDK);
the reasons are in [docs/development.md](docs/development.md#toolchain-and-pinned-versions).
GitHub Actions are pinned to commit SHAs.

## Commits and pull requests

- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) as in the
  history: `feat:`, `fix:`, `docs:`, `test:`, `build:`, `ci:`, `chore:`, `refactor:`
  (Dependabot uses `deps:`). Explain why in the body when it is not obvious.
- One logical change per commit, one topic per pull request.
- Add user-visible changes to `CHANGELOG.md` under `## [Unreleased]`.
- No DCO or CLA: by contributing you agree that your work is released under the MIT licence.
- Never commit keystores, passwords, seed phrases, private keys, or logs from a real card.

## Bugs and security issues

Bugs: open an issue with the form; leave out secrets. Security issues: report privately as
described in [SECURITY.md](SECURITY.md). By taking part you agree to follow the
[Code of Conduct](CODE_OF_CONDUCT.md).

## Releases (maintainer)

`release.yml` runs on a pushed `vX.Y.Z` tag and enforces the steps below.

1. In one pull request, set `VERSION_NAME` to `X.Y.Z` and raise `VERSION_CODE` by one in
   `gradle.properties`, and move the `Unreleased` section of `CHANGELOG.md` to
   `## [X.Y.Z] - YYYY-MM-DD`, with a new empty `## [Unreleased]` above it. The workflow takes the
   release notes from that section and fails if it is missing or empty.
2. Merge the pull request into `main`.
3. Tag the merge commit on `main` and push the tag:
   `git tag -s vX.Y.Z <commit> && git push origin vX.Y.Z`. The workflow fails if the tag is not
   `v` plus `VERSION_NAME` or the commit is not on `main`. A version with a `-` (for example
   `2.1.0-rc.1`) is published as a pre-release.
4. The `Verify, test, SBOM` job runs the unit tests and builds the SBOM. Then approve the
   deployment to the `release` environment; only that job sees the keystore.
5. In the run summary, check the signing certificate: SHA-256
   `847f7044fbaf20550f0c9dbd8163fe5c84607913501d7fce50e10e6182786065`, DN
   `CN=Worker, OU=996, O=Company, L=Tokyo, ST=Japan, C=JP`. Setting the repository variable
   `RELEASE_CERT_SHA256` to that value makes the workflow enforce it.
6. Check the release page (APK, `sbom.cdx.json`, `SHA256SUMS.txt`) and verify the APK as in
   [docs/verifying-releases.md](docs/verifying-releases.md).

## AI agents

Point an AI coding agent at [AGENTS.md](AGENTS.md) first.
