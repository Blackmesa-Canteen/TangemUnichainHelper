package io.github.blackmesacanteen.tangemunichainhelper.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import java.math.BigInteger
import java.time.Instant

/**
 * Tests for [SigningCheck]. Hashes and signatures are checked against web3j's own EIP-191
 * implementation (`Sign.getEthereumMessageHash`, `Sign.signPrefixedMessage`), not only against
 * this code.
 */
class SigningCheckTest {

    private val keyPair = ECKeyPair.create(
        BigInteger("4c0883a69102937d6231471b5dbb6204fe5129617082792ae468d01a3f362318", 16)
    )
    private val address = "0x" + Keys.getAddress(keyPair.publicKey)
    private val compressedKey: ByteArray =
        Sign.publicPointFromPrivate(keyPair.privateKey).getEncoded(true)

    private val otherKeyPair = ECKeyPair.create(BigInteger.valueOf(123456789L))
    private val otherAddress = "0x" + Keys.getAddress(otherKeyPair.publicKey)

    private val now = Instant.parse("2026-12-08T10:15:30.123456789Z")
    private val message = SigningCheck.buildMessage(address, now)

    /** What web3j's personal_sign produces: r || s || v with v = 27 or 28. */
    private fun web3jPersonalSign(message: String, keys: ECKeyPair): ByteArray {
        val sig = Sign.signPrefixedMessage(message.toByteArray(Charsets.UTF_8), keys)
        return sig.r + sig.s + sig.v
    }

    /** The app's path with a software key in place of the card: sign the hash, 64 bytes back. */
    private fun appSign(message: String, keys: ECKeyPair, expectedKey: ByteArray): ByteArray {
        val hash = SigningCheck.messageHash(message)
        val raw = Sign.signMessage(hash, keys, false)
        val (signature, recoveryId) = TransactionSigner.resolveSignature(hash, raw.r + raw.s, expectedKey)
        return SigningCheck.toPersonalSignature(signature, recoveryId)
    }

    @Test
    fun `message is three fixed lines with the address and the UTC time in whole seconds`() {
        assertEquals(
            "Signing test from Tangem Unichain Helper. This message authorises nothing.\n" +
                "Address: $address\n" +
                "Time: 2026-12-08T10:15:30Z",
            message
        )
        assertEquals(3, message.lines().size)
        assertEquals(SigningCheck.FIRST_LINE, message.lines()[0])
        assertTrue(message.all { it.code < 0x80 })
    }

    @Test
    fun `message rejects anything that is not an address`() {
        for (bad in listOf("", "0x1234", "hello\nworld", address + "\nTime: x", address.removePrefix("0x"))) {
            assertThrows(IllegalArgumentException::class.java) { SigningCheck.buildMessage(bad, now) }
        }
    }

    @Test
    fun `hash equals web3j getEthereumMessageHash`() {
        val samples = listOf(message, "", "a", "Grüße ✓ 😀", "x".repeat(1000))
        for (sample in samples) {
            assertArrayEquals(
                sample,
                Sign.getEthereumMessageHash(sample.toByteArray(Charsets.UTF_8)),
                SigningCheck.messageHash(sample)
            )
        }
    }

    @Test
    fun `pre-image starts with 0x19 0x45 and so cannot be a transaction pre-image`() {
        val preImage = SigningCheck.prefixedMessage(message)
        // EIP-191: 0x19, then version 0x45 ('E')
        assertEquals(0x19, preImage[0].toInt() and 0xff)
        assertEquals(0x45, preImage[1].toInt() and 0xff)
        // A legacy transaction pre-image is an RLP list: first byte >= 0xc0.
        assertTrue((preImage[0].toInt() and 0xff) < 0xc0)
        // A typed (EIP-2718) one is a type byte < 0x80 followed by an RLP list: second byte >= 0xc0.
        assertTrue((preImage[1].toInt() and 0xff) < 0xc0)
        val expectedPrefix = "\u0019Ethereum Signed Message:\n${message.toByteArray().size}"
        assertArrayEquals(
            expectedPrefix.toByteArray() + message.toByteArray(),
            preImage
        )
    }

    @Test
    fun `65-byte signature equals web3j signPrefixedMessage`() {
        for (i in 0 until 16) {
            val sample = SigningCheck.buildMessage(address, now.plusSeconds(i.toLong()))
            assertArrayEquals(web3jPersonalSign(sample, keyPair), appSign(sample, keyPair, compressedKey))
        }
    }

    @Test
    fun `signature verifies and recovers the signing address`() {
        val signature = appSign(message, keyPair, compressedKey)
        assertEquals(65, signature.size)
        assertEquals(address, SigningCheck.recoverAddress(message, signature))
        assertTrue(SigningCheck.verify(message, signature, address))
        assertTrue(SigningCheck.verify(message, signature, address.uppercase().replace("0X", "0x")))
        // A signature made by web3j verifies too
        assertTrue(SigningCheck.verify(message, web3jPersonalSign(message, keyPair), address))
    }

    @Test
    fun `wrong message, wrong address or damaged signature fails`() {
        val signature = appSign(message, keyPair, compressedKey)
        val otherMessage = SigningCheck.buildMessage(address, now.plusSeconds(1))

        assertFalse(SigningCheck.verify(otherMessage, signature, address))
        assertNotEquals(address, SigningCheck.recoverAddress(otherMessage, signature))
        assertFalse(SigningCheck.verify(message, signature, otherAddress))

        val flippedV = signature.copyOf().also { it[64] = (if (it[64] == 27.toByte()) 28 else 27).toByte() }
        assertFalse(SigningCheck.verify(message, flippedV, address))

        val badV = signature.copyOf().also { it[64] = 1 }
        assertFalse(SigningCheck.verify(message, badV, address))
        assertFalse(SigningCheck.verify(message, signature.copyOf(64), address))
    }

    @Test
    fun `card signature from another key is rejected before a signature is assembled`() {
        val hash = SigningCheck.messageHash(message)
        val raw = Sign.signMessage(hash, otherKeyPair, false)
        assertThrows(IllegalStateException::class.java) {
            TransactionSigner.resolveSignature(hash, raw.r + raw.s, compressedKey)
        }
    }

    @Test
    fun `toPersonalSignature checks its input`() {
        assertThrows(IllegalArgumentException::class.java) { SigningCheck.toPersonalSignature(ByteArray(65), 0) }
        assertThrows(IllegalArgumentException::class.java) { SigningCheck.toPersonalSignature(ByteArray(64), 2) }
        assertEquals(27.toByte(), SigningCheck.toPersonalSignature(ByteArray(64), 0)[64])
        assertEquals(28.toByte(), SigningCheck.toPersonalSignature(ByteArray(64), 1)[64])
    }
}
