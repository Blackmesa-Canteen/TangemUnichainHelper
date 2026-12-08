# Guidance for AI coding agents (and humans) working on this repository

Read this before changing anything. The maintainer reviews every change; your report must say
exactly what you ran and what you did not verify.

## 1. Rules

- **The signing path needs evidence.** Do not change `core/TransactionSigner.kt`,
  `core/TangemManager.kt`, `Web3Manager.getTransactionHashForTangemSigning`, or the sign, encode
  and broadcast steps of `MainViewModel.executeTransfer` without evidence from the Tangem SDK or
  web3j source (file and version) and a unit test that fails without the change. Read
  `docs/signing-design.md` first: every odd-looking part there (64-byte signatures, the recovery
  ID search, key decompression, master key plus derivation path, `v` as a `BigInteger`,
  hand-written RLP, hex data to bytes, the SDK padding repair) was found the hard way.
- **Never touch real funds.** Do not sign, broadcast or prepare transactions on a mainnet, and do
  not ask anyone to tap a card on your behalf. Unit tests must not use a network or a card.
  Anything that only a real card can confirm is unverified: say so.
- **Never commit secrets.** No keystores (`*.jks`, `*.keystore`), keystore passwords,
  `local.properties`, seed phrases, private keys, card access codes, or logs from a real card.
- **Do not lift pinned versions on your own.** kotlinx-coroutines is strictly 1.8.1 because
  Tangem SDK 3.9.2 calls an API removed in 1.9.0; the reasons are in `app/build.gradle.kts` and
  `gradle/libs.versions.toml`.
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
- A change to `release.yml`: `docs/verifying-releases.md` and the release steps in
  `CONTRIBUTING.md`.
- Dependency changes: the verification metadata, as `docs/dependency-verification.md` describes.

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
  `release.yml`.
