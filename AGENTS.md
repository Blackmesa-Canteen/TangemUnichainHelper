# Guidance for AI coding agents (and humans) working on this repository

Read this before changing anything. The maintainer reviews every change; your report must say
exactly what you ran and what you did not verify.

## 1. Rules

- **The signing path needs evidence.** Do not change `core/TransactionSigner.kt`,
  `core/TangemManager.kt`, `core/ScannedCard.kt`,
  `Web3Manager.getTransactionHashForTangemSigning`, or the sign, encode and broadcast steps of
  `MainViewModel.executeTransfer` without evidence from the Tangem SDK or web3j source (file and
  version) and a unit test that fails without the change. Read
  `docs/signing-design.md` first: every odd-looking part there (64-byte signatures, the recovery
  ID search, key decompression, master key plus derivation path, `v` as a `BigInteger`,
  hand-written RLP, hex data to bytes, the SDK padding repair) was found the hard way.
- **Never touch real funds.** Do not sign, broadcast or prepare transactions on a mainnet, and do
  not ask anyone to tap a card on your behalf. Unit tests must not use a network or a card.
  Anything that only a real card can confirm is unverified: say so.
- **Never commit secrets.** No keystores (`*.jks`, `*.keystore`), keystore passwords,
  `local.properties`, seed phrases, private keys, card access codes, or logs from a real card.
- **Do not lift pinned versions on your own.** The Tangem SDK is a JitPack build of one upstream
  commit, Material Components is held below 1.13.0 for it, and web3j is held below 5.0.3; the
  reasons are in `gradle/libs.versions.toml` and `.github/dependabot.yml`. The full list of held
  versions is in section 5.
- **Never release on your own.** Do not create, push, move or delete a tag, approve the `release`
  environment, or edit a GitHub release unless the maintainer asks for that exact step (section 6).
- **Commits:** Conventional Commits (`fix:`, `feat:`, `docs:`, `test:`, `build:`, `ci:`,
  `chore:`, `refactor:`), one logical change each. No `git commit` or `git push` unless asked.
  Never add `Co-Authored-By` lines or "Generated with" footers.

## 2. Build and verify

JDK 21, Android SDK platform 37.

```sh
./gradlew test lint assembleDebug
```

Report exit codes and test counts, not adjectives. That command is the required CI check
(`Test, lint, assemble` in `.github/workflows/ci.yml`).

## 3. Keep these in sync

- A user-visible change: `CHANGELOG.md` under `## [Unreleased]`.
- A new chain, token, RPC URL or contract address: the table in `README.md` and the tests in
  `ChainTest` / `TokenContractRegistryTest`.
- A change to the transfer flow or its checks: `docs/development.md`, and `SECURITY.md` if it
  changes what the app protects against.
- A change to the signing path: `docs/signing-design.md`.
- A change to `release.yml`: `docs/verifying-releases.md` and the release procedure in section 6.
- A Tangem SDK upgrade, or a dependency from a repository other than Google Maven or Maven
  Central: the verification metadata, as `docs/dependency-verification.md` describes.
- A change to what Dependabot proposes or auto-merges: `.github/dependabot.yml`,
  `.github/workflows/dependabot-auto-merge.yml` and section 5, together.

## 4. Where things are

- Sources: `app/src/main/java/io/github/blackmesacanteen/tangemunichainhelper/`. `core/`: chains,
  tokens, RPC (`Web3Manager`, `RpcEndpointSelector`), the Tangem SDK (`TangemManager`) and
  signing (`TransactionSigner`). `ui/`: `MainViewModel`, pure checks in `TransferChecks`, models
  and Compose components.
- Tests: `app/src/test/`, same package. `Eip155VectorTest` pins the signing output to the EIP-155
  example.
- Docs: `docs/development.md` (build, layout, flow), `docs/signing-design.md` (why the signing
  code is as it is), `docs/verifying-releases.md`, `docs/security-self-review-2025-12.md`
  (historical).
- `.github/workflows/`: `ci.yml`, `codeql.yml`, `dependency-review.yml`, `scorecard.yml`,
  `release.yml`, `dependabot-auto-merge.yml`.

## 5. Dependency maintenance

