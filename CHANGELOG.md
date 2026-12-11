# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [2.1.0] - 2026-12-11

### Security

- **No double payment after an unclear broadcast:** when an RPC endpoint took a transaction and
  then timed out, and the next one answered "already known", the app reported a failed send and
  suggested trying again, although the transaction was on its way. The app now computes the
  transaction hash itself, counts "already known" as sent, and looks the hash up when no endpoint
  accepted it. If it still cannot tell, it shows "Transaction Status Unknown" with the hash and the
  explorer link, and the next transfer from that card on that network first checks that hash.
- **Gas caps:** a gas price above 10 Gwei on Unichain or 500 Gwei on Sepolia, or a gas limit above
  1,000,000, is refused, whether it comes from the RPC or the gas editor.
- **One transfer at a time:** a second tap on Prepare Transfer or Sign & Send does nothing while
  one runs, and the network, the card and the gas cannot be changed meanwhile. Signing, encoding
  and broadcasting use the network the transfer was prepared on.
- **Sender shown and checked:** the confirmation shows the sending address (From). Scanning a card
  clears a prepared transfer, and a transfer is only signed by the card it was prepared for.
- **Recipient checks:** the zero address and the built-in token contracts are refused as
  recipients. An address typed with `0X` is now sent correctly instead of being signed as an
  invalid transaction.
- **Nonce cross-check:** the pending nonce is compared with a second, different RPC endpoint of
  the network, when one answers, before preparing and before signing.
- Debug builds no longer log the signed transaction in `Web3Manager`, only its hash.

### Fixed

- **Fewer "try again" errors on busy public endpoints:** reading balances, the nonce, the gas
  price and gas estimates now moves on to the network's next RPC endpoint when one fails to answer
  (for example HTTP 429, too many requests), instead of stopping. Each endpoint is checked for the
  right chain ID before it is used.
- **Max for the native currency** now reserves the same fee that Prepare Transfer uses, so Max
  followed by Prepare no longer fails with "Insufficient ETH".
- **Token after a network switch:** the transfer form now selects the native currency and clears
  the amount, instead of preparing the native currency while no token was shown as selected.
- **Sepolia could not be selected:** all three built-in Sepolia RPC endpoints had stopped working
  (dRPC dropped it from its free plan, `rpc.sepolia.org` and `rpc2.sepolia.org` are gone). The app
  now uses `rpc.sentio.xyz`, `api.zan.top` and `ethereum-sepolia-public.nodies.app`.
- **The result of a transfer was shown off screen.** The transaction result and error cards are at
  the top of the screen, the Sign button far below; the screen now scrolls to the top when either
  appears.

### Changed

- **Tangem SDK:** 3.9.2 → the JitPack build of upstream commit `873e4db` (2026-12-05). The app
  still runs offline card attestation and still cannot tell a genuine Tangem card from a fake one.
  A card that fails the card key check is now refused by the SDK itself, with the same "Do not use
  it" message as before. Scan, signing check and a Sepolia transfer were tested with a real card
  on a Pixel 10a (Android 17); a card that fails the check cannot be produced on purpose.
- kotlinx-coroutines 1.8.1 → 1.10.2: the new Tangem SDK no longer needs the old version.
- Material Components 1.14.0 → 1.12.0: the new Tangem SDK's NFC sheet cannot be shown with
  1.13.0 or later.
- **Card scan:** the app uses the first secp256k1 wallet that has a public key, and says so when
  the card returns none. A card that requires a backup and has none (firmware 8.59 or later) is
  refused with "Card Backup Required". The backup is the card's own, made in the Tangem app; this
  app still stores nothing.
- **New app icon:** a card with a send arrow under NFC waves, replacing the chain-link icon. The
  unused pre-Android 8 bitmap icons are removed (minSdk is 26, which always uses the adaptive icon).

## [2.0.0] - 2026-12-08

