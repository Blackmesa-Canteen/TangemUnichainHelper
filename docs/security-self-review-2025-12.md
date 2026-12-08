# Security self-review of v1.1.0 (December 2025)

- **Date:** 2025-12-19
- **Version reviewed:** 1.1.0 (multi-chain: Unichain and Sepolia)
- **Reviewer:** an AI coding assistant (Anthropic's Claude), at the maintainer's request.
- **What this is:** a self-review of the project's own code. It is **not an independent security
  audit**: nobody outside the project reviewed the app, and the review did not include a test
  with a card, dynamic analysis, or a review of the Tangem SDK or web3j.
- **Scope:** hard-coded secrets, input validation, network connections, key handling and
  signing, logging, and the CI security workflows of that time. The Kotlin files reviewed are
  listed at the end.

This file was first published as `SECURITY_AUDIT.md` with the status "PASSED". It was renamed
and retitled in December 2026 because "audit" and "passed" overstated what was done. The findings
below are unchanged except where marked as a correction.

## Changes since this review

The review describes v1.1.0. Later changes that affect it:

- The signing path gained checks this review did not cover: the recovery ID is never guessed
  (it used to fall back to 0 for unusable keys), `eth_chainId` is verified before balances,
  preparation and signing, prepared transfers are bound to their chain, the nonce is re-checked
  before signing, amounts are converted exactly, and signatures damaged by a Tangem SDK padding
  bug are repaired. See [CHANGELOG.md](../CHANGELOG.md) and [signing-design.md](signing-design.md).
- `android:allowBackup` is `false` since 1.2.1.
- The workflows `security.yml` and `pr.yml` described below were replaced by `ci.yml` (unit
  tests, Android lint and a debug build), `codeql.yml`, `dependency-review.yml` and
  `scorecard.yml`. Gitleaks was dropped in favour of GitHub secret scanning and push protection.
  Releases are built and signed by `release.yml`, with an SBOM, checksums and a build provenance
  attestation ([verifying-releases.md](verifying-releases.md)).
- The current threat model is in [SECURITY.md](../SECURITY.md).

## Summary of findings

| Area                     | Result                                                       |
| ------------------------ | ------------------------------------------------------------ |
| Hard-coded secrets       | None found                                                   |
| Input validation         | Address format and EIP-55 checksum validation in place       |
| Network connections      | All RPC endpoints use HTTPS                                  |
| Key handling and signing | Signing happens on the card; the app holds no private key    |
| Logging                  | One issue: debug logging was on in release builds. Fixed     |

## 1. Hard-coded secrets

Method: searched the sources and configuration (`gradle.properties` and all Kotlin files under
`app/src/main/`) for `password`, `secret`, `api_key`, `private_key` and `token`, and reviewed the
hard-coded addresses.

Result: no API keys, passwords or credentials. The hard-coded values are public: token contract
addresses (USDC and USDT on Unichain) and public RPC URLs.

## 2. Input validation

`AddressUtils.validateAddress` checks, in order: not empty, `0x` prefix, length 42, hexadecimal
characters, and, when the address has mixed case, the EIP-55 checksum. On a checksum mismatch it
suggests the correctly checksummed address. An all-lowercase or all-uppercase address carries no
checksum, so a typo in such an address is not caught.

## 3. Network connections

RPC endpoints at v1.1.0, all HTTPS:

| Chain    | Endpoints, in order                                                       |
| -------- | ------------------------------------------------------------------------- |
| Unichain | `https://unichain.drpc.org`, `https://mainnet.unichain.org`               |
| Sepolia  | `https://sepolia.drpc.org`, `https://rpc.sepolia.org`, `https://rpc2.sepolia.org` |

Correction: the original text listed `https://rpc.sepolia.org` as the primary Sepolia endpoint and
`https://sepolia.drpc.org` as the only fallback; the table above is what v1.1.0's `Chain.kt`
contains.

Transactions use EIP-155: the chain ID is part of the signed hash and of
`v = chainId * 2 + 35 + recoveryId`, so a signed transaction is valid on one chain only. TLS uses
Android's default certificate validation; there is no certificate pinning.

## 4. Key handling and signing

The app computes the transaction hash (Keccak-256) and sends it to the card over NFC. The card
signs it with secp256k1 and returns the signature; the private key never leaves the card. The
key is derived at `m/44'/60'/0'/0/0`. The app holds public keys and signatures only.
`TangemManager` accepts compressed (33-byte) and uncompressed (64 or 65-byte) public keys when it
computes the address.

The original text also stated that the card's access code is required for every signature. That
is behaviour of the Tangem card and SDK, not something the app enforces, and was not verified in
this review.

## 5. Logging

**Issue (medium):** `TangemUnichainApp` planted `Timber.DebugTree()` in every build, so release
builds wrote transaction hashes, public keys, addresses, signatures and RPC details to the device
log.

**Fix applied during the review:** the tree is planted only when `BuildConfig.DEBUG` is true.
Debug builds keep full logging; release builds log nothing through Timber.

## CI security workflows at the time

`security.yml` ran on pushes to `main`, on pull requests and weekly: Gitleaks (secrets), CodeQL
(static analysis of Java and Kotlin), a Gradle dependency check, and Android lint. `pr.yml` gated
pull requests on secret detection, CodeQL, unit tests and the build, with lint as a warning only.
Both have since been replaced (see above).

## Recommendations made at the time

Done during the review: release builds without debug logging; the CI workflows above.

For later consideration:

1. Certificate pinning for RPC connections.
2. R8/ProGuard minification for release builds (`isMinifyEnabled` is still `false`).
3. A warning on rooted devices.
4. Regular dependency updates (Dependabot now proposes them weekly).

## Files reviewed

The Kotlin package of v1.1.0: `MainActivity.kt`, `TangemUnichainApp.kt`, `core/AddressUtils.kt`,
`core/Chain.kt`, `core/GasUtils.kt`, `core/NetworkConstants.kt`, `core/TangemManager.kt`,
`core/Token.kt`, `core/TokenContractRegistry.kt`, `core/Web3Manager.kt` and
`ui/MainViewModel.kt`.
