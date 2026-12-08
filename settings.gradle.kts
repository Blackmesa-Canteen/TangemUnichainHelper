// Repository scoping. Each group can be served by as few repositories as possible:
// - Google Maven only for androidx.*, com.android.* and com.google.* (it is never asked for anything else).
// - JitPack only for the Tangem SDK group, and that group only from JitPack (exclusiveContent).
// - Maven Central for everything else.
// The Gradle Plugin Portal is not listed: every plugin used here resolves from Google Maven or
// Maven Central. See docs/dependency-verification.md.
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        // JitPack builds artifacts from GitHub sources on demand, so it serves only the Tangem SDK.
        // The group is case-sensitive ("Tangem").
        exclusiveContent {
            forRepository {
                maven {
                    name = "JitPack"
                    url = uri("https://jitpack.io")
                }
            }
            filter {
                includeGroup("com.github.Tangem.tangem-sdk-android")
            }
        }
    }
}

rootProject.name = "TangemUnichainHelper"
include(":app")
