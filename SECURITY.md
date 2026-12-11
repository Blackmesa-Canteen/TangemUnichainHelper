# Security policy

## Reporting a vulnerability

Report vulnerabilities privately through GitHub's private vulnerability reporting: open the
repository's **Security** tab and choose **Report a vulnerability**
(https://github.com/Blackmesa-Canteen/TangemUnichainHelper/security/advisories/new). This is the
only reporting channel.

Do not open a public issue, pull request or discussion for a suspected vulnerability.

Include what you found, how to reproduce it, the affected version or commit, and the impact you
expect. Never include a seed phrase, private key, card access code, or keystore details. Wallet
addresses and transaction hashes are public, but you may redact them.

This app is maintained by one person in their spare time. Every report is read, but there is no
fixed response or fix time. A confirmed vulnerability is fixed in a new release and published as
a GitHub security advisory, crediting the reporter unless they prefer otherwise.

## Supported versions

| Version            | Supported                                    |
| ------------------ | -------------------------------------------- |
| Latest 2.x release | yes                                          |
| 1.x                | no                                           |
| `main` branch      | best effort; fixes land here first           |

2.0.0 changes the package name, so it installs as a new app and 1.x cannot be updated to it in
place. Fixes therefore go to 2.x only; 1.x users should uninstall 1.x and install the latest
release. There are no backports. Until 2.0.0 is published, fixes land on `main`.

## Threat model

**What the app protects against.** The private key stays on the Tangem card; the app only sees
public keys and signatures, stores nothing on the phone (Android backup is disabled), sends no
analytics, and logs nothing in release builds. Before it loads balances, prepares a transfer, or
signs, it asks the RPC for `eth_chainId` and stops on a mismatch, and the signed transaction is
bound to that chain ID (EIP-155), so it is not valid on another chain. A prepared transfer is
bound to the chain and the card it was prepared for, only one transfer is prepared or signed at a
time, the pending nonce is checked again right before signing, amounts are converted exactly, and
the recovery ID is never guessed: a signature that does not recover the card's own public key is
not sent. The zero address and the built-in token contracts are refused as recipients. Gas prices
above a fixed cap per network (10 Gwei on Unichain, 500 Gwei on Sepolia) and gas limits above
1,000,000 are refused, whether they come from the RPC or from the gas editor. If the app cannot
tell whether a signed transaction reached the network, it says so, shows its hash, and does not
offer to send it again; the next transfer from that card on that network first looks the hash up.

**The card cannot check what it signs.** A Tangem card has no screen. It signs any 32-byte hash
the app gives it, and the hash does not show the recipient or the amount. The confirmation screen
in the app is the only place you see what will be signed. Besides transfers, the app can have the
card sign one other thing: the fixed signing-check message (an EIP-191 personal message with the
card's address and the time), which cannot be a transaction; it offers no free-text message
signing. So the app, and the phone it runs on, are what you trust. A tampered APK or a
compromised phone (malware with accessibility or root access, for example) can show you one
transfer and have the card sign another. Install only a release you have verified
([docs/verifying-releases.md](docs/verifying-releases.md)), and use a phone you trust.

**What a malicious or broken RPC endpoint can and cannot do.** The endpoints are fixed in the app
(`core/Chain.kt`) and use HTTPS with Android's normal certificate checks, without pinning. An
endpoint the app talks to can lie about balances, the nonce, the gas price and the gas estimate,
or refuse to broadcast. It cannot change the recipient or the amount, which come from your input,
and it cannot make the app sign for another chain: the chain ID is checked, and a mismatch stops
the app. It cannot push the fee above the gas caps. A lying endpoint can still make you pay up to
the cap as fee, so read the fee on the confirmation screen before you sign. The pending nonce is
compared with a second endpoint of the network, so one endpoint reporting a wrong nonce stops the
transfer; this does not help when both endpoints lie together, when only one endpoint can be
reached, or on a network with a single endpoint. Balances and gas estimates are not
cross-checked, so a lying endpoint can make a transfer fail. A broadcast goes to the next endpoint
when one refuses it, but if every endpoint of the network lies, they can report a transaction
that was sent as refused.

**What else is out of the app's hands.** A mistyped recipient: the EIP-55 checksum catches typos
only in mixed-case addresses. Token contract addresses and decimals are built in; a modified build
with a wrong address can send tokens to the wrong contract. The Tangem card, its firmware and the
Tangem SDK are trusted as they are. The app cannot tell a genuine Tangem card from a fake one:
the SDK's online check needs a Tangem server that the app is not set up to use, so the app runs
only the offline check, which shows that the card holds the key it reports, not that Tangem made
it; the SDK refuses a card that fails it ([details](docs/signing-design.md#card-attestation-is-offline)). Buy cards from Tangem or a
reseller it names, and check a second-hand card in the official Tangem app first: a fake card can
hold a wallet key someone else knows.

## Scope

In scope, for example:

- Anything that makes the app sign or send a transaction other than the one shown on the
  confirmation screen, or for another chain than the one selected.
- Bypassing the chain ID check, the nonce re-check, the amount precision check, the gas caps,
  the recipient checks, or the recovery ID check.
- The app reporting a transaction as not sent when it may have been sent.
- The app storing, logging (in release builds) or transmitting key material, signatures or
  personal data.
- Wrong built-in chain IDs, RPC endpoints or token contract addresses.
- This repository's release workflow, signing setup, dependencies and GitHub workflows (supply
  chain).

Out of scope:

- Vulnerabilities in the Tangem SDK, card firmware or the Tangem app: report them to
  [Tangem](https://tangem.com).
- Vulnerabilities in web3j or other dependencies that do not affect this app: report them
  upstream.
- Problems of the chains or RPC providers themselves.
- Attacks that need a phone that is already compromised, or physical access to an unlocked phone
  and the card.
- Debug builds logging transaction data: they are meant to.
