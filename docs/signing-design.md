# Signing design: why the code looks the way it does

The signing code in `core/TangemManager.kt`, `core/TransactionSigner.kt`,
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
path, and computes the address from it.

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

Tangem SDK 3.9.2 normalises high-S signatures with a copy that does not left-pad `n - s`. In about
1 in 256 high-S signatures, `s` is then corrupted and no recovery ID matches (9e11d89).
`TransactionSigner.resolveSignature` uses the signature as returned whenever it works, and only
otherwise tries the candidates that bug could have produced. A candidate is accepted only if it
recovers the card's public key, which proves it is the signature the card made.
`TransactionSignerResolveTest` covers real 31 and 30-byte cases and checks that signatures from
another key still fail. Remove this only after a Tangem SDK upgrade that pads correctly.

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

`TangemManager` sets `Config.attestationMode = AttestationTask.Mode.Offline`. Evidence is from
Tangem SDK 3.9.2 (`core-3.9.2.jar`, built 2024-10-28 from the tree of upstream commit `9188afc`
in today's rewritten history; the bytecode was compared with the source):

- `scanCard` runs `ScanTask`, which runs `AttestationTask` as its last step. `sign` runs
  `SignCommand` only; no mode changes signing.
- In every mode the card signs a random 16-byte challenge plus its own salt with its card key
  (`AttestCardKeyCommand`), and the SDK checks it against the card public key the same card
  reported. Nothing is checked against a Tangem manufacturer or issuer key on the phone.
- Normal mode (the default) then posts the card ID and card public key to
  `https://verify.tangem.com/card/verify-and-get-info`, hard-coded in
  `TangemApi.Companion.BaseUrl` and not configurable. That host no longer resolves, so every scan
  ended in "Online attestation failed", whatever the card. A result is cached in the SDK's
  `TrustedCardsRepo` only after the server says yes, so nothing was cached and the dialog came
  back each time.
- Offline mode skips the server and the dialog. The `Card` returned, its wallets and derived keys
  are the same; the NFC session is no longer paused while waiting for the network.

What is lost: the server lookup was the only check that the card key belongs to a card Tangem
made. It is lost in Normal mode too while the host is gone, and the dialog then appeared for
genuine and fake cards alike.

A failed challenge is still refused, by the app: in 3.9.2 Offline mode the SDK returns such a
card (`cardKeyAttestation = Failed`) instead of stopping, as Normal mode did with
`CardVerificationFailed`. `scanCard` therefore passes the status to `CardAttestationCheck`, which
rejects `Failed` and accepts every other status (`CardAttestationCheckTest`). A development card
(firmware type `Sdk`) is no longer flagged: Normal mode showed a "development card" dialog, Offline
mode does not, and the app does not add one.

Later SDK sources (`master`, 3.9.3, unreleased) take the server from `Config.tangemApiBaseUrl`
(the Tangem app uses `https://api.tangem.org/` with its own API key) and verify an
issuer-and-manufacturer certificate chain for the card key; a failed challenge stops the scan in
every mode, so `CardAttestationCheck` can go then. Revisit this setting on a Tangem SDK upgrade.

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