Dependencies are kept current by Dependabot without manual work; only the items below need a
human.

- **Schedule:** weekly, for Gradle and GitHub Actions, after a 7-day cooldown (security updates
  are not delayed). Patch and minor updates arrive grouped (`gradle-minor-patch`,
  `github-actions`); each major update gets its own PR.
- **Auto-merged:** patch and minor updates of Gradle dependencies and of GitHub Actions.
  `dependabot-auto-merge.yml` approves the PR and enables auto-merge (squash); GitHub merges it
  after `Test, lint, assemble`, `Analyze (java-kotlin)` and `Dependency review` pass. The workflow
  refuses if those three checks are not required on `main`, and turns auto-merge off when anyone
  other than Dependabot pushes to the PR.
- **Waits for a human** (the workflow leaves a comment): every major update, and any update of the
  Android Gradle Plugin, Kotlin (and kotlinx-coroutines), the Gradle wrapper, the Tangem SDK or
  web3j. The maintainer reads the release notes, checks that CI passed, and merges by hand. An
  update of web3j, or one that changes the signing path, needs the evidence in section 1.
- **Not proposed at all** (`ignore` in `.github/dependabot.yml`), because the Tangem SDK is upgraded
  by hand, because of what it needs, because of CodeQL, compileSdk 37 or minSdk 26:

  | Dependency                         | Held below | Reason                                             |
  | ---------------------------------- | ---------- | -------------------------------------------------- |
  | Tangem SDK                         | all        | upgraded by hand only                              |
  | Material Components                | 1.13.0     | Tangem SDK reads an attribute 1.13.0 dropped       |
  | Kotlin (and its Compose plugin)    | 2.4.30     | CodeQL cannot analyse newer Kotlin yet             |
  | Compose BOM                        | 2026.11.01 | Compose 1.13 requires compileSdk 37.1              |
  | web3j                              | 5.0.3      | Jackson 3, which needs Android SDK 34+             |

  kotlinx-coroutines is no longer pinned: the Tangem SDK commit in use declares 1.10.2 and no longer
  calls `FlowKt.asFlow(BroadcastChannel)` (removed in 1.9.0). Revisit this list and
  `app/build.gradle.kts` whenever the Tangem SDK is upgraded. Do not remove an entry while
  its reason still holds.
- **Tangem SDK upgrade:** the only manual dependency update. Follow "Upgrading the Tangem SDK" in
  `docs/dependency-verification.md`; it touches the signing path (section 1) and needs the device
  test checklist with a real card, done by the maintainer.
- **Dependency verification** pins only the Tangem SDK; everything else is trusted
  (`docs/dependency-verification.md`). Never add a repository without a content filter.
