package io.github.blackmesacanteen.tangemunichainhelper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.Sign
import org.web3j.crypto.SignedRawTransaction
import org.web3j.crypto.TransactionDecoder
import org.web3j.crypto.TransactionEncoder
import org.web3j.utils.Numeric
import java.math.BigInteger

/**
 * Recovery-ID tests with a real secp256k1 key, plus the failure branches of
 * [TransactionSigner.findRecoveryId]. The existing [TransactionSignerTest] is left unchanged.
 */
class TransactionSignerRecoveryTest {

    private val keyPair = ECKeyPair.create(
        BigInteger("4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318", 16)
    )
    private val address = "0x" + Keys.getAddress(keyPair.publicKey)

    private val compressedKey: ByteArray =
        Sign.publicPointFromPrivate(keyPair.privateKey).getEncoded(true)
    private val uncompressedKey65: ByteArray =
        Sign.publicPointFromPrivate(keyPair.privateKey).getEncoded(false)
    private val uncompressedKey64: ByteArray = uncompressedKey65.copyOfRange(1, 65)

    private fun signHash(hash: ByteArray): Pair<ByteArray, Int> {
        val sig = Sign.signMessage(hash, keyPair, false)
        return (sig.r + sig.s) to (sig.v[0].toInt() - 27)
    }

    @Test
    fun `findRecoveryId finds the right id for every supported key format`() {
        for (i in 0 until 8) {
            val hash = Hash.sha3(byteArrayOf(i.toByte(), 0x42))
            val (signature, expectedId) = signHash(hash)

            assertEquals(expectedId, TransactionSigner.findRecoveryId(hash, signature, compressedKey))
            assertEquals(expectedId, TransactionSigner.findRecoveryId(hash, signature, uncompressedKey65))
            assertEquals(expectedId, TransactionSigner.findRecoveryId(hash, signature, uncompressedKey64))
        }
    }

    @Test
    fun `signed transaction decodes to the card address on the configured chain`() {
        val chainId = Chain.Unichain.chainId
        val raw = RawTransaction.createEtherTransaction(
            BigInteger.valueOf(7),
            BigInteger.valueOf(1_000_000),
            BigInteger.valueOf(21_000),
            "0x742d35cc6634c0532925a3b844bc454e4438f44e",
            BigInteger.valueOf(123_456_789)
        )
        // Same hashing as Web3Manager.getTransactionHashForTangemSigning
        val hash = Hash.sha3(TransactionEncoder.encode(raw, chainId))
        val (signature, _) = signHash(hash)

        val recoveryId = TransactionSigner.findRecoveryId(hash, signature, compressedKey)
        val encoded = TransactionSigner.encodeSignedTransaction(raw, signature, recoveryId, chainId)

        val decoded = TransactionDecoder.decode(Numeric.toHexString(encoded)) as SignedRawTransaction
        assertEquals(address, decoded.from)
        assertEquals(chainId, decoded.chainId)
        assertEquals(raw.to, decoded.to)
        assertEquals(raw.value, decoded.value)
        assertEquals(raw.nonce, decoded.nonce)
    }

    @Test
    fun `findRecoveryId throws when the compressed key cannot be decompressed`() {
        val hash = Hash.sha3(byteArrayOf(1))
        val (signature, _) = signHash(hash)
        // x = 2^256 - 1 is larger than the field prime, so this is not a point on secp256k1
        val invalidCompressed = byteArrayOf(0x02) + ByteArray(32) { 0xFF.toByte() }

        val e = assertThrows(IllegalStateException::class.java) {
            TransactionSigner.findRecoveryId(hash, signature, invalidCompressed)
        }
        assertTrue(e.message!!.contains("decompress"))
    }

    @Test
    fun `findRecoveryId throws for a compressed key with an invalid prefix`() {
        val hash = Hash.sha3(byteArrayOf(2))
        val (signature, _) = signHash(hash)
        val badPrefix = compressedKey.copyOf().also { it[0] = 0x05 }

        assertThrows(IllegalStateException::class.java) {
            TransactionSigner.findRecoveryId(hash, signature, badPrefix)
        }
    }

    @Test
    fun `findRecoveryId throws for unexpected key sizes instead of returning 0`() {
        val hash = Hash.sha3(byteArrayOf(3))
        val (signature, _) = signHash(hash)

        for (size in listOf(0, 20, 32, 63, 66)) {
            val e = assertThrows("size $size", IllegalStateException::class.java) {
                TransactionSigner.findRecoveryId(hash, signature, ByteArray(size) { 0x04 })
            }
            assertTrue(e.message!!.contains("size"))
        }
    }
}