Two release candidates came first: 2.0.0-rc.1 was tagged but not published (the release workflow
could not read the certificate from `apksigner`'s verbose output), and 2.0.0-rc.2 was published as
a pre-release from the same code as this release.

### Changed

- **Breaking:** the package name and application ID change from the Android Studio template
  default to `io.github.blackmesacanteen.tangemunichainhelper`. Android treats this as a
  different app: it installs next to 1.x instead of updating it.
  Uninstall 1.x; the app stores no data.
- **New signing key.** Releases from 2.0.0 on are signed with a new key (certificate SHA-256
  `ee5d89fcb8b68f7c6f525df2ecad2ad97e3fae40dff71bee49f8b17ebb4a91bf`); the key used for 1.x is
  retired. Because the package name changes in the same release, nobody updates across the two
  keys.
- **Toolchain:** Gradle 8.13 → 9.9.3, AGP 8.13.1 → 9.5.3 (built-in Kotlin, the `kotlin-android`
  plugin is removed), Kotlin 2.0.21 → 2.4.21, compileSdk and targetSdk 36 → 37 (minSdk stays 26).
- **Dependency supply chain:** JitPack may now serve only the Tangem SDK group; Google Maven only
  `androidx.*`, `com.android.*` and `com.google.*`; everything else comes from Maven Central. The
  Gradle Plugin Portal is no longer a repository of the build.
- All dependencies are declared in `gradle/libs.versions.toml`; Compose versions come from the
  Compose BOM (2025.11.01: Compose 1.9.5, Material3 1.4.0).
- Material Components 1.10.0 → 1.14.0, web3j 5.0.1 → 5.0.2.
- kotlinx-coroutines is now strictly pinned to 1.8.1, the version the app already resolved.
  Tangem SDK 3.9.2 calls `asFlow(BroadcastChannel)`, which was removed in coroutines 1.9.0. The
  pin keeps Compose ≤ 1.9, Lifecycle ≤ 2.9 and Activity ≤ 1.11 until a Tangem SDK release drops
  that API.
- CI: one `ci.yml` workflow runs unit tests, Android lint and a debug build on every push to
  `main` and every pull request. Lint failures now fail the build. GitHub Actions are pinned to
  commit SHAs.
- Release workflow rebuilt: the tag must match `VERSION_NAME` and be on `main`, and
  `CHANGELOG.md` must have a section for the version. Only the build job sees the keystore, and
  it runs in the `release` environment, which needs approval. The build fails if the APK is
  unsigned, signed with the debug key, or has more than one signer. The APK is published as
  `tangem-unichain-helper-vX.Y.Z.apk`.
- Issue templates are forms; the PR template is shorter.
- Documentation rewritten: a shorter README, developer material in `docs/development.md` (was
  `DEVELOPER.md`), the signing design history in `docs/signing-design.md`, release verification
  in `docs/verifying-releases.md`, and new `SECURITY.md`, `CONTRIBUTING.md` and `AGENTS.md`.
- `SECURITY_AUDIT.md` moved to `docs/security-self-review-2025-12.md` and is retitled as what it
  is: an AI-written self-review of v1.1.0, not an independent audit.
- **Card scan:** the Tangem SDK now runs offline card attestation. Every scan showed "Online
  attestation failed" because the server Tangem SDK 3.9.2 asks (`verify.tangem.com`) no longer
  exists. The card still has to prove it holds its card key, and a card that fails is refused
  ("Do not use it"). The app no longer sends the card ID and card public key to Tangem, cannot
  tell a genuine card from a fake one (see `SECURITY.md`), and no longer flags Tangem development
  cards.

### Added

- Card signing check: after a scan, the card signs a fixed EIP-191 test message (not a
  transaction) and the app verifies the signature on the phone, so a card can be tested with the
  app without funds or a network connection. Nothing is sent. The message and the 65-byte
  signature can be copied for an external "verify signed message" tool.
- Each release ships `SHA256SUMS.txt`, a CycloneDX SBOM (`sbom.cdx.json`) and a GitHub build
  provenance attestation for the APK, the SBOM and the checksum file.
- Gradle dependency verification: `gradle/verification-metadata.xml` pins the SHA-256 of the
  Tangem SDK artifacts (served by JitPack, which can rebuild a version). All other groups are
  trusted, because Maven Central and Google Maven do not allow a published version to be
  replaced. See `docs/dependency-verification.md`.
- Dependabot auto-merge (`dependabot-auto-merge.yml`): patch and minor updates are approved and
  merged once the required checks pass. Major updates and updates of AGP, Kotlin,
  kotlinx-coroutines, the Gradle wrapper, the Tangem SDK and web3j wait for the maintainer.
  Updates that cannot work with kotlinx-coroutines 1.8.1 or minSdk 26 are not proposed.
- `AGENTS.md` describes the release procedure and the dependency maintenance rules.
- `docs/roadmap.md`: what is planned next, starting with the Tangem SDK upgrade.
- `docs/device-test-checklist.md`: what to check on a phone with a card before a release.
- CodeQL (`security-extended`), dependency review and OpenSSF Scorecard workflows; Dependabot for
  Gradle and GitHub Actions (weekly, 7-day cooldown).
- `Eip155VectorTest`, which checks the legacy-transaction signing hash, recovery ID and signed
  RLP against the published EIP-155 example.

### Fixed

- **Gas editor:** gas price is edited as exact decimal Gwei. Sub-gwei prices (normal on L2s) no
  longer show as `0` and are no longer saved as 0 wei; invalid, zero or negative gas price or gas
  limit input shows an error instead of being ignored.
- **Amount precision:** amounts with more decimals than the token supports (e.g. `1.2345678`
  USDC) are rejected with a clear error instead of being silently truncated.
- **Confirmation screen:** shows the real token symbol (a USDT transfer was shown as ETH) and the
  network the transfer was prepared for.
- **Stale nonce:** the pending nonce is fetched again right before signing; if another
  transaction was sent from the account meanwhile, the transfer must be prepared again.
- **ERC-20 gas estimation:** a failed estimate now stops preparation with a clear error instead
  of silently using a default gas limit (the transfer would probably revert). Native transfers
  keep the 21000 default.
- **Gas edits:** edited gas values are checked against the balance (amount + fee, or fee for
  token transfers) before they are accepted.
- **Error messages:** the generic network error no longer names Unichain when another network is
  selected.
- **Tangem SDK signature padding:** works around a Tangem SDK 3.9.2 bug (`Secp256k1.normalize`
  copies n − s without left-padding) that made about 1 in 256 high-S card signatures fail with
  "Could not determine correct recovery ID"; such signatures are now repaired, and only accepted
  when they recover the card's public key.
- **Edge-to-edge:** the app now handles system bars, display cutouts and the keyboard itself
  (Android 15+ enforces edge-to-edge for apps targeting API 35+): status bar icons stay light
  over the top bar, and form fields stay above the keyboard.

### Security

- **Recovery ID:** signing now fails if the card's public key cannot be decompressed or has an
  unexpected size, instead of guessing recovery ID 0.
- **Chain verification:** `eth_chainId` is checked before balances are loaded and before a
  transfer is prepared or signed; a mismatch is a hard error. Reads fall back to the next URL in
  `Chain.rpcUrls` when an endpoint is unreachable.
- **Network switching:** a transfer prepared (or balances loaded) on one chain can no longer be
  used on another chain after switching networks. The network selector is disabled while a
  transfer is being prepared or signed.
- **Backup:** cloud backup and device transfer explicitly exclude all app data on Android 12+
  (`data_extraction_rules.xml`); the files were untouched samples before.

### Removed

- Unused dependencies (core-ktx, appcompat, ui-tooling-preview, espresso-core), the obsolete
  `composeOptions` block and `android.enableJetifier`.
- `build.sh`, the tracked `.idea/` directory, the template instrumented test and its androidTest
  dependencies.
- The `pr.yml` and `security.yml` workflows, replaced by `ci.yml` and the workflows above.
  Gitleaks is no longer run; GitHub secret scanning and push protection cover it.
- `PROJECT_SUMMARY.md`, an outdated generated summary that described files that do not exist.

## [1.2.1] - 2025-12-19

### Security
- **Disabled application backup** (`android:allowBackup="false"`) to prevent potential data exposure through Android backup mechanisms

### Fixed
- Removed unused variable in `MainViewModel.calculateMaxTransferAmount()`
- Fixed SECURITY.md vulnerability reporting link pointing to wrong repository

## [1.2.0] - 2025-12-19

### Changed
- **Major code refactoring** for improved maintainability
  - Split `MainActivity.kt` (1050 lines) into focused component files:
    - `ui/components/WalletComponents.kt` - Card scan, chain selector, balances
    - `ui/components/TransferComponents.kt` - Transfer form and confirmation
    - `ui/components/FeedbackComponents.kt` - Error and success cards
  - Split `MainViewModel.kt` (994 lines) into:
    - `ui/UiModels.kt` - Data classes (UiState, TransferParams, etc.)
    - `core/TransactionSigner.kt` - Transaction encoding and signing utilities
  - `MainActivity.kt` now ~140 lines (orchestration only)
  - `MainViewModel.kt` now ~600 lines (business logic only)

### Technical
- Extracted `TransactionSigner` utility with:
  - `encodeSignedTransaction()` - RLP encoding with EIP-155
  - `findRecoveryId()` - ECDSA recovery ID determination
  - `decompressPublicKey()` - secp256k1 key decompression
- Added comprehensive unit tests for `TransactionSigner` (10 tests)
- Total test count: 169 tests

## [1.1.2] - 2025-12-19

### Fixed
- Send Transaction token selector now shows all available tokens for the selected chain
  - Previously hardcoded to ETH and USDC only
  - Now dynamically displays tokens from `TokenContractRegistry` for the current chain

## [1.1.1] - 2025-12-19

### Added
- Custom app icon (chain link with upward arrow representing "chain rescue")
  - Purple-blue gradient background (crypto/blockchain themed)
  - White foreground with chain links and rescue arrow

### Changed
- Updated documentation for multi-chain consistency

## [1.1.0] - 2025-12-19

### Added
- **Multi-chain architecture** - Extensible support for any EVM chain
  - `Chain` sealed class with `Unichain`, `Sepolia`, and `Custom` types
  - `ChainRegistry` for managing available chains
  - `TokenContractRegistry` for chain-specific token contract addresses
  - Chain selector dropdown in UI
- Sepolia testnet support for development and testing
- Chain-aware transaction signing with dynamic chain ID
- `switchChain()` method for runtime chain switching
- Comprehensive unit tests for Chain and TokenContractRegistry

### Changed
- **Breaking**: `Token.ETH` renamed to `Token.Native` (deprecated alias available)
- **Breaking**: `Token.ERC20` no longer includes `contractAddress` (moved to `TokenContractRegistry`)
- Web3Manager now accepts `Chain` parameter and manages chain state
- MainViewModel includes `selectedChain` state and `selectChain()` method
- Transaction encoding uses chain-specific chain ID for EIP-155
- Explorer URLs now dynamically generated from chain configuration
- Updated documentation with multi-chain extension guides

### Deprecated
- `NetworkConstants.kt` - Use `Chain` properties instead
- `Token.ETH` - Use `Token.Native` instead
- `TokenRegistry.ETH` - Use `TokenRegistry.Native` instead

### Security
- GitHub Actions security scanning workflow added:
  - Gitleaks for secret detection
  - CodeQL SAST (Static Application Security Testing) for Java/Kotlin
  - Dependency vulnerability checking
  - Android Lint security checks
- Fixed Timber logging to only enable in debug builds
  - Prevents sensitive transaction data from being logged in production

### Technical
- Token definitions are now chain-agnostic (no contract addresses)
- Contract addresses managed per-chain in `TokenContractRegistry`
- UI dynamically shows tokens available for selected chain
- 159 unit tests (added Chain and TokenContractRegistry tests)

## [1.0.2] - 2025-12-19

### Added
- Added USDT (Tether USD) token support
  - Contract: `0x9151434b16b9763660705744891fa906f660ecc5`
  - Uses USDT0 (omnichain Tether via LayerZero)

### Fixed
- Fixed "only replay-protected (EIP-155) transactions allowed" error
- Transactions now use proper EIP-155 format with chain ID
- Fixed Tangem SDK JitPack dependency casing (JitPack is case-sensitive)

### Changed
- Transaction hash now includes chain ID (EIP-155 compliant)
- v value calculation updated: `chainId * 2 + 35 + recoveryId`
- Updated documentation to reflect EIP-155 signing process

### Security
- Added replay protection - transactions are now chain-specific
- Signed transactions for Unichain cannot be replayed on other chains

## [1.0.1] - 2025-12-19

### Fixed
- Fixed "Failed to convert CurveId to EllipticCurve" error when scanning newer Tangem cards
- Fixed 502 RPC errors when sending transactions

### Changed
- Upgraded Tangem SDK from 3.8.2 to 3.9.2 for newer card firmware support
- Upgraded Java compatibility from 17 to 21 (required by web3j 5.0.1)
- Switched primary RPC endpoint to dRPC for better reliability
- Added RPC fallback with automatic retry logic
- Increased Gradle JVM memory to 4GB for stable builds

### Technical
- Primary RPC: `https://unichain.drpc.org` (recommended by Unichain docs)
- Fallback RPC: `https://mainnet.unichain.org`
- CI/CD workflows updated with proper memory settings

## [1.0.0] - 2025-12-19

### Added
- Initial release
- Tangem NFC card scanning with derivation path support
- ETH balance display and transfer
- USDC (ERC-20) balance display and transfer
- Automatic gas estimation with 20% safety buffer
- Manual gas price and limit editing
- "Max" button with automatic gas reservation
- EIP-55 address checksum validation
- Transaction success screen with detailed info:
  - Transaction hash with copy button
  - Amount sent
  - Recipient address
  - Gas fee
  - Nonce (transaction number)
  - Explorer link
- User-friendly error messages with:
  - Error categorization (Card, Network, Balance, Validation, Transaction)
  - Helpful suggestions
  - Expandable technical details
- Support for adding new tokens easily via `TokenRegistry`
- Comprehensive unit tests (104 tests)

### Technical
- Uses legacy transaction format for Tangem compatibility
- Supports Unichain Mainnet (Chain ID: 130)
- Built with Jetpack Compose and Material Design 3
- MVVM architecture with StateFlow

### Security
- Private keys never leave Tangem card
- All signing happens in card's secure element
- Access code required for every signature
- Open source for audit

[Unreleased]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v2.1.0...HEAD
[2.1.0]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v2.0.0...v2.1.0
[2.0.0]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.2.1...v2.0.0
[1.2.1]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.2.0...v1.2.1
[1.2.0]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.1.2...v1.2.0
[1.1.2]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.1.1...v1.1.2
[1.1.1]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.1.0...v1.1.1
[1.1.0]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.0.2...v1.1.0
[1.0.2]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.0.1...v1.0.2
[1.0.1]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/compare/v1.0.0...v1.0.1
[1.0.0]: https://github.com/Blackmesa-Canteen/TangemUnichainHelper/releases/tag/v1.0.0
