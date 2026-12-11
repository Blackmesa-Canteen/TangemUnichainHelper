# Roadmap

What is planned, in order. Nothing here has a date; the project is maintained in spare time.

## 1. Finish the Tangem SDK upgrade

**Where things stand.** The app moved from Tangem SDK 3.9.2 (2024) to the JitPack build of
upstream commit `873e4db` (2026-12-05). The SDK source was read
for every call the app makes; the evidence is in
[signing-design.md](signing-design.md#tangem-sdk-upgrade-from-392-to-873e4db). It has not been
verified with a real card.

What the upgrade changes:

- **Coroutines.** The new SDK no longer uses `BroadcastChannel` and is itself built with
  kotlinx-coroutines 1.10.2, so the app's pin to 1.8.1 is gone.
- **Card key check.** A card that fails the card key challenge now ends the scan inside the SDK in
  every attestation mode, so the app's own `CardAttestationCheck` was removed. The app still runs
  offline attestation.
- **Wallet public keys can be missing.** The app now picks the first secp256k1 wallet that has a
  public key, and says so clearly when none has.

What the upgrade does not change:

- **No check that Tangem made the card.** The new SDK verifies the issuer and manufacturer
  signatures of the card key only in its online modes, and only with a server URL set in
  `Config.tangemApiBaseUrl`, which is empty by default. The app sets none. A request to
  `https://api.tangem.org/card` without headers answered HTTP 403 on 2026-12-11; whether that
  server serves third-party apps at all is unknown
  ([signing-design.md](signing-design.md#card-attestation-is-offline)). Earlier text here said the
  new SDK also verified those signatures offline; that was wrong.
- **The signature padding bug is still in the SDK** (`Secp256k1.normalize` at `873e4db`), so the
  app keeps its repair ([signing-design.md](signing-design.md#signatures-damaged-by-the-tangem-sdk-are-repaired-carefully)).

**Next step.** Run the [device test checklist](device-test-checklist.md) with a real card,
including the steps marked for this upgrade, the card signing check and, with test ETH, a Sepolia
transfer. Only the maintainer can do this.

## After that

- **AndroidX and Compose updates.** The Compose BOM, Lifecycle, Activity and Core were held back
  only because of the coroutines pin. The Dependabot ignore rules for them are gone, so Dependabot
  proposes them again and merges patch and minor updates once the required checks pass
  ([AGENTS.md](../AGENTS.md), section 5). They were not raised together with the SDK, so that the
  device test of the SDK upgrade covers one change.
- **The upstream padding bug.** It is still open in the Tangem SDK. If an SDK version pads
  correctly, the repair in `TransactionSigner.resolveSignature` can go, after reading that
  version's source.

## Not planned

- EIP-1559 fees. Legacy transactions with EIP-155 work on the supported chains, and a second
  transaction format would be a second signing path to maintain.
- Signing arbitrary messages. See [signing-design.md](signing-design.md) for why the signing check
  uses a fixed message.