- **Repository settings this relies on** (the maintainer's, not yours to change): "Allow
  auto-merge"; Actions "Allow GitHub Actions to create and approve pull requests"; branch
  protection on `main` requiring one approval and the three status checks above.
- If you push a commit to a Dependabot PR yourself, the workflow turns auto-merge off and the PR
  needs a human review.

## 6. Releases

A release is the maintainer's decision, made when `main` holds user-visible changes worth
shipping. An agent may prepare the release PR when asked; it never tags, pushes a tag or approves
the `release` environment unless the maintainer explicitly tells it to do that step.
`.github/workflows/release.yml` runs on a pushed `v*.*.*` tag and enforces the checks named below.

### Before

1. `main` is green: the last `CI` and `CodeQL` runs on `main` passed. The `release` environment
   exists with the maintainer as required reviewer and holds the four signing secrets named in
   the header of `release.yml`. The keystore itself exists only in the maintainer's password
   manager and in those secrets; an agent never asks for it, prints it or stores it.
2. If the release changes the Android target (compileSdk, targetSdk, minSdk), the Tangem SDK,
   Material or AppCompat, the signing path, or the UI: the maintainer has run
   `docs/device-test-checklist.md` on a real phone with a card. An agent cannot do this. Ask the
   maintainer to confirm it was done for this commit; do not continue without that answer.
3. Choose the version (SemVer, from the user's point of view):
   - MAJOR: users cannot update in place or lose something: a new package name or application
     ID, a new signing key, a removed chain or token, a higher minSdk.
   - MINOR: new chains, tokens or features, compatible behaviour changes.
   - PATCH: fixes, dependency updates and other changes with no new behaviour.

### Release PR

4. On a branch, in one PR:
   - `gradle.properties`: `VERSION_NAME=X.Y.Z` and `VERSION_CODE` raised by one. `VERSION_CODE`
     must strictly increase (Android refuses to install a lower one over a higher one); the
     workflow does not check it.
   - `CHANGELOG.md`: rename `## [Unreleased]` to `## [X.Y.Z] - YYYY-MM-DD`, add an empty
     `## [Unreleased]` above it, and update the links at the bottom:
     `[Unreleased]: .../compare/vX.Y.Z...HEAD` and `[X.Y.Z]: .../compare/vPREVIOUS...vX.Y.Z`.
     The workflow uses the text under `## [X.Y.Z]` as the release notes and fails if it is
     missing or empty.
5. Merge the PR into `main` like any other change (required checks, one approval).

### Tag

6. The maintainer (or an agent, only when told to) tags the commit that the release PR created on
   `main` with an annotated tag and pushes it:

   ```sh
   git fetch origin && git tag -a vX.Y.Z -m "vX.Y.Z" <merge-commit> && git push origin vX.Y.Z
   ```

   A version with a `-` (for example `2.1.0-rc.1`) is published as a pre-release.

### What the workflow does

7. Job `Verify, test, SBOM` (no secrets): fails unless `gradle.properties` has exactly one
   `VERSION_NAME`, the tag is `v` plus that value, the tagged commit is on `main`, and
   `CHANGELOG.md` has a non-empty `## [X.Y.Z]` section; then runs the unit tests and builds the
   CycloneDX SBOM.
8. Job `Build signed APK` waits for approval of the `release` environment; the maintainer
   approves it in the run ("Review deployments"). Only this job sees the keystore. It builds the
   release APK and fails unless `apksigner` finds exactly one signer that is not the debug
   certificate, and, if the variable `RELEASE_CERT_SHA256` is set, that it matches. It writes
   `SHA256SUMS.txt` for the APK and the SBOM.
9. Job `Publish release`: checks `SHA256SUMS.txt`, attests build provenance for the three files,
   and creates the GitHub release `vX.Y.Z` with the CHANGELOG section as notes.

### After

10. In the run summary, the signing certificate SHA-256 must be
    `ee5d89fcb8b68f7c6f525df2ecad2ad97e3fae40dff71bee49f8b17ebb4a91bf` (DN
    `CN=TangemUnichainHelper, O=Blackmesa-Canteen`). The repository variable
    `RELEASE_CERT_SHA256` holds that value, so the workflow enforces it. The key was created
    for 2.0.0; v1.2.1 was signed with another, retired key (see `docs/verifying-releases.md`).
11. The release has exactly `tangem-unichain-helper-vX.Y.Z.apk`, `sbom.cdx.json` and
    `SHA256SUMS.txt`. Download them and check:

    ```sh
    sha256sum -c SHA256SUMS.txt
    gh attestation verify tangem-unichain-helper-vX.Y.Z.apk --repo Blackmesa-Canteen/TangemUnichainHelper
    ```

    The full check, including `apksigner`, is in `docs/verifying-releases.md`.

### If the run fails

- Never move, delete or re-push a tag that was pushed, and never upload or replace release files
  by hand.
- `Verify, test, SBOM` failed (wrong version, commit not on `main`, missing CHANGELOG section,
  test failure): nothing was built or published. Fix it on `main` through a PR and release a new
  patch version with a new tag. A purely transient failure (network, runner) can be re-run.
- `Build signed APK` failed: nothing was published. A transient failure or a missing secret can
  be fixed and the failed jobs re-run (approval is asked again). A wrong or debug certificate:
  stop and tell the maintainer; do not publish.
- `Publish release` failed before the release existed: re-run the failed jobs. If the release
  was created, do not re-run; check its files as in steps 10 and 11.
- A published release that turns out to be wrong stays as it is: fix forward with a new patch
  version and say in its CHANGELOG entry what was wrong.
