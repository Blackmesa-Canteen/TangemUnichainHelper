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
- `verify-metadata` is `true`: for the Tangem modules `android` and `core` (one upstream commit, see below) the `.aar`/`.jar`,
  `.pom` and `.module` files are pinned. A tampered POM or module file could otherwise add a
  dependency.
- `*-sources.jar` and `*-javadoc.jar` are trusted (Android Studio downloads them; they are not part
  of the build output).
- `verify-signatures` is `false`. The Tangem SDK on JitPack has no `.asc` signature.

Checked on 2026-12-11 (Tangem SDK commit `873e4db`): `--write-verification-metadata sha256` from an
empty Gradle home, run with `test lint assembleDebug assembleRelease cyclonedxBom --init-script
.github/gradle/cyclonedx-init.gradle`, exits 0 and its diff contains only the two Tangem components;
changing one hex digit of the `core-873e4db...jar` checksum makes `:app:compileDebugKotlin` fail with
"Dependency verification failed ... core-873e4db...jar ... from repository JitPack". Not rechecked
for this commit: a version bump of a trusted library resolving without a verification error.
(`assembleRelease` ran without signing secrets and produced an unsigned APK; the signed release
build is the release workflow's job.)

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

## Tangem SDK version

The version is the 40-character hash of an upstream commit, `873e4db28895b302f8671e0b47e4816349c5b29b`:
upstream `tangem/tangem-sdk-android` master on 2026-12-05 (tree
`c157b34c70560896befeb0d7ac5076afe0be8f14`, `VERSION` file 3.9.3). Upstream has no tags and no
releases any more, and its newer builds go only to GitHub Packages, which needs a token even for
public packages. JitPack builds any commit on request when its hash is the version, so that is the
only way to get a current build without a token.

**Risk: upstream rewrites history.** The commit that JitPack built 3.9.2 from (`160904e`) no longer
exists upstream (`gh api /repos/tangem/tangem-sdk-android/commits/160904e078` returns 422), and the
3.9.2 tag is gone. JitPack still serves the files it built, but if its copy is ever purged, or the
cache for this commit is lost, it may not be able to rebuild: the commit can disappear the same way.
The pinned checksums would then fail the build, not silently accept something else. If that happens, the
fallback is to commit the AAR and JAR to the repository under the same checksums; keep a copy of the
six files outside JitPack (for example from a Gradle cache) for that case.

## Tangem SDK checksums

Recorded on 2026-12-11 from an empty Gradle home. They are identical to the values of a direct HTTPS
download from JitPack outside Gradle. JitPack's build log for this commit
(`https://jitpack.io/com/github/Tangem/tangem-sdk-android/873e4db28895b302f8671e0b47e4816349c5b29b/build.log`)
shows a build that started on 2026-12-10 at 23:55 UTC and ended with `BUILD SUCCESSFUL`. The log
does not name the commit it built (git printed "dubious ownership" errors), so the commit comes
only from the version string passed to Gradle (`-Pversion=873e4db...`); it also says "Please specify
Java version in jitpack.yml" while building with JDK 17. The files' `Last-Modified` header is
2026-12-10 23:59 GMT. Gradle records the files under their versioned names
(`android-873e4db....aar`), the same as the `.module` files declare.

What ties the build to the commit beyond the version string: JitPack's `core-<hash>-sources.jar`
was unpacked and compared with `tangem-sdk-core/src/main/java` of a clone at `873e4db`
(`diff -rq`), and the two are identical (2026-12-11). JitPack serves no sources jar for `android`,
so that module was not compared. The sources jar is not pinned and is not proof of what the
binary contains.

| File                         | SHA-256                                                            |
|------------------------------|--------------------------------------------------------------------|
| `android-<hash>.aar`         | `a30e36bc2fd12fe8f909226e6be05f2788aef92731991fa8cd8100bde43642e1` |
| `core-<hash>.jar`            | `5f32e9fd93a7549fc2521d48e33a861a8967db820342add7406d93d28d58fbf6` |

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

1. Read the SDK's changes between the two commits. The SDK is part of the signing path: the rule in
   AGENTS.md applies (evidence from the SDK source with file and version, and a unit test that
   fails without any signing change). Check which kotlinx-coroutines version the new `core`
   declares and whether it still calls APIs that the app's coroutines version lacks; the Dependabot
   `ignore` entries in `.github/dependabot.yml` and the held versions in AGENTS.md follow from that.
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
   v=<version, a commit hash>; base=https://jitpack.io/com/github/Tangem/tangem-sdk-android
   for f in android/$v/android-$v.aar android/$v/android-$v.pom android/$v/android-$v.module \
            core/$v/core-$v.jar core/$v/core-$v.pom core/$v/core-$v.module; do
     printf '%s  %s\n' "$(curl -fsSL "$base/$f" | sha256sum | cut -d' ' -f1)" "${f##*/}"
   done
   ```

   Check JitPack's build log (`$base/$v/build.log`) for the build date and result, and that the
   commit exists upstream (`gh api /repos/tangem/tangem-sdk-android/commits/<hash>`). Upstream has no
   tags to compare with.
4. Update the table above and run the device test checklist
   ([device-test-checklist.md](device-test-checklist.md)) with a real card; only the maintainer can
   do that. Say in the commit message what was compared.

## Adding a dependency

From Google Maven or Maven Central: add it to `gradle/libs.versions.toml` and the build file; the
verification file does not change. From anywhere else: do not add a repository for all groups. Add
the exact group to a new `exclusiveContent` block in `settings.gradle.kts`, exclude the group from
the trust rule, and pin it as in steps 2 and 3 above.
