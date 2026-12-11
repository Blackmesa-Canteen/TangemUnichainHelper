# Signing design: why the code looks the way it does

The signing code in `core/TangemManager.kt`, `core/ScannedCard.kt`, `core/TransactionSigner.kt`,
`core/Web3Manager.kt` (`getTransactionHashForTangemSigning`) and the sign-and-send step of
`ui/MainViewModel.kt` has parts that look like they could be replaced by a library call or
removed. Each one is there because the simpler version was tried and failed. The commits are
listed so the evidence can be read. Do not "simplify" any of these without new evidence from the
Tangem SDK or web3j source and a test that covers the case (see
[CONTRIBUTING.md](../CONTRIBUTING.md#the-signing-path)).

The flow itself is described in [development.md](development.md#what-happens-during-a-transfer).

## The card returns 64 bytes, without `v`

The card signs a 32-byte hash and returns `r || s`, 64 bytes. The first version (c7ec290)
expected at least 65 bytes, with a recovery byte at index 64. Since 9202f8c ("make app can
sign") the code requires exactly 64 bytes and computes `v` itself.

## The recovery ID is searched, never guessed

Without `v`, the app has to find which of the two recovery IDs belongs to the card's key. It
recovers the public key for ID 0 and ID 1 (web3j `Sign.signedMessageHashToKey` with `v` 27 and
28) and keeps the one that equals the card's derived public key (9202f8c, 4e90d83).

The early code returned 0 whenever it could not decide. A wrong recovery ID still produces a
well-formed transaction, but one from a different sender address, so the node rejects it or it
comes from an account that holds nothing. `findRecoveryId` now throws when neither ID matches;
e0d3e45 removed the last `return 0` branches (a key that cannot be decompressed, a key of
unexpected size). `TransactionSignerRecoveryTest` checks this.

## Compressed public keys are decompressed first

The card reports 33-byte compressed public keys. Recovery yields a 64-byte uncompressed key, so a
byte comparison with the compressed key never matches. The first recovery code skipped 33-byte
keys and fell back to ID 0. Since 4e90d83 the key is decompressed with Bouncy Castle
(`decodePoint` on secp256k1) before the comparison; 64-byte and 65-byte (`0x04`-prefixed) keys
are accepted as well. The address is computed the same way in `TangemManager`.

## The address comes from the derived key at `m/44'/60'/0'/0/0`

The wallet's master public key does not give the address the Tangem app shows for Ethereum. That
address belongs to the key derived at `m/44'/60'/0'/0/0`, and the SDK only returns derived keys
for paths requested in `Config.defaultDerivationPaths` (79776be). Until b048dc3 the app used a
hard-coded address; since then it takes the first secp256k1 wallet, reads the derived key at that
path, and computes the address from it. Since the SDK upgrade to 873e4db a wallet's public key can
be null, so it takes the first secp256k1 wallet that has one (`ScannedCard.selectEthereumWallet`,
see [below](#tangem-sdk-upgrade-from-392-to-873e4db)).

Signing has a matching split (12f6a55): `tangemSdk.sign` gets the wallet's **master** public key
(which identifies the wallet on the card) plus the derivation path, and the recovery ID is checked
against the **derived** public key. Before 12f6a55 one key was used for both. Every release since
has used this pairing; changing it is a change to the signing path.

## EIP-155: the chain ID is in the hash and in `v`

The hash and `v` must follow the same rule: a hash without the chain ID goes with
`v = 27 + recoveryId`, a hash with it goes with `v = chainId * 2 + 35 + recoveryId`. Mixing them
makes nodes recover a different sender ("invalid sender"). The first versions did mix them: a
legacy hash without the chain ID, with an EIP-155 `v` (9202f8c, 4e90d83). 9d7bafb made both
legacy (`v` 27 or 28). The Unichain RPC then rejected those transactions with "only
replay-protected (EIP-155) transactions allowed", and 73003d2 moved both to EIP-155.

Now the signing hash is `keccak256(rlp(nonce, gasPrice, gasLimit, to, value, data, chainId, 0, 0))`
(`TransactionEncoder.encode(rawTransaction, chainId)`), and the signed transaction carries
`v = chainId * 2 + 35 + recoveryId`, both with the chain ID of the selected network. The chain ID
makes the signature valid on that chain only.
`Eip155VectorTest` checks the hash, the recovery ID and the signed bytes against the example
published in EIP-155.

The transaction type stays legacy (type 0) with `gasPrice`. EIP-1559 would need a typed envelope,
a different signing hash and `v` as a parity bit; that is a new signing path, not a parameter.

## `v` is a BigInteger and the RLP is written by hand

For Unichain, `v` is 295 or 296; for Sepolia it is above 22 million. Neither fits in a byte, and
`.toByte()` wraps silently (295 becomes 39). 9202f8c passed `Sign.SignatureData(v.toByte(), r, s)`
to web3j's encoder. Since 4e90d83 ("make transaction can send"),
`TransactionSigner.encodeSignedTransaction` builds the RLP list itself: nonce, gas price, gas
limit, to, value, data, then `v`, `r` and `s` as `BigInteger`s. `TransactionSignerTest` and
`Eip155VectorTest` pin the output byte for byte; any replacement must pass both unchanged.

## The `data` field is hex, and must be converted to bytes

`RawTransaction.getData()` is a hex string. web3j's `RlpString.create(String)` encodes the
characters of the string (`value.getBytes()`), not the bytes the hex stands for, so the hand-written
RLP put ASCII text into the data field. Native transfers have empty data and were not affected;
ERC-20 transfers, whose data is the `transfer(address,uint256)` call, were. Since eddecbc the data
goes through `Numeric.hexStringToByteArray` first.

## Signatures damaged by the Tangem SDK are repaired, carefully

The Tangem SDK normalises high-S signatures with a copy that does not left-pad `n - s`. In about
1 in 256 high-S signatures, `s` is then corrupted and no recovery ID matches (9e11d89).
`TransactionSigner.resolveSignature` uses the signature as returned whenever it works, and only
otherwise tries the candidates that bug could have produced. A candidate is accepted only if it
recovers the card's public key, which proves it is the signature the card made.
`TransactionSignerResolveTest` covers real 31 and 30-byte cases and checks that signatures from
another key still fail.

The bug is still there in the SDK the app now uses. `SignCommand.processSignatures` calls
`CryptoUtils.normalize` for secp256k1 wallets while `Config.canonizeSecp256k1Signatures` is true,
the default (`tangem-sdk-core/src/main/java/com/tangem/operations/sign/SignCommand.kt:233-241`
and `common/core/Config.kt:63` @ 873e4db). `crypto/Secp256k1.kt:179-183` @ 873e4db is the same
code as `:112-116` @ 9188afc (3.9.2): `System.arraycopy(baS, 0, signature, 32, baS.size)` with
`baS = (n - s).toByteArray()`. Upstream last changed `normalize` in 2023. The same file gained a
padding helper, `toFixedByteArray` (`:198-208`), but only `tweakAdd` (`:135`) uses it. Remove the
repair only after an SDK version whose `normalize` pads to 32 bytes, checked in its source.

## The signing check signs an EIP-191 message, not a transaction

The signing check (`core/SigningCheck.kt`, `MainViewModel.checkCardSigning`) exercises the card
path without funds: the NFC session, the SDK dialog, the 64-byte signature, the recovery ID search
and the SDK padding repair. It calls `TangemManager.signTransactionHash` with the same card ID,
master public key and derivation path as a transfer, and `TransactionSigner.resolveSignature`
unchanged; it then recovers the address from the message and signature and compares it with the
scanned address.

It does not sign an unsent transaction instead. A signed transaction is valid until its nonce is
used, even if the app never broadcasts it: anyone who later gets the bytes (a log, the clipboard,
a screenshot) could broadcast it once the account holds funds.

The card signs `keccak256("\x19Ethereum Signed Message:\n" + byte length + message)` (EIP-191
version `0x45`, what `personal_sign` uses). That pre-image starts with `0x19 0x45`. A legacy
transaction's signing pre-image is an RLP list and starts with a byte of `0xc0` or above; a typed
(EIP-2718) transaction's is a type byte below `0x80` followed by an RLP list, so its second byte is
`0xc0` or above. The signed hash therefore cannot be the hash of any transaction.

The message is built by the app: a fixed first line saying it is a signing test that authorises
nothing, the card's address and the UTC time. Free-text signing is deliberately not offered: a
`personal_sign` signature over arbitrary text can log in to or authorise things on other services.
The hash has no chain ID, so the 65-byte result uses `v = 27 + recoveryId`, the `personal_sign`
convention. `SigningCheckTest` checks the hash and the signature against web3j's own EIP-191 code
(`Sign.getEthereumMessageHash`, `Sign.signPrefixedMessage`).

## Card attestation is offline

`TangemManager` sets `Config.attestationMode = AttestationTask.Mode.Offline`. Evidence is from the
Tangem SDK source at upstream commit `873e4db` (the build the app uses, see
[below](#tangem-sdk-upgrade-from-392-to-873e4db)); paths are relative to
`tangem-sdk-core/src/main/java/com/tangem/`:

- `scanCard` runs `ScanTask`, which runs `AttestationTask` as its last step
  (`operations/ScanTask.kt:108-124`). `sign` runs `SignCommand` only; no mode changes signing.
- In every mode the card first signs a random 16-byte challenge plus its own salt with its card
  key, and the SDK checks the signature against the card public key the same card reported
  (`operations/attestation/AttestCardKeyCommand.kt:74-95`). If the check fails, the command
  returns `CardVerificationFailed` (`:88`) and `AttestationTask` ends the scan with that error,
  whatever the mode (`operations/attestation/AttestationTask.kt:59-67`).
- Offline mode then completes (`AttestationTask.kt:72-78`). Nothing is checked against a Tangem
  issuer or manufacturer key.
- Normal and Full mode ask a server (`AttestationTask.kt:166-224`). The server is
  `Config.tangemApiBaseUrl`, which is empty by default (`common/core/Config.kt:91`). The request is
  `GET <base URL>card` with the card ID and card public key as headers
  (`operations/attestation/api/TangemApiService.kt:26-45`, `api/TangemTechApi.kt:12-18`). The SDK
  adds no API key; an app can add headers with `TangemApiServiceSettings.addInterceptors`. The
  server answers with an issuer signature of the card key and a manufacturer signature of the
  issuer key, and the SDK verifies both on the phone against a manufacturer key built into the SDK
  (`operations/attestation/verification/OnlineAttestationVerifier.kt:23-54`,
  `ManufacturerPublicKey.kt:11-27`). Only these modes check that Tangem made the card.
- With an empty base URL, Normal mode gets an error that is not a verification failure
  (`TangemApiService.kt:30-32`), keeps the status "verified offline" and shows the SDK's "attested
  offline" dialog on every scan (`AttestationTask.kt:249-259`). An HTTP 403 or 404 from the server
  counts as a failed verification and ends the scan with `CardVerificationFailed`
  (`operations/attestation/service/CommonOnlineAttestationService.kt:46-53`, `:77`).
- Observed on 2026-12-11: `GET https://api.tangem.org/card` without any headers answered HTTP 403
  with `{"message":"Forbidden resource"}`. The SDK's demo app uses that base URL
  (`tangem-sdk-android-demo/src/main/java/com/tangem/demo/DependencyContainer.kt:45`), and the
  roadmap recorded earlier that the official Tangem app sends its own API key with it (not
  re-checked). This was a single request without card data, so it does not show what the server
  does for a real card; it does mean Normal mode with that URL and no key has not been shown to
  work, and could refuse every card.

What is lost: nothing on the phone checks that the card key belongs to a card Tangem made. A
development card (firmware type `Sdk`) is not flagged either: the SDK's development-card dialog is
only on the online path (`AttestationTask.kt:183-194`), and the app adds none.

A card that fails the challenge is refused by the SDK itself: the scan ends with
`CardVerificationFailed`, whose `customMessage` is only its code, "40011"
(`common/core/TangemError.kt:29`, `:125`). `ScannedCard.scanFailureMessage` turns it into "This
card could not prove that it holds its own card key. Do not use it.", which the error card shows
as "Card Rejected", not retryable (`ScannedCardTest`, `ErrorInfoTest`).

Before the upgrade this was the app's job. In 3.9.2 Offline mode the SDK returned such a card with
`cardKeyAttestation = Failed` instead of stopping (`AttestationTask.kt:71-77` and `:88` @
9188afc), so the app had its own check, `CardAttestationCheck`. With the new SDK a returned `Card`
has passed the challenge, so that check could never trigger and was removed. In 3.9.2 Normal mode
the server was hard-coded to `https://verify.tangem.com/`, which no longer resolves; that is why
the app switched to Offline mode in 2.0.0.

## Tangem SDK upgrade from 3.9.2 to 873e4db

The app now uses the JitPack build of `com.github.Tangem.tangem-sdk-android` (`android` and
`core`) at upstream commit `873e4db28895b302f8671e0b47e4816349c5b29b`, tree `c157b34c`; the
checksums are in [dependency-verification.md](dependency-verification.md). Upstream's public
repository looks like a mirror whose history is rewritten on export: every commit is titled
"Updated on 2026-12-05", there are no tags, and the 3.9.2 tag commit `160904e` no longer exists. 3.9.2 was
compared as commit `9188afc` (tree `38edecd2`), the commit that set `VERSION` to 3.9.2. If
`873e4db` disappears from the mirror, the tree hash identifies the source. Paths below are
relative to `tangem-sdk-core/src/main/java/com/tangem/` unless they start with
`tangem-sdk-android/`.

What was compared, for every SDK call the app makes:

- **`sign` is unchanged where the app uses it.** `TangemSdk.sign(hashes, walletPublicKey, cardId,
  derivationPath, initialMessage, callback)` has the same parameters (`TangemSdk.kt:200` @ 9188afc,
  `:237-252` @ 873e4db). A new overload, `sign(dataToSign: List<SignData>, ...)` (`:276`), is not
  used; the app's call names `hashes`, so it is not ambiguous. `SignResponse.signatures` is still
  `List<ByteArray>` (`operations/sign/SignCommand.kt:35-57`). Each signature is the card's
  `WalletSignature` blob split evenly per hash (`:243-254`): 64 bytes `r || s` for secp256k1, no
  recovery ID, then normalised with the unchanged padding bug (see above). The command still finds
  the wallet by its master public key, sends that wallet's index and the derivation path to the
  card (`:177`, `:188`, `:204`). For cards
  with firmware 8.59 or later the request no longer carries the card ID, and access code and
  passcode are sent only when needed (`:184-206`); this was not verified with a real card.
- **`scanCard`, `Config` and the types the app reads.** `TangemSdk.init(activity:
  ComponentActivity, config: Config = Config())` is unchanged
  (`tangem-sdk-android/src/main/java/com/tangem/sdk/extensions/TangemSdk.kt:26`). The `Config`
  fields the app sets, `attestationMode` and `defaultDerivationPaths`, are unchanged
  (`common/core/Config.kt:56`, `:70`); the new fields all have defaults. `scanCard` has the same
  parameters (`TangemSdk.kt:134`). `DerivationPath`, `EllipticCurve` and `Attestation` are
  byte-identical. `CompletionResult` and `TangemSdkError.UserCancelled` are unchanged. Keys are
  still derived by the card; a failed derivation of some paths now returns the keys that worked
  instead of an error (`operations/derivation/DeriveMultipleWalletPublicKeysTask.kt`), and the app
  already refuses a card without the key at `m/44'/60'/0'/0/0`.
- **The wallet's public key can be null.** `CardWallet.publicKey` changed from `ByteArray`
  (`common/card/CardWallet.kt:17` @ 9188afc) to `ByteArray?` (`:18` @ 873e4db); the card may omit
  it (`common/deserialization/WalletDeserializer.kt:59`), and `ScanTask` derives nothing for such a
  wallet (`operations/ScanTask.kt:89`). The app passed that key to web3j's `Numeric.toHexString`, a
  Java method, so Kotlin would have accepted a null there without a compile error. The wallet is
  now chosen by `ScannedCard.selectEthereumWallet`: the first secp256k1 wallet whose public key is
  present, else a clear error. Signing still uses that wallet's master public key with the
  derivation path, and the recovery ID is still checked against the derived key (`ScannedCardTest`).
- **Wallets that need a backup.** For a card with firmware 8.59 or later that requires a backup
  and has none, `Card.assertWalletsAccess()` returns `WalletUnavailableBackupRequired`
  (`common/card/Card.kt:148-160`) and `ScanTask` derives no keys (`operations/ScanTask.kt:73-76`).
  The app refuses such a card with "Card Backup Required" and says that the rule is the card's,
  not the app's, which stores nothing. Not verified with a real card.
- **Attestation:** see [Card attestation is offline](#card-attestation-is-offline).
- **Material Components must stay below 1.13.0.** The SDK's NFC sheet has an access code field
  whose constructor reads `com.google.android.material.R.attr.editTextStyle`
  (`tangem-sdk-android/src/main/java/com/tangem/sdk/ui/common/NoAutofillTextInputEditText.kt:26`).
  That attribute belongs to AppCompat; Material's `R.txt` listed it up to 1.12.0 and not from
  1.13.0 on. With Material 1.14.0 the first scan on a phone failed with `InflateException` caused
  by `NoSuchFieldError` (seen on 2026-12-11, Pixel 10a). The build and the unit tests do not catch
  this, apart from `TangemSdkResourcesTest`, which looks the field up by reflection.
- **Coroutines.** 3.9.2 called `asFlow(BroadcastChannel)` in `CardSession` (`common/nfc/CardReader.kt:18`
  and `common/core/CardSession.kt:184,204,218` @ 9188afc), which is why the app held
  kotlinx-coroutines at 1.8.1. At 873e4db the reader's tag is a `Flow`
  (`common/nfc/CardReader.kt:18`, `tangem-sdk-android/src/main/java/com/tangem/sdk/nfc/NfcReader.kt:45`),
  no `BroadcastChannel` or `ConflatedBroadcastChannel` is left in either module, and the SDK
  itself is built with coroutines 1.10.2 (`gradle/libs.versions.toml:26` at the repository root).
  This was read in the source. The pinned JitPack artifacts agree: no class in `core` (SHA-256
  `5f32e9fd...`) or in the `classes.jar` of `android` (`a30e36bc...`) contains the string
  `BroadcastChannel` (checked on 2026-12-11).

Everything above was read in the SDK source. None of it has been verified with a real card.

## Checks before signing

Later fixes added checks around the signing step, each for a failure that could sign or send the
wrong thing:

- 6e7218f: amounts with more decimals than the token are refused instead of truncated.
- 6b9c4d5: `eth_chainId` is checked before balances are loaded and before preparing and signing;
  a mismatch is a hard error, an unreachable endpoint falls through to the next one.
- b699f80, 2a1e344: a prepared transfer is bound to its chain; the network selector is disabled
  while preparing or signing.
- 91f1dd1: the pending nonce is read again right before signing.
- 539bd91, 3ef9cfb: a failed ERC-20 gas estimate stops preparation; edited gas values pass the
  funds check.

A review of the transfer path on 2026-12-11 (not committed yet; not tested with a card) added
these. The hash, the signature and the encoding of a normal transfer are unchanged:
`Eip155VectorTest` and `TransactionSignerTest` pass without changes.

- **Broadcast with an unknown outcome** (`BroadcastClassifier`, `UncertainTransfers`). Before, an
  endpoint that took the transaction and then timed out, followed by one that answered "already
  known", was reported as a failed send with "try again". The transaction was pending, so
  preparing again (next nonce) paid twice. Now the hash is computed on the phone (`keccak256` of
  the signed bytes) and is the one shown, whatever a node returns. "Already known" counts as sent.
  If no endpoint accepted it, the endpoints are asked for that hash. A transfer that may have been
  sent is dropped, the error says so and is not retryable, and the next Prepare for that card and
  chain looks the hash up first. Evidence: web3j 5.0.2 `EthSendTransaction` returns the node's
  answer as is, and the old loop in `Web3Manager.sendSignedTransaction` went on to the next URL on
  any exception, including a read timeout after the request was sent.
- **Gas caps** (`TransferChecks.gasBoundsError`, `Chain.maxGasPriceWei`). Before, gas price and
  limit, from the RPC or the gas editor, were limited only by the funds check, which uses
  balances from the same RPC. A hostile RPC or a typo (2000 Gwei for 0.002) could spend the
  balance as fee. Now a gas price above the chain's cap (Unichain 10 Gwei, Sepolia 500 Gwei) or a
  gas limit above 1,000,000 is refused at prepare, on edit and again before signing.
- **One transfer at a time, bound to its chain** (`TransferGuard`). `executeTransfer` had no
  re-entrancy check; only `enabled = !isLoading` in the UI stopped a second run or a network
  switch. A second run that failed early reset `isLoading` while the first was waiting for the
  card. The chain ID for the hash (`Web3Manager`'s current chain), for `v` and for the broadcast
  URLs was read from mutable state at different times. Now a synchronous guard stops a second
  prepare or sign, `selectChain`, `scanCard`, `cancelTransfer` and gas edits refuse while it is
  held, the current chain is compared with `TransferParams.chain` before the transaction is built,
  before it is hashed, before it is encoded and before it is broadcast, and `v` and the broadcast
  URLs come from `TransferParams.chain`.
- **Bound to its sender** (`TransferChecks.senderChangedError`). Before, scanning another card
  kept the prepared transfer, and Sign & Send signed it with the new card, which was checked only
  by its nonce. Now a scan clears a prepared transfer, `TransferParams.fromAddress` must equal the
  scanned address, and the confirmation shows From.
- **Recipient** (`TransferChecks.validateRecipient`). The zero address and every token contract in
  `TokenContractRegistry` (on any chain) are refused. The recipient is kept in EIP-55 form with a
  lowercase `0x`: web3j 5.0.2 `Numeric.containsHexPrefix` only recognises a lowercase `x`, so an
  input starting with `0X` was hex-decoded as 21 bytes (`0xff` followed by the address) and
  signed as an invalid `to`.
- **Nonce from two endpoints** (`TransferChecks.compareNonces`, `nonceDisagreementError`). One
  endpoint that reports a too-high pending nonce gets a transaction signed that waits until the
  account reaches that nonce and then executes. Now, at prepare and before signing, another
  endpoint than the one that answered, which passes the `eth_chainId` check, must report the same
  pending nonce. Since reads fall back to other endpoints, the first nonce can come from any of
  them; the second read leaves that endpoint out (`RpcEndpointSelector.fallbackOrder` with
  `excludeUrl`), and a second value from the same endpoint counts as no second value, never as
  agreement. If no other endpoint answers, the first value is used. Two endpoints that lie
  together, or a chain with one URL, are not covered.
- **Max** (`TransferChecks.maxNativeSendable`). Max reserved `21000 * gasPrice`, while Prepare
  used the estimate plus 20% (25,200 for a plain transfer), so Max followed by Prepare failed the
  funds check whenever the difference exceeded the rounding to 8 decimals. Both now use the same
  estimate and margin. Not a signing risk; listed because it is a funds check.
- **No signed transaction in debug logs from `Web3Manager`.** `sendSignedTransaction` printed the
  raw signed transaction before each attempt; a signed transaction that was never broadcast is
  valid until its nonce is used. It now prints only the hash.
