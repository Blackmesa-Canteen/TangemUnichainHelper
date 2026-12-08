# Dependency verification

The build checks every downloaded dependency against a SHA-256 checksum recorded in
`gradle/verification-metadata.xml`, and limits which repository may serve which group
(`settings.gradle.kts`). A dependency whose checksum is missing or different fails the build.
Reference: [Gradle: Verifying dependencies](https://docs.gradle.org/9.8.0/userguide/dependency_verification.html)
(the 9.8.0 page; the 9.9.x pages were served without their body when this was written).

## Repositories

| Repository     | Serves                                                         |
|----------------|----------------------------------------------------------------|
| Google Maven   | `androidx.*`, `com.android.*`, `com.google.*` only             |
| JitPack        | `com.github.Tangem.tangem-sdk-android` only, and that group only from JitPack (`exclusiveContent`) |
| Maven Central  | everything else                                                |

The Gradle Plugin Portal is not used by the build. It is used only by the release SBOM init script
(`.github/gradle/cyclonedx-init.gradle`), which declares its own repository.

Only the two Tangem SDK modules (`android`, `core`) come from JitPack. Their transitive dependencies
(`com.skyfishjy.ripplebackground:library`, `at.favre.lib:armadillo` and the other `at.favre.lib`
modules, `com.github.jnr:*`) are on Maven Central. This was checked by resolving from an empty
Gradle home with `--info` and reading the download URLs.

## What is verified

- Every artifact Gradle resolves for `test`, `lint`, `assembleDebug`, `assembleRelease` and
  `cyclonedxBom` (with the init script): libraries, plugins, the init script's CycloneDX plugin, and
  tools AGP resolves as dependencies (aapt2, lint). Generation resolves every resolvable
  configuration, so `androidTest` dependencies are included too. 623 components, 1174 artifacts.
- POM and Gradle module metadata files (`verify-metadata` is `true`). A tampered POM could otherwise
  add a transitive dependency.
- The check runs on every build, also against artifacts already in the local Gradle cache.

## What is not verified

- **Trust on first use.** The checksums are whatever the repositories served on 2026-12-08, when the
  file was generated. Nothing proves those files were the authentic ones; the file only proves that
  later builds get the same bytes.
- **No signatures.** `verify-signatures` is `false`. The Tangem SDK on JitPack has no `.asc`
  signature at all, and neither do some Google Maven artifacts in this build (checked: Material
  Components 1.14.0, `androidx.fragment` 1.5.4; recent AndroidX and AGP artifacts are signed).
  Signature checks would protect the low-risk part of the build and leave the most sensitive
  dependency on checksums anyway, at the cost of maintaining a trusted key list. Checksums only
  keeps one mechanism and one review process.
- **JitPack can rebuild.** JitPack builds from the GitHub tag on demand and may build again (for
  example after a cache purge). A rebuild is very unlikely to be byte-identical, so the build will
  then fail with a checksum mismatch. That is the intended behaviour: do not regenerate to fix it
  (step 1 under "Updating after a dependency change"). A CI cache or local Gradle cache that still
  holds the old file hides a rebuild until the cache is gone.
- **Trusted without checks:** `*-sources.jar`, `*-javadoc.jar` and the Gradle source zip
  (`gradle-*-src.zip`), which Android Studio downloads during sync. They are not part of the build
  output.
- **Outside Gradle's dependency resolution:** the Gradle distribution (checked by
  `distributionSha256Sum` in `gradle/wrapper/gradle-wrapper.properties`), the JDK, Android SDK
  packages that AGP installs itself (for example `platforms;android-37`), and GitHub Actions (pinned
  by commit SHA in the workflows).

## Tangem SDK checksums

Recorded on 2026-12-08. The same values came from the Gradle cache (a fresh, empty Gradle home and
the existing shared one) and from a direct HTTPS download from JitPack outside Gradle.

| File                | SHA-256                                                            |
|---------------------|--------------------------------------------------------------------|
| `android-3.9.2.aar` | `7bf563f4503d3f0798b55b015496cfaf0efcc3b0966d10541cd286cd87b1a9fd` |
| `core-3.9.2.jar`    | `cdbecb8dd683fb8fc18b69f15c9b381db6744c149afbac92ac86490c4fc7c74d` |

JitPack's build log for 3.9.2 shows a build on 2024-10-28 from commit `160904e` (tag 3.9.2); the
files' `Last-Modified` header is 2026-03-19.

## Platform caveat

