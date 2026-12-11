package io.github.blackmesacanteen.tangemunichainhelper.core

import com.tangem.common.card.CardWallet
import com.tangem.common.card.EllipticCurve
import com.tangem.common.core.TangemSdkError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [ScannedCard]. The wallets are built with the `CardWallet` constructor of Tangem SDK
 * commit 873e4db (`tangem-sdk-core/src/main/java/com/tangem/common/card/CardWallet.kt:11-77`),
 * where `publicKey` is `ByteArray?`.
 */
class ScannedCardTest {

    private fun wallet(
        publicKey: ByteArray?,
        curve: EllipticCurve = EllipticCurve.Secp256k1,
        index: Int = 0
    ): CardWallet = CardWallet(
        publicKey = publicKey,
        chainCode = null,
        proof = null,
        curve = curve,
        settings = CardWallet.Settings(isPermanent = false),
        totalSignedHashes = null,
        remainingSignatures = null,
        index = index,
        isImported = false,
        hasBackup = false,
        status = CardWallet.Status.Loaded,
        derivedKeys = emptyMap()
    )

    private val keyA = ByteArray(33) { 0x02 }
    private val keyB = ByteArray(33) { 0x03 }

    private fun failureMessage(result: Result<CardWallet>): String? {
        assertTrue("expected a failure", result.isFailure)
        return result.exceptionOrNull()?.message
    }

    @Test
    fun `selects the secp256k1 wallet with its public key`() {
        val ethWallet = wallet(publicKey = keyA)
        val result = ScannedCard.selectEthereumWallet(listOf(ethWallet))

        assertSame(ethWallet, result.getOrThrow())
        assertTrue(result.getOrThrow().publicKey!!.contentEquals(keyA))
    }

    @Test
    fun `skips other curves`() {
        val edWallet = wallet(publicKey = keyB, curve = EllipticCurve.Ed25519, index = 0)
        val ethWallet = wallet(publicKey = keyA, index = 1)

        assertSame(ethWallet, ScannedCard.selectEthereumWallet(listOf(edWallet, ethWallet)).getOrThrow())
    }

    @Test
    fun `a secp256k1 wallet without a public key is refused with a clear message`() {
        val result = ScannedCard.selectEthereumWallet(listOf(wallet(publicKey = null)))

        assertEquals(ScannedCard.NO_ETHEREUM_PUBLIC_KEY_MESSAGE, failureMessage(result))
    }

    @Test
    fun `a card without a secp256k1 wallet is refused`() {
        val result = ScannedCard.selectEthereumWallet(
            listOf(wallet(publicKey = keyB, curve = EllipticCurve.Ed25519))
        )

        assertEquals(ScannedCard.NO_ETHEREUM_WALLET_MESSAGE, failureMessage(result))
    }

    @Test
    fun `a card without wallets is refused`() {
        assertEquals(
            ScannedCard.NO_ETHEREUM_WALLET_MESSAGE,
            failureMessage(ScannedCard.selectEthereumWallet(emptyList()))
        )
    }

    @Test
    fun `a secp256k1 wallet without a key is skipped for the next usable one`() {
        val noKey = wallet(publicKey = null, index = 0)
        val usable = wallet(publicKey = keyA, index = 1)
        val later = wallet(publicKey = keyB, index = 2)

        val selected = ScannedCard.selectEthereumWallet(listOf(noKey, usable, later)).getOrThrow()

        assertSame(usable, selected)
        assertEquals(1, selected.index)
    }

    @Test
    fun `a card that requires a backup is refused even if a key is present`() {
        val result = ScannedCard.selectEthereumWallet(
            wallets = listOf(wallet(publicKey = keyA)),
            walletsAccessError = TangemSdkError.WalletUnavailableBackupRequired()
        )

        assertEquals(ScannedCard.CARD_NEEDS_BACKUP_MESSAGE, failureMessage(result))
    }

    @Test
    fun `a failed card key check gets the do not use message`() {
        assertEquals(
            ScannedCard.CARD_KEY_FAILED_MESSAGE,
            ScannedCard.scanFailureMessage(TangemSdkError.CardVerificationFailed())
        )
        assertTrue(ScannedCard.CARD_KEY_FAILED_MESSAGE.contains("Do not use it"))
    }

    @Test
    fun `a cancelled scan keeps its message`() {
        assertEquals(
            "User cancelled card scan",
            ScannedCard.scanFailureMessage(TangemSdkError.UserCancelled())
        )
    }

    @Test
    fun `other SDK errors keep the generic message with the SDK text`() {
        val error = TangemSdkError.Busy()

        assertEquals("Card scan failed: ${error.customMessage}", ScannedCard.scanFailureMessage(error))
    }
}
