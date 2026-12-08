package io.github.blackmesacanteen.tangemunichainhelper.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.crypto.ECDSASignature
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
 * Tests for [TransactionSigner.resolveSignature], the workaround for the Tangem SDK
 * `Secp256k1.normalize` padding bug.
 */
class TransactionSignerResolveTest {

    private val n: BigInteger = Sign.CURVE_PARAMS.n
    private val chainId = Chain.Unichain.chainId

    private val keyPair = ECKeyPair.create(
        BigInteger("4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318", 16)
    )
    private val compressedKey: ByteArray =
        Sign.publicPointFromPrivate(keyPair.privateKey).getEncoded(true)

    private val otherKeyPair = ECKeyPair.create(BigInteger.valueOf(123456789L))
    private val otherCompressedKey: ByteArray =
        Sign.publicPointFromPrivate(otherKeyPair.privateKey).getEncoded(true)

    private fun rawTx(nonce: Long) = RawTransaction.createEtherTransaction(
        BigInteger.valueOf(nonce),
        BigInteger.valueOf(1_000_000),
        BigInteger.valueOf(21_000),
        "0x742d35cc6634c0532925a3b844bc454e4438f44e",
        BigInteger.valueOf(42)
    )

    private fun hashOf(raw: RawTransaction) = Hash.sha3(TransactionEncoder.encode(raw, chainId))

    /**
     * What the SDK returns when the card produced the high-S form r || (n - s):
     * Secp256k1.normalize computes x = n - (n - s) = s and does, literally,
     * System.arraycopy(x.toByteArray(), 0, signature, 32, x.toByteArray().size).
     */
    private fun sdkNormalizeOfHighS(r: BigInteger, lowS: BigInteger): ByteArray {
        val signature = Numeric.toBytesPadded(r, 32) + Numeric.toBytesPadded(n.subtract(lowS), 32)
        val xBytes = lowS.toByteArray()
        System.arraycopy(xBytes, 0, signature, 32, xBytes.size)
        return signature
    }

    private fun decodeFrom(raw: RawTransaction, signature: ByteArray, recoveryId: Int): SignedRawTransaction {
        val encoded = TransactionSigner.encodeSignedTransaction(raw, signature, recoveryId, chainId)
        return TransactionDecoder.decode(Numeric.toHexString(encoded)) as SignedRawTransaction
    }

    @Test
    fun `real signature whose s is 31 bytes is repaired after the SDK padding bug`() {
        // Deterministic (RFC 6979) signatures: find one whose low s has toByteArray() < 32 bytes
        var found: Triple<RawTransaction, ByteArray, Sign.SignatureData>? = null
        for (nonce in 0L until 5000L) {
            val raw = rawTx(nonce)
            val hash = hashOf(raw)
            val sig = Sign.signMessage(hash, keyPair, false)
            if (BigInteger(1, sig.s).toByteArray().size < 32) {
                found = Triple(raw, hash, sig)
                break
            }
        }
        assertNotNull("no short-s signature found in 5000 tries", found)
        val (raw, hash, sig) = found!!
        val r = BigInteger(1, sig.r)
        val s = BigInteger(1, sig.s)
        assertEquals(31, s.toByteArray().size)

        val corrupted = sdkNormalizeOfHighS(r, s)
        assertThrows(IllegalStateException::class.java) {
            TransactionSigner.findRecoveryId(hash, corrupted, compressedKey)
        }

        val (resolved, recoveryId) = TransactionSigner.resolveSignature(hash, corrupted, compressedKey)
        assertArrayEquals(sig.r + sig.s, resolved)
        assertEquals(sig.v[0] - 27, recoveryId)

        val decoded = decodeFrom(raw, resolved, recoveryId)
        assertEquals("0x" + Keys.getAddress(keyPair.publicKey), decoded.from)
        assertEquals(chainId, decoded.chainId)
    }

    @Test
    fun `real signature whose s is 30 bytes is repaired after the SDK padding bug`() {
        // Found once by searching nonces 0..; RFC 6979 signing is deterministic, so this is stable.
        val raw = rawTx(162431)
        val hash = hashOf(raw)
        val sig = Sign.signMessage(hash, keyPair, false)
        val s = BigInteger(1, sig.s)
        assertEquals(30, s.toByteArray().size)

        val corrupted = sdkNormalizeOfHighS(BigInteger(1, sig.r), s)
        assertThrows(IllegalStateException::class.java) {
            TransactionSigner.findRecoveryId(hash, corrupted, compressedKey)
        }

        val (resolved, recoveryId) = TransactionSigner.resolveSignature(hash, corrupted, compressedKey)
        assertArrayEquals(sig.r + sig.s, resolved)
        assertEquals(sig.v[0] - 27, recoveryId)
        assertEquals("0x" + Keys.getAddress(keyPair.publicKey), decodeFrom(raw, resolved, recoveryId).from)
    }

