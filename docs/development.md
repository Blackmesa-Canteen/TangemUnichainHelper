# Development

How the app is built and laid out, what happens during a transfer, and how to add a chain or a
token. Rules for changes are in [CONTRIBUTING.md](../CONTRIBUTING.md); the reasons behind the
signing code are in [signing-design.md](signing-design.md).

## Build

Requirements: JDK 21, and the Android SDK with platform 37 (Android Studio installs it). A phone
with NFC and a Tangem card are needed only to test scanning and signing; emulators have no NFC.

```sh
git clone https://github.com/Blackmesa-Canteen/TangemUnichainHelper.git
cd TangemUnichainHelper
./gradlew test lint assembleDebug      # what CI runs
# APK: app/build/outputs/apk/debug/app-debug.apk
```

`./gradlew assembleRelease` signs with the keystore given by `KEYSTORE_PATH`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` (environment variables or Gradle
properties). Without all four it silently falls back to the debug key, which is why
`release.yml` checks the certificate of the APK it builds. Never commit a keystore or its
passwords.

The Tangem SDK's checksums are verified by Gradle: [dependency-verification.md](dependency-verification.md).

## Toolchain and pinned versions

| Item                       | Version            | Note                                                                    |
| -------------------------- | ------------------ | ----------------------------------------------------------------------- |
| Gradle (wrapper)           | 9.9.3              | `distributionSha256Sum` pinned in `gradle-wrapper.properties`            |
| Android Gradle Plugin      | 9.5.3              | Built-in Kotlin; there is no `kotlin-android` plugin                     |
| Kotlin                     | 2.4.21             | Also the Compose compiler plugin version; below 2.4.30 for CodeQL        |
| minSdk / compileSdk / targetSdk | 26 / 37 / 37  | card scan and signing check tested on Android 17 (Pixel 10a) with Tangem SDK 3.9.2 |
| Java target                | 21                 | `compileOptions`; web3j 5 needs Java 21                                  |
| Tangem SDK                 | `873e4db` (commit) | JitPack build of upstream commit `873e4db28895b302f8671e0b47e4816349c5b29b`; the group `com.github.Tangem` is case-sensitive |
| web3j                      | 5.0.2              | Newest web3j on Jackson 2; later versions need Jackson 3 (Android SDK 34+) |
| kotlinx-coroutines         | 1.10.2             | The version the Tangem SDK is built with; see below                     |
| Compose BOM                | 2025.11.01         | Not raised with the SDK upgrade; see below                               |
| activity-compose / lifecycle | 1.11.0 / 2.9.4   | Not raised with the SDK upgrade; see below                               |
| Material Components        | 1.12.0             | Used only by the Tangem SDK's NFC dialog; held below 1.13.0, see `libs.versions.toml` |

All versions live in `gradle/libs.versions.toml`.

**Coroutines.** Tangem SDK 3.9.2 called `kotlinx.coroutines.flow.FlowKt.asFlow(BroadcastChannel)`,
which kotlinx-coroutines removed in 1.9.0, so the app held coroutines at strictly 1.8.1, and that
held Compose below 1.10, Lifecycle below 2.10 and Activity below 1.12. The Tangem SDK build the
app uses now (`873e4db`) no longer uses `BroadcastChannel` and is itself built with coroutines
1.10.2 ([signing-design.md](signing-design.md#tangem-sdk-upgrade-from-392-to-873e4db)), so the pin
is gone. The AndroidX and Compose versions above were not raised in the same change; Dependabot
no longer ignores them and proposes them like any other update ([roadmap](roadmap.md)).

## Layout

Sources are under `app/src/main/java/io/github/blackmesacanteen/tangemunichainhelper/`; unit
tests mirror that path under `app/src/test/`.

| File                              | Role                                                                                       |
| --------------------------------- | ------------------------------------------------------------------------------------------ |
| `TangemUnichainApp.kt`            | Application class; plants the Timber debug tree in debug builds only                       |
| `MainActivity.kt`                 | Creates `TangemManager`, hosts the Compose screen                                          |
| `core/Chain.kt`                   | `Chain` (Unichain, Sepolia, `Custom`) and `ChainRegistry`                                  |
| `core/Token.kt`                   | `Token` (`Native`, `ERC20`), exact unit conversion, `TokenRegistry`                        |
| `core/TokenContractRegistry.kt`   | Contract address per chain ID and token symbol                                             |
| `core/AddressUtils.kt`            | Address format and EIP-55 checksum validation                                              |
| `core/GasUtils.kt`                | 20% gas buffer, formatting, exact parsing of edited gas price (Gwei) and gas limit          |
| `core/RpcEndpointSelector.kt`     | Pure rules for picking an RPC endpoint that reports the expected chain ID                  |
| `core/Web3Manager.kt`             | JSON-RPC through web3j: chain check, balances, nonce, gas, transaction building, signing hash, broadcast |
| `core/TangemManager.kt`           | Tangem SDK: scan, derived key and address, sign a hash                                     |
| `core/ScannedCard.kt`             | Pure scan decisions: which wallet's key to use, the message for a failed scan              |
| `core/TransactionSigner.kt`       | Recovery ID, SDK padding repair, key decompression, RLP encoding of the signed transaction |
| `core/SigningCheck.kt`            | Signing check: fixed test message, EIP-191 hash, 65-byte signature, address recovery        |
| `ui/MainViewModel.kt`             | State and the scan, balance, prepare, sign-and-send and signing check steps                |
| `ui/TransferChecks.kt`            | Pure pre-sign checks: funds, gas limit choice, nonce change                                |
| `ui/UiModels.kt`                  | `UiState`, `TransferParams`, `SigningCheckState`, `ErrorInfo`, `TransactionResult`         |
| `ui/components/`                  | Compose UI: card and network selector, transfer form and confirmation, signing check, error and result cards |

## What happens during a transfer

**Scan** (`TangemManager.scanCard`). The SDK is initialised with `defaultDerivationPaths` set to
`m/44'/60'/0'/0/0` for secp256k1, so the scan returns the derived key. The app takes the first
secp256k1 wallet on the card that has a public key (`ScannedCard.selectEthereumWallet`), computes
the address from the derived public key (decompressed if it is 33 bytes), and keeps the card ID,
the wallet's master public key, the derived public key and the path. A card that fails the card key
challenge never gets this far: the SDK ends the scan, and the app shows "Card Rejected"
([signing-design.md](signing-design.md#card-attestation-is-offline)). A card that requires a backup
and has none (firmware 8.59 or later) is refused with "Card Backup Required"; that is the card's
rule, and the app stores nothing. Balances are loaded after an `eth_chainId` check, and dropped if the user switched
networks while they were loading. A successful scan clears a prepared transfer, and a scan cannot
start while a transfer is being prepared or signed.

**Prepare** (`MainViewModel.prepareTransfer`), in this order; any failure stops with a message.
A second tap while a transfer is being prepared or signed does nothing (`TransferGuard`).

1. The recipient (`TransferChecks.validateRecipient`) must be a valid address (`0x` or `0X`, 40
   hex digits, EIP-55 checksum when the input has mixed case), not the zero address, not a token
   contract in `TokenContractRegistry` on any chain, and not the card's own address. It is kept
   in EIP-55 form with a lowercase `0x`.
2. The amount must be a number above zero, and is converted to the smallest unit exactly:
   more decimals than the token has (for example `1.2345678` USDC) is an error, not a rounding.
3. `Web3Manager.verifyChain` asks each URL in `Chain.rpcUrls`, in order, for `eth_chainId`. An
   unreachable endpoint falls through to the next; a different chain ID is a hard error and the
   remaining URLs are not tried. Later reads try the endpoint that passed first (see "RPC reads"
   below).
4. Pending nonce, and the pending nonce from another endpoint of the chain than the one that
   answered (`Web3Manager.getNonceFromSecondEndpoint`). If two different endpoints answer with
   different values, preparation stops (`TransferChecks.compareNonces`,
   `nonceDisagreementError`); if no other endpoint answers, the first value is used. A second
   value from the same endpoint never counts as agreement.
5. If an earlier broadcast from this card on this chain ended with an unknown outcome, its hash is
   looked up first (`UncertainTransfers.decide`): found means it was sent, so this transfer is not
   prepared; not found with the same pending nonce means it was dropped, and preparation goes on;
   anything else stops with "Transaction status unknown".
6. `eth_gasPrice`, and a gas estimate plus 20%. If the estimate fails, a native transfer uses
   21000; an ERC-20 transfer stops, because a failed estimate usually means the transfer would
   revert.
7. Gas caps (`TransferChecks.gasBoundsError`): the gas price must not exceed
   `Chain.maxGasPriceWei` (10 Gwei on Unichain, 500 Gwei on Sepolia) and the gas limit must not
   exceed 1,000,000. There is no override.
8. Funds check (`TransferChecks.insufficientFundsError`): amount plus fee within the native
   balance, or, for a token, fee within the native balance and amount within the token balance.
9. If the selected network changed during these steps, the result is discarded.

The result is a `TransferParams` that records the chain it was prepared on and the card address
it was prepared for. The confirmation shows the network and chain ID, the sender (From), the
recipient, the amount and the gas. Edited gas values are parsed exactly (gas price in Gwei with
at most 9 decimals, above zero; gas limit a whole number, at least 21000) and pass the same gas
caps and funds check before they replace the old ones; they cannot be edited while the transfer
is being signed. The network selector is disabled while a transfer is being prepared or signed,
`selectChain` refuses while one is in flight, and switching networks clears a prepared transfer.
After a network switch the transfer form selects the native currency and clears the amount.

**RPC reads** (`Web3Manager.readWithFallback`, rules in `RpcEndpointSelector.readWithFallback`).
`eth_getBalance`, `eth_gasPrice`, `eth_getTransactionCount`, `eth_estimateGas` and the ERC-20
`eth_call` first ask the endpoint `verifyChain` picked, then the chain's other endpoints in list
order (`RpcEndpointSelector.fallbackOrder`), each at most once and without delays. An endpoint is
used only after it reported the chain's ID; the result is cached until the next `verifyChain`,
which every balance load, prepare and execute starts with. A different chain ID is the hard
"Wrong network" error. A transport failure (connection failure, timeout, HTTP error such as 429,
unreadable reply) moves on to the next endpoint; a JSON-RPC error in a readable reply (for
example a reverted gas estimate) is the answer and is not asked elsewhere. If every endpoint
fails, the error names each one. A fallback does not change which endpoint the next read tries
first. Broadcast and the transaction lookup ask every endpoint themselves (below).

**Max** (`MainViewModel.calculateMaxTransferAmount`). For the native currency it reserves the fee
that Prepare will use: the same gas estimate (to the recipient typed so far, or to the card's own
address if none is valid yet) with the same 20% margin, and `TransferChecks.maxNativeSendable`.
If the gas price rises between Max and Prepare, Prepare can still refuse the amount.

**Sign and send** (`MainViewModel.executeTransfer`). A second tap does nothing while it runs.
Everything chain-specific comes from `TransferParams.chain`.

1. `TransferParams.isValidOn` must match the current chain, else the transfer is dropped.
2. The scanned card's address must be the prepared sender (`TransferChecks.senderChangedError`),
   else the transfer is dropped.
3. The gas caps again.
4. `verifyChain` again.
5. The pending nonce is read again; if it changed (another transaction was sent from the
   account), the transfer is dropped and must be prepared again. Another endpoint's nonce must
   agree, as in Prepare.
6. The current chain is checked again, then the unsigned legacy transaction is built:
   `RawTransaction.createEtherTransaction` for the native currency, or a call of
   `transfer(address,uint256)` on the token contract with value 0.
7. The current chain is checked again, then the signing hash is
   `keccak256(rlp(nonce, gasPrice, gasLimit, to, value, data, chainId, 0, 0))`
   (`TransactionEncoder.encode(rawTransaction, chainId)` and `Hash.sha3`).
8. `TangemManager.signTransactionHash` sends that hash to the card with the wallet's master
   public key and the derivation path. The card returns 64 bytes, `r || s`.
9. `TransactionSigner.resolveSignature` finds the recovery ID that recovers the card's derived
   public key, and repairs signatures damaged by the SDK padding bug (below). If no recovery ID
   matches, nothing is sent.
10. The current chain is checked again, then `TransactionSigner.encodeSignedTransaction` writes
    the RLP list with `v = chainId * 2 + 35 + recoveryId`, using `TransferParams.chain.chainId`.
11. `Web3Manager.sendSignedTransaction` calls `eth_sendRawTransaction` on each URL of
    `TransferParams.chain` until one accepts it. The signed transaction is only valid on its
    chain, so this step does not repeat the chain ID check. The transaction hash is computed on
    the phone. If no endpoint accepted it, every endpoint is asked for that hash
    (`eth_getTransactionByHash`). `BroadcastClassifier.classify` then decides:
    - sent: an endpoint accepted it or answered that it already has it, or the lookup found it;
    - rejected: every endpoint answered with an error, none failed to answer, and the lookup found
      nothing. Nothing was sent; the transfer stays on screen;
    - unknown: an endpoint did not answer (timeout, connection failure) and the lookup did not
      find it, or the lookup failed. The transfer is dropped, the error card shows the hash and
      the explorer link and says to check it before sending again, and the next Prepare for the
      same card and chain checks that hash first (step 5 above). This is kept in memory only.

**The SDK padding workaround.** In the Tangem SDK (3.9.2 and still at `873e4db`), `Secp256k1.normalize` (on by default via
`Config.canonizeSecp256k1Signatures`) turns a high `s` into `n - s` with `System.arraycopy` and
no left padding. When `n - s` is shorter than 32 bytes (about 1 in 256 high-S signatures), the
`s` field ends up as those bytes followed by leftovers of the original `s`, and no recovery ID
matches. `resolveSignature` first tries the signature unchanged. Only if that fails, and the
card's key itself is usable, it rebuilds the candidates that bug could have produced and accepts
one only if it recovers the card's public key. Keep it until an SDK version pads `n - s` to 32
bytes, checked in that version's source.

## The signing check

A test of the card that needs no funds and sends nothing (`core/SigningCheck.kt`; why it signs a
message and not a transaction is in [signing-design.md](signing-design.md#the-signing-check-signs-an-eip-191-message-not-a-transaction)).
It is optional and never gates a transfer. Its entry point is one row under the scanned address in
the Tangem Card section; the panel (`SigningCheckSection`) opens directly below that section,
above the balances and the transfer form, and Dismiss closes it again. After a pass the row shows
"Signing verified" (`UiState.signingCheckPassed`) for the rest of the session; a new scan resets
it, and nothing is stored.

1. `MainViewModel.startSigningCheck` builds the message: a fixed first line, the card's address
   and the current UTC time. It is shown in full before the card is tapped and cannot be edited.
2. `MainViewModel.checkCardSigning` computes the EIP-191 hash and calls
   `TangemManager.signTransactionHash` exactly as step 6 of a transfer does.
3. `TransactionSigner.resolveSignature` finds the recovery ID (and repairs the SDK padding bug),
   so the signature is known to come from the card's derived key.
4. The 65-byte signature `r || s || v` (`v = 27 + recoveryId`) is assembled, the address is
   recovered from the message and signature, and it must equal the scanned address.

There is no RPC call. The check shares `isLoading` and `error` with the transfer flow, so the
network selector and the transfer buttons are disabled while it runs, and it does not start while
anything else is loading. Failures go to the error card; on success the message and the signature
are shown with copy buttons.

## Adding a chain

1. In `core/Chain.kt`, add a `data object` (or use `Chain.Custom`) with the chain ID, names,
   native currency symbol, explorer URL, RPC URLs (primary first) and `maxGasPriceWei`, the
   highest gas price the app will sign (`Chain.Custom` defaults to 500 Gwei). Take the chain ID
   from [chainlist.org](https://chainlist.org) or the chain's own documentation. Give at least two
   RPC URLs from different providers: the pending nonce is cross-checked against a second one.
2. Add it to `ChainRegistry.allChains`.
3. Update `ChainTest` and run `./gradlew test`.

The app checks every RPC URL against the chain ID at run time, so a wrong pairing fails instead
of signing for the wrong network. Two caveats: native amounts are always converted with 18
decimals, and some labels (the fee and the Max warning) say "ETH" whatever the native currency is.

## Adding a token

1. In `core/Token.kt`, define a `Token.ERC20(symbol, name, decimals)` in `TokenRegistry` and add
   it to `allTokens`. The app does not read `decimals()` from the contract, so take the value
   from the contract on the block explorer.
2. In `core/TokenContractRegistry.kt`, add the contract address under each chain ID where the
   token exists. The symbol is the key.
3. Update `TokenTest` and `TokenContractRegistryTest`.

The token then appears in the balance list and the token selector on those chains. A wrong
address or decimals value can lose funds: take both from the issuer's documentation or a block
explorer, and test with a small amount.

## Tests

`./gradlew test` runs JVM unit tests only; nothing talks to a card or a network.

| Test                              | What it pins                                                                      |
| --------------------------------- | --------------------------------------------------------------------------------- |
| `Eip155VectorTest`                | Signing hash, recovery ID and signed bytes against the example in EIP-155         |
| `TransactionSignerTest`           | RLP encoding, `v` per chain ID, key decompression, input checks                   |
| `TransactionSignerRecoveryTest`   | Recovery ID for 33, 64 and 65-byte keys; a signed transaction decodes to the card's address; bad keys throw instead of guessing |
| `TransactionSignerResolveTest`    | The SDK padding repair, including real 31 and 30-byte `s` cases; signatures from another key still fail |
| `SigningCheckTest`                | Signing check message, EIP-191 hash and 65-byte signature against web3j; wrong message or address fails |
| `ScannedCardTest`                 | Wallet choice with the SDK's nullable public key; the "do not use this card" message for a failed card key check |
| `RpcEndpointSelectorTest`         | Endpoint order, fallback on failure, chain ID mismatch as a hard error; read fallback: transport failure moves on, JSON-RPC error does not, order and exclusion of endpoints |
| `BroadcastClassifierTest`         | Local transaction hash; sent, rejected or unknown after a broadcast, including "already known" after a timeout |
| `UncertainTransferTest`           | What Prepare does after an unknown broadcast outcome; that error is not retryable  |
| `TransferChecksTest`              | Funds check, gas limit choice, nonce change, nonce comparison of two different endpoints, gas caps, sender binding, recipient refusals and the `0X` prefix, Max for the native currency |
| `TransferGuardTest`               | No second transfer while one is in flight; the selected token is the one shown     |
| `TransferParamsTest`              | Chain binding of a prepared transfer, displayed symbol                            |
| `TokenTest`, `GasUtilsTest`       | Exact unit conversion and gas editor parsing                                      |
| `AddressUtilsTest`, `ChainTest`, `TokenContractRegistryTest`, `ErrorInfoTest`, `TransactionResultTest` | Validation, registries, error mapping, result display |

Changes to signing, NFC or the Tangem SDK also need a manual test with a card: scan, check the
address against the Tangem app, run the signing check, and send a small amount on Sepolia or
Unichain. Without funds, the signing check is the minimum.

## Logging

Timber logs only in debug builds (`TangemUnichainApp`). Debug logs contain addresses, public
keys, transaction bytes and signatures, so redact them before sharing. Release builds plant no
tree and print nothing.
