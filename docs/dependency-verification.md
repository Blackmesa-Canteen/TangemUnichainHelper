# Dependency verification

The build pins SHA-256 checksums for one dependency only: the Tangem SDK, which comes from JitPack.
Every other dependency is trusted. Repository scoping in `settings.gradle.kts` makes sure that
JitPack serves nothing else. Both live in `gradle/verification-metadata.xml` and
`settings.gradle.kts`; review every change to either file.
Reference: [Gradle: Verifying dependencies](https://docs.gradle.org/9.8.0/userguide/dependency_verification.html)
(the 9.8.0 page; the 9.9.x pages were served without their body when this was written).

## Why only the Tangem SDK

- **Maven Central and Google Maven do not let a published version be replaced.** A pinned checksum
  for their artifacts only repeats that guarantee, and it made every Gradle Dependabot PR fail CI,
  because Dependabot cannot update `verification-metadata.xml`
  ([dependabot-core#1996](https://github.com/dependabot/dependabot-core/issues/1996)).
- **JitPack builds from source on demand** and can serve a different file for the same version
  (after a cache purge, or if the tag on GitHub moves). Here it serves exactly one group,
  `com.github.Tangem.tangem-sdk-android`, which is also the dependency that talks to the card.

## How it is configured

`gradle/verification-metadata.xml`:

- `<trust group="^(?!(?i:com[.]github[.]tangem)([.]|$)).*$" regex="true"/>` trusts every group except
  `com.github.Tangem` and its subgroups, in any letter case. Gradle matches the pattern against the
  whole group name with Java's `String.matches`
  ([`DependencyVerificationConfiguration.TrustCoordinates`](https://github.com/gradle/gradle/blob/v9.9.3/platforms/software/dependency-management/src/main/java/org/gradle/api/internal/artifacts/verification/verifier/DependencyVerificationConfiguration.java)),
  so the negative lookahead works; trusted means Gradle does not check the artifact at all.
- `verify-metadata` is `true`: for the Tangem modules `android` and `core` (3.9.2) the `.aar`/`.jar`,
  `.pom` and `.module` files are pinned. A tampered POM or module file could otherwise add a
  dependency.
- `*-sources.jar` and `*-javadoc.jar` are trusted (Android Studio downloads them; they are not part
  of the build output).
- `verify-signatures` is `false`. The Tangem SDK on JitPack has no `.asc` signature.

Checked on 2026-12-08: the normal build (`clean test lint assembleDebug assembleRelease`) and the
release SBOM task pass; changing one hex digit of the `core-3.9.2.jar` checksum fails the build; a
version bump of a trusted library (not in the file) resolves from an empty Gradle home without a
verification error; and `--write-verification-metadata` from an empty Gradle home writes exactly the
six Tangem entries and nothing else.

`settings.gradle.kts` scopes the repositories:

| Repository     | Serves                                                         |
|----------------|----------------------------------------------------------------|
| Google Maven   | `androidx.*`, `com.android.*`, `com.google.*` only             |
| JitPack        | `com.github.Tangem.tangem-sdk-android` only, and that group only from JitPack (`exclusiveContent`) |
| Maven Central  | everything else                                                |

The Gradle Plugin Portal is used only by the release SBOM init script
(`.github/gradle/cyclonedx-init.gradle`), which declares its own repository. The Tangem SDK's own
dependencies (`com.skyfishjy.ripplebackground`, `at.favre.lib`, `com.github.jnr`) come from Maven
Central and are trusted like any other.

## How the two mechanisms cover each other

- **The checksums do not depend on the repository.** Gradle verifies by group, module, version and
  file name. If the `exclusiveContent` rule were removed and JitPack added as an ordinary repository,
  or if some other repository offered a `com.github.Tangem.tangem-sdk-android` artifact, its bytes
  would still have to match the pins. A Tangem artifact cannot be resolved unverified from any
  repository. Without JitPack at all the SDK does not resolve and the build fails.
- **Repository scoping protects the trusted groups.** Trusting everything else is reasonable only
  because those groups come from repositories that never replace a version. If JitPack were an
  ordinary repository, Gradle could ask it for any group, JitPack could build and serve, say, a
  `com.github.*` module from a GitHub repository, and that artifact would be trusted. Keep JitPack
  inside `exclusiveContent`, and never add another repository without a content filter.

## What is not covered

- **A compromised Maven Central or Google Maven** (or a stolen publisher account combined with a
  repository-side failure) that replaces an existing version. The previous file, which pinned all
  623 components, would have caught that; this one does not.
- **Build plugins and tools**: the Android Gradle Plugin, the Kotlin Gradle plugin, the CycloneDX
  plugin, aapt2 and lint. They run with the build's full rights, including in the release job that
  holds the signing key.
- **New versions.** A malicious version published under a legitimate name was never caught by
  checksums (trust on first use). Dependabot proposes new versions after a 7-day cooldown; patch and
  minor updates are merged automatically once CI, CodeQL and dependency review pass (AGENTS.md,
  "Dependency maintenance"). Dependency review only knows published advisories.
- **The local Gradle cache** for trusted groups: a modified file there is no longer detected.
- **Trust on first use** for the Tangem SDK: the checksums are what JitPack served when they were
  recorded; they prove that later builds get the same bytes, not that those bytes were authentic.
- **Outside Gradle's dependency resolution:** the Gradle distribution (checked by
  `distributionSha256Sum` in `gradle/wrapper/gradle-wrapper.properties`), the JDK, Android SDK
  packages that AGP installs itself, and GitHub Actions (pinned by commit SHA).

## Tangem SDK checksums

Recorded on 2026-12-08. The same values came from the Gradle cache (a fresh, empty Gradle home and
the existing shared one) and from a direct HTTPS download from JitPack outside Gradle. JitPack's
build log for 3.9.2 shows a build on 2024-10-28 from commit `160904e` (tag 3.9.2); the files'
`Last-Modified` header is 2026-03-19.

| File                | SHA-256                                                            |
|---------------------|--------------------------------------------------------------------|
| `android-3.9.2.aar` | `7bf563f4503d3f0798b55b015496cfaf0efcc3b0966d10541cd286cd87b1a9fd` |
| `core-3.9.2.jar`    | `cdbecb8dd683fb8fc18b69f15c9b381db6744c149afbac92ac86490c4fc7c74d` |

The `.pom` and `.module` values are in the metadata file.

## If the build fails with a checksum error

- `expected a 'sha256' checksum of ... but was ...` for a Tangem file: JitPack served different
  bytes for a pinned version (most likely a rebuild). Stop. Do not regenerate the file. Download the
  file directly from JitPack, compare, and find out why before changing anything. A CI or local
  Gradle cache that still holds the old file hides a rebuild until the cache is gone.
- `checksum is missing from verification metadata`: expected only when the Tangem SDK version
  changes. Follow the procedure below.

`./gradlew --dependency-verification lenient <tasks>` reports failures without failing the build.
Use it only to collect information; never in CI.

## Upgrading the Tangem SDK

The only manual dependency update. Dependabot ignores the SDK (`.github/dependabot.yml`), and the
auto-merge workflow would not merge it anyway.

1. Read the SDK's changes between the two tags. The SDK is part of the signing path: the rule in
   AGENTS.md applies (evidence from the SDK source with file and version, and a unit test that
   fails without any signing change). Check whether the new version still needs
   kotlinx-coroutines 1.8.1 (`FlowKt.asFlow(BroadcastChannel)` in `core`); if not, the pin in
   `gradle/libs.versions.toml` and most `ignore` entries in `.github/dependabot.yml` can go.
2. Change `tangemSdk` in `gradle/libs.versions.toml`, delete the two Tangem `<component>` entries
   from `gradle/verification-metadata.xml`, and record the new checksums from an empty Gradle home:

   ```sh
   GRADLE_USER_HOME="$(mktemp -d)" ./gradlew --write-verification-metadata sha256 \
     test lint assembleDebug assembleRelease \
     cyclonedxBom --init-script .github/gradle/cyclonedx-init.gradle
   ```

   The diff must add only `com.github.Tangem.tangem-sdk-android` components (`android` and `core`,
   each with its `.aar`/`.jar`, `.pom` and `.module`). Anything else means a dependency outside the
   trusted groups appeared; find out why.
3. Download the same six files directly from JitPack and compare:

   ```sh
   v=X.Y.Z; base=https://jitpack.io/com/github/Tangem/tangem-sdk-android
   for f in android/$v/android-$v.aar android/$v/android-$v.pom android/$v/android-$v.module \
            core/$v/core-$v.jar core/$v/core-$v.pom core/$v/core-$v.module; do
     printf '%s  %s\n' "$(curl -fsSL "$base/$f" | sha256sum | cut -d' ' -f1)" "${f##*/}"
   done
   ```

   Check JitPack's build log (`$base/$v/build.log`) for the commit it built, and compare that with
   the tag on GitHub.
4. Update the table above and run the device test checklist
   ([device-test-checklist.md](device-test-checklist.md)) with a real card; only the maintainer can
   do that. Say in the commit message what was compared.

## Adding a dependency

From Google Maven or Maven Central: add it to `gradle/libs.versions.toml` and the build file; the
verification file does not change. From anywhere else: do not add a repository for all groups. Add
the exact group to a new `exclusiveContent` block in `settings.gradle.kts`, exclude the group from
the trust rule, and pin it as in steps 2 and 3 above.
