package io.github.blackmesacanteen.tangemunichainhelper.core

import com.tangem.common.card.CardWallet
import com.tangem.common.card.EllipticCurve
import com.tangem.common.core.TangemError
import com.tangem.common.core.TangemSdkError

/**
 * Decisions about a card scan that need no card, NFC or Android, kept out of the SDK callback in
 * [TangemManager.scanCard] so they can be unit tested (`ScannedCardTest`).
 *
 * Evidence (Tangem SDK source at upstream commit 873e4db, see docs/signing-design.md):
 * - `CardWallet.publicKey` is `ByteArray?` (`tangem-sdk-core/.../common/card/CardWallet.kt:18`); the
 *   card may omit it (`WalletDeserializer.kt:59` uses `decodeOptional`), and `ScanTask` derives no
 *   keys for such a wallet (`ScanTask.kt:89`).
 * - `Card.assertWalletsAccess()` returns `WalletUnavailableBackupRequired` for a COS 8.59+ card that
 *   requires a backup and has none (`Card.kt:148-160`); `ScanTask` then derives nothing
 *   (`ScanTask.kt:73-76`).
 * - A card that fails the card key challenge ends the scan with `CardVerificationFailed`
 *   (`AttestCardKeyCommand.kt:84-88`, `AttestationTask.kt:59-67`), whose `customMessage` is only
 *   its code, "40011" (`TangemError.kt:29`, `:125`).
 */
object ScannedCard {

    const val NO_ETHEREUM_WALLET_MESSAGE = "No Ethereum wallet found on card"

    const val NO_ETHEREUM_PUBLIC_KEY_MESSAGE =
        "The card did not return the public key of its Ethereum wallet. " +
            "Check the card in the official Tangem app."

    /** The backup is the card's own (to a second Tangem card); this app stores nothing. */
    const val CARD_NEEDS_BACKUP_MESSAGE =
        "This card requires a backup before its wallets can be used."

    const val CARD_KEY_FAILED_MESSAGE =
        "This card could not prove that it holds its own card key. Do not use it."

    /**
     * Returns the wallet whose master public key the app signs with: the first secp256k1 wallet
     * that has a public key. Fails if the SDK reports the wallets as unavailable
     * ([walletsAccessError], from `Card.assertWalletsAccess()`), if there is no secp256k1 wallet,
     * or if no secp256k1 wallet has a public key.
     */
    fun selectEthereumWallet(
        wallets: List<CardWallet>,
        walletsAccessError: TangemError? = null
    ): Result<CardWallet> {
        if (walletsAccessError != null) {
            return Result.failure(Exception(CARD_NEEDS_BACKUP_MESSAGE))
        }
        val secp256k1Wallets = wallets.filter { it.curve == EllipticCurve.Secp256k1 }
        if (secp256k1Wallets.isEmpty()) {
            return Result.failure(Exception(NO_ETHEREUM_WALLET_MESSAGE))
        }
        val wallet = secp256k1Wallets.firstOrNull { it.publicKey != null }
            ?: return Result.failure(Exception(NO_ETHEREUM_PUBLIC_KEY_MESSAGE))
        return Result.success(wallet)
    }

    /** The message for a scan that the SDK itself ended with [error]. */
    fun scanFailureMessage(error: TangemError): String =
        when (error) {
            is TangemSdkError.UserCancelled -> "User cancelled card scan"
            is TangemSdkError.CardVerificationFailed -> CARD_KEY_FAILED_MESSAGE
            else -> "Card scan failed: ${error.customMessage}"
        }
}