aapt2 is published per operating system (`-linux`, `-osx`, `-windows` classifiers). Generation on
Linux records only the Linux jar, so the macOS and Windows checksums for the current AGP version were
added by hand from Google Maven's `.sha256` files (each matched a fresh download). They have not been
tested on macOS or Windows. If a build on another OS fails with "checksum is missing" for an
OS-specific artifact, add it the same way: take the publisher's checksum, compare it with a
download, and add an `<artifact>` entry with an `origin` that says where it came from. When AGP is
updated, these entries have to be added again for the new aapt2 version.

## Updating after a dependency change

Dependabot does not update `gradle/verification-metadata.xml`. It edits only build files, the
version catalog, `gradle.lockfile` and the wrapper files
([supported files](https://docs.github.com/en/code-security/dependabot/ecosystems-supported-by-dependabot/supported-ecosystems-and-repositories#gradle));
support for dependency verification is an open request since 2020
([dependabot-core#1996](https://github.com/dependabot/dependabot-core/issues/1996)). Every Gradle
Dependabot PR that changes a resolved artifact therefore fails CI until a maintainer updates the
file on the PR branch. Do not automate that step: a bot that regenerates the file accepts whatever
was downloaded, which is what verification is meant to prevent.

1. Read the failure (the console, or `build/reports/dependency-verification/` in the CI artifact).
   - `checksum is missing from verification metadata`: expected for a new version. Continue.
   - `expected a 'sha256' checksum of ... but was ...`: an artifact you already pinned has different
     bytes. Stop. Do not regenerate. Find out why (JitPack rebuild, a re-published artifact, a
     compromised repository or local cache) before changing anything.
2. Regenerate from an empty components list and an empty Gradle home, so that stale entries
   disappear and nothing comes from a local cache. Gradle never removes entries on its own. This
   uses GNU sed; it keeps the header and the `<configuration>` block.

   ```sh
   sed -i '/<components>/,/<\/components>/{//!d}' gradle/verification-metadata.xml
   GRADLE_USER_HOME="$(mktemp -d)" ./gradlew --write-verification-metadata sha256 \
     test lint assembleDebug assembleRelease \
     cyclonedxBom --init-script .github/gradle/cyclonedx-init.gradle
   ```

   Do not use `--dry-run` or `help` for this: they skip task execution and miss artifacts resolved
   only while tasks run (for example lint and aapt2).
3. Put back the aapt2 `-osx.jar` and `-windows.jar` `<artifact>` entries, which step 2 dropped. If
   AGP did not change, copy them from `git show HEAD:gradle/verification-metadata.xml`. If it did,
   create them for the new aapt2 version from Google Maven's `.sha256` files (see above), e.g.
   `https://dl.google.com/android/maven2/com/android/tools/build/aapt2/<version>/aapt2-<version>-osx.jar.sha256`.
4. Review the diff:

   ```sh
   git diff --stat gradle/verification-metadata.xml
   git diff gradle/verification-metadata.xml | grep -E '^[-+] *<component '
   ```

   - Added and removed components should match the version bump and its transitive changes. Compare
     with `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` before and after.
   - Step 2 starts from an empty list, so it does not compare anything with the old checksums. A
     file that was pinned before and now has a different `sha256` is the same red flag as in step 1.
     This must print nothing (bash, run before committing):

     ```sh
     export LC_ALL=C
     pairs() { awk -F'"' '/<component /{c=$2":"$4":"$6} /<artifact name=/{a=$2} /<sha256 value=/{print c"/"a, $2}' "$@" | sort -k1,1; }
     join <(git show HEAD:gradle/verification-metadata.xml | pairs) <(pairs gradle/verification-metadata.xml) | awk '$2 != $3'
     ```
   - A new group that only JitPack has will fail to resolve; it needs an explicit decision and an
     entry in `exclusiveContent` in `settings.gradle.kts`, not a broader filter.
   - For a security-relevant dependency (the Tangem SDK, web3j, anything that handles keys or
     transactions), compare the new checksum with an independent source where one exists.
5. Check the result with an empty Gradle home:
   `GRADLE_USER_HOME="$(mktemp -d)" ./gradlew test lint assembleDebug assembleRelease cyclonedxBom --init-script .github/gradle/cyclonedx-init.gradle`
6. Commit the metadata change to the PR branch with a message that says what was reviewed.

## Adding a dependency

Add it to `gradle/libs.versions.toml` and the build file as usual, then follow steps 2 to 6 above.
If it is not on Google Maven or Maven Central, do not add a repository for all groups: add the exact
group to a new `exclusiveContent` block. A plugin for the release init script needs the
`cyclonedxBom` invocation in step 2, which is already included.

## If verification gets in the way locally

`./gradlew --dependency-verification lenient <tasks>` reports failures without failing the build.
Use it only to collect the list of missing entries; never commit a change made under it without the
review above, and never use it in CI.
