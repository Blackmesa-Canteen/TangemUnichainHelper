# Tangem Unichain Helper

[![CI](https://img.shields.io/github/actions/workflow/status/Blackmesa-Canteen/TangemUnichainHelper/ci.yml?branch=main&label=CI)](https://github.com/Blackmesa-Canteen/TangemUnichainHelper/actions/workflows/ci.yml)
[![CodeQL](https://img.shields.io/github/actions/workflow/status/Blackmesa-Canteen/TangemUnichainHelper/codeql.yml?branch=main&label=CodeQL)](https://github.com/Blackmesa-Canteen/TangemUnichainHelper/actions/workflows/codeql.yml)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/Blackmesa-Canteen/TangemUnichainHelper/badge)](https://scorecard.dev/viewer/?uri=github.com/Blackmesa-Canteen/TangemUnichainHelper)
[![Licence: MIT](https://img.shields.io/badge/licence-MIT-blue)](LICENSE)
[![Android 8.0+ (API 26)](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/oreo)
[![Kotlin 2.4](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](gradle/libs.versions.toml)

An Android app that lets a Tangem NFC card sign ETH and ERC-20 transfers on EVM chains that the
official Tangem app does not support. It ships with Unichain (default) and the Sepolia testnet.
It is for people whose funds were sent to their Tangem address on such a chain and are stuck
there.

Not affiliated with Tangem or Uniswap Labs.

> **Known limitation:** the app cannot confirm that a card was made by Tangem. It checks only that
> the card holds the key it reports. The Tangem SDK's online check needs a Tangem server, and the
> app is not set up to use one ([details](docs/signing-design.md#card-attestation-is-offline)). Check a
> second-hand or already set-up card in the official Tangem app first.

<p align="center">
  <img src="assets/app-screenshot.jpg" alt="The app on Unichain: card address, ETH, USDC and USDT balances, and the transfer form" width="300">
</p>

## Download and verify

Download the APK from the [latest release](https://github.com/Blackmesa-Canteen/TangemUnichainHelper/releases/latest).
Before installing, check it on a computer:

```sh
sha256sum -c SHA256SUMS.txt --ignore-missing
gh attestation verify tangem-unichain-helper-v2.0.0.apk --repo Blackmesa-Canteen/TangemUnichainHelper
apksigner verify --print-certs tangem-unichain-helper-v2.0.0.apk
```

The certificate SHA-256 must be
`ee5d89fcb8b68f7c6f525df2ecad2ad97e3fae40dff71bee49f8b17ebb4a91bf`. Details, and what each check
proves: [docs/verifying-releases.md](docs/verifying-releases.md).

2.0.0 changes the package name to `io.github.blackmesacanteen.tangemunichainhelper`, so it installs
as a new app next to 1.x. Uninstall the old one; the app stores no data.

## Requirements

- An Android 8.0 or newer phone with NFC.
- A Tangem card with a secp256k1 (Ethereum) wallet.
- Some of the chain's native currency (ETH) at the card's address to pay for gas (not needed
  for the signing check).

## Usage

1. Pick the network at the top (Unichain by default).
2. Tap **Scan Card** and hold the card to the phone. Check that the address shown is the one the
   Tangem app shows for Ethereum.
   If the sheet stays on scanning, lift the card and hold it to the phone again, without moving it.
3. Enter the recipient, the amount and the token. **Max** leaves enough native currency for gas.
4. Tap **Prepare Transfer**. Check the network, sender (From), recipient, amount and fee on the
   confirmation; **Edit Gas** changes the gas price or limit, up to a fixed cap per network.
5. Tap **Sign & Send** and hold the card to the phone again. The app shows the transaction hash
   and an explorer link. If the app cannot tell whether the transaction was sent, it says so and
   shows the hash: check it on the explorer before sending again.

Send a small amount first. Transactions cannot be reversed.

To check that the card signs with this app, without funds or a network connection (optional,
and it does not gate transfers): after the scan, tap **Check card signing** under the address in
the Tangem Card section, read the test message, tap **Sign with Card** and hold the card to the
phone. The card signs that fixed message, which is not a transaction; the app verifies the
signature and sends nothing. The message and signature can be copied and checked with any
"verify signed message" tool.

## Supported chains and tokens

| Chain    | Chain ID | Tokens                                                                                            |
| -------- | -------- | ------------------------------------------------------------------------------------------------- |
| Unichain | 130      | ETH; USDC `0x078D782b760474a361dDA0AF3839290b0EF57AD6`; USDT (USDT0) `0x9151434b16b9763660705744891fa906f660ecc5` |
| Sepolia  | 11155111 | ETH (testnet)                                                                                      |

Adding a chain or a token is a code change: [docs/development.md](docs/development.md).

## How it works

The app builds a legacy (type 0) transaction with EIP-155 replay protection, hashes it with the
chain ID, and sends the 32-byte hash to the card. The card signs it with the key at
`m/44'/60'/0'/0/0` and returns `r` and `s` only. The app finds the recovery ID by checking which
one recovers the card's public key, encodes the signed transaction with
`v = chainId * 2 + 35 + recoveryId`, and broadcasts it to the chain's RPC. Before signing it
checks the RPC's `eth_chainId`, the recipient, the amount's precision, the nonce (against a second
endpoint when one answers), the gas caps and the balance. Why each step
is the way it is: [docs/signing-design.md](docs/signing-design.md).

## Security

- The private key stays on the card. The app sees public keys and signatures only.
- The card has no screen and signs whatever hash the app gives it. The app decides what is
  signed, so the app is what you trust: install only a verified release, on a phone you trust.
- A signed transaction is valid only on the chain it was made for (EIP-155), and the app refuses
  to continue if the RPC reports another chain ID.
- The app stores nothing, has no analytics, and logs only in debug builds.

Threat model and how to report a vulnerability: [SECURITY.md](SECURITY.md). An AI-written
self-review of v1.1.0 (not an independent audit) is kept in
[docs/security-self-review-2025-12.md](docs/security-self-review-2025-12.md).

## Limitations

- Only the first secp256k1 wallet on the card, and only the `m/44'/60'/0'/0/0` address.
- Legacy gas pricing (`gasPrice` from `eth_gasPrice`); no EIP-1559 fees.
- Chains, RPC endpoints and token contracts are built in; there is no custom network setting.
- Not tested on every Tangem card generation.

## Disclaimer

Provided as is, without warranty (see [LICENSE](LICENSE)). You are responsible for checking the
recipient, the network and the amount. The authors are not responsible for lost funds.

## Development and AI assistance

Written with AI coding assistants (Anthropic's Claude models) under the maintainer's direction;
the maintainer reviews every change and is responsible for the code. Build instructions and the
architecture: [docs/development.md](docs/development.md). Release history:
[CHANGELOG.md](CHANGELOG.md).

## Contributing, licence, donations

Contributions: [CONTRIBUTING.md](CONTRIBUTING.md), [AGENTS.md](AGENTS.md). Licence:
[MIT](LICENSE). If the app helped you, donations go to `openjdk.eth`.