    /**
     * Shorter s values (L <= 29, 1 in 2^24 signatures or rarer) are too rare to find by signing.
     * Instead take a real r, pick s of the wanted length, and recover the public key for which
     * (r, s) is a valid signature of the hash. The signature is then genuinely valid for that key.
     */
    @Test
    fun `synthetic valid signatures with shorter s are repaired`() {
        val raw = rawTx(7)
        val hash = hashOf(raw)
        val r = BigInteger(1, Sign.signMessage(hash, keyPair, false).r)

        for (len in listOf(30, 29, 20, 2, 1)) {
            val s = BigInteger(1, ByteArray(len) { (0x11 + it).toByte() })
            assertEquals(len, s.toByteArray().size)

            val (recId, publicKey) = (0..1).firstNotNullOf { id ->
                Sign.recoverFromSignature(id, ECDSASignature(r, s), hash)?.let { id to it }
            }
            val expectedKey = Numeric.toBytesPadded(publicKey, 64)

            val corrupted = sdkNormalizeOfHighS(r, s)
            assertThrows(IllegalStateException::class.java) {
                TransactionSigner.findRecoveryId(hash, corrupted, expectedKey)
            }

            val (resolved, recoveryId) = TransactionSigner.resolveSignature(hash, corrupted, expectedKey)
            assertArrayEquals("L=$len", Numeric.toBytesPadded(r, 32) + Numeric.toBytesPadded(s, 32), resolved)
            assertEquals("L=$len", recId, recoveryId)
            assertEquals("L=$len", "0x" + Keys.getAddress(publicKey), decodeFrom(raw, resolved, recoveryId).from)
        }
    }

    @Test
    fun `normal signature comes back as the identical array with the same id`() {
        for (nonce in 0L until 10L) {
            val hash = hashOf(rawTx(nonce))
            val sig = Sign.signMessage(hash, keyPair, false)
            val signature = sig.r + sig.s

            val expectedId = TransactionSigner.findRecoveryId(hash, signature, compressedKey)
            val (resolved, recoveryId) = TransactionSigner.resolveSignature(hash, signature, compressedKey)

            assertSame(signature, resolved)
            assertEquals(expectedId, recoveryId)
        }
    }

    @Test
    fun `signature from a different key still throws`() {
        val hash = hashOf(rawTx(1))
        val sig = Sign.signMessage(hash, otherKeyPair, false)

        val e = assertThrows(IllegalStateException::class.java) {
            TransactionSigner.resolveSignature(hash, sig.r + sig.s, compressedKey)
        }
        assertTrue(e.message!!.contains("Could not determine correct recovery ID"))
    }

    @Test
    fun `corrupted signature from a different key still throws`() {
        val raw = rawTx(7)
        val hash = hashOf(raw)
        val r = BigInteger(1, Sign.signMessage(hash, keyPair, false).r)
        val s = BigInteger(1, ByteArray(30) { (0x11 + it).toByte() })
        val corrupted = sdkNormalizeOfHighS(r, s)

        // The repair candidate exists, but it does not recover this key
        assertTrue(TransactionSigner.unpaddedLowSCandidates(corrupted).isNotEmpty())
        assertThrows(IllegalStateException::class.java) {
            TransactionSigner.resolveSignature(hash, corrupted, otherCompressedKey)
        }
    }

    @Test
    fun `bad key sizes and undecompressable keys throw the same error as findRecoveryId`() {
        val hash = hashOf(rawTx(2))
        val sig = Sign.signMessage(hash, keyPair, false)
        val signature = sig.r + sig.s
        val badKeys = listOf(
            ByteArray(20) { 0x04 },
            ByteArray(66) { 0x04 },
            byteArrayOf(0x02) + ByteArray(32) { 0xFF.toByte() } // not on the curve
        )
        for (key in badKeys) {
            val direct = assertThrows(IllegalStateException::class.java) {
                TransactionSigner.findRecoveryId(hash, signature, key)
            }
            val resolved = assertThrows(IllegalStateException::class.java) {
                TransactionSigner.resolveSignature(hash, signature, key)
            }
            assertEquals(direct.message, resolved.message)
        }
    }

    @Test
    fun `no repair candidates for an ordinary full-length s`() {
        var checked = 0
        for (nonce in 0L until 20L) {
            val sig = Sign.signMessage(hashOf(rawTx(nonce)), keyPair, false)
            if (BigInteger(1, sig.s).toByteArray().size != 32) continue
            assertTrue(TransactionSigner.unpaddedLowSCandidates(sig.r + sig.s).isEmpty())
            checked++
        }
        assertTrue(checked > 0)
    }
}
