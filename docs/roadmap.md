# Roadmap

What is planned, in order. Nothing here has a date; the project is maintained in spare time.

## 1. Upgrade the Tangem SDK

**Where things stand.** The app uses Tangem SDK 3.9.2, built in 2024. It is the newest version
on JitPack, the only place the SDK can be downloaded without credentials. Tangem keeps
publishing newer builds of the SDK to GitHub Packages (`com.tangem.tangem-sdk-kotlin`, with
version names such as `releases-6.12-697`).

**What staying on 3.9.2 costs today.**

- **"Online attestation failed" on every card scan.** The two servers that 3.9.2 asks to confirm a
  card (`api.tangem-tech.com` and `verify.tangem.com`) no longer resolve in public DNS, so that
  step cannot succeed for anyone. Scanning and signing work after you choose to continue.
- **Old AndroidX.** 3.9.2 calls a kotlinx-coroutines API that was removed in 1.9.0, so coroutines
  is pinned to 1.8.1. That in turn holds Compose at 1.9, Lifecycle at 2.9 and Activity at 1.11.
- **A signature padding bug** in the SDK that the app repairs itself
  ([signing-design.md](signing-design.md)).

**Plan.**

1. Pick a `releases-*` build, not a `develop-*` one.
2. Read the SDK source between 3.9.2 and that build for the calls the app makes (`scanCard`,
   `sign`, `Config`, derivation paths, the returned signature format) and write down the evidence,
   as the signing-path rule in [AGENTS.md](../AGENTS.md) requires. The signing code was reworked
   upstream after 3.9.2.
3. Check from the new SDK's bytecode whether the coroutines pin can go, and where online
   attestation now points.
4. Build, then run the [device test checklist](device-test-checklist.md) with a real card,
   including the card signing check and, with test ETH, a Sepolia transfer.
5. Remove what the new SDK makes unnecessary: the coroutines pin, the Dependabot ignore rules
   that follow from it, and the padding repair if upstream fixed it.

**Open question.** GitHub Packages needs a GitHub token even for public packages. CI has one, but
anyone building from source would need a personal token with `read:packages`. Whether to accept
that, or to find another way to obtain the SDK, is undecided.

## 2. A funded end-to-end test of the current build

The build after the 2.0.0 changes has been tested on a phone with a card up to the card signing
check, which exercises the NFC session and the signature handling but sends nothing. A Sepolia
transfer (prepare, sign, broadcast) with test ETH has not been run on it yet.

## Not planned

- EIP-1559 fees. Legacy transactions with EIP-155 work on the supported chains, and a second
  transaction format would be a second signing path to maintain.
- Signing arbitrary messages. See [signing-design.md](signing-design.md) for why the signing check
  uses a fixed message.
