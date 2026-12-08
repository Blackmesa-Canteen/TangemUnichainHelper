package io.github.blackmesacanteen.tangemunichainhelper.core

import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * The card signing check: the card signs a fixed, app-generated EIP-191 personal message, and the
 * app verifies the signature locally. Nothing is sent and no funds or network are needed.
 *
 * Only the message built by [buildMessage] is ever signed. Free text is deliberately not offered:
 * a personal_sign signature over arbitrary text can log in to or authorise things on other
 * services.
 *
 * Why the signed hash can never be a transaction: the pre-image starts with the bytes 0x19 0x45
 * ("\x19E", EIP-191 version 0x45). A legacy transaction's signing pre-image is an RLP list, whose
 * first byte is 0xc0 or above. A typed (EIP-2718) transaction's pre-image is a type byte below
 * 0x80 followed by an RLP list, so its second byte is 0xc0 or above. Neither can start with
 * 0x19 0x45, so (short of a keccak256 collision) this hash is not the hash of any transaction.
 */
object SigningCheck {

    const val FIRST_LINE = "Signing test from Tangem Unichain Helper. This message authorises nothing."

    private const val PREFIX = "\u0019Ethereum Signed Message:\n"

    /**
     * The message the card signs: three lines, [FIRST_LINE], the card's address and the given
     * time in UTC, ISO-8601, whole seconds. Example:
     *
     * ```
     * Signing test from Tangem Unichain Helper. This message authorises nothing.
     * Address: 0x2c7536e3605d9c16a7a3d7b1898e529396a65c23
     * Time: 2026-12-08T10:15:30Z
     * ```
     */
    fun buildMessage(address: String, now: Instant): String {
        require(AddressUtils.isValidAddressFormat(address)) { "Invalid address: $address" }
        val time = DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(ChronoUnit.SECONDS))
        return "$FIRST_LINE\nAddress: $address\nTime: $time"
    }

    /** "\x19Ethereum Signed Message:\n" + byte length in decimal + the UTF-8 message bytes. */
    internal fun prefixedMessage(message: String): ByteArray {
        val bytes = message.toByteArray(Charsets.UTF_8)
        return (PREFIX + bytes.size).toByteArray(Charsets.UTF_8) + bytes
    }

    /** The EIP-191 hash the card signs: keccak256 of [prefixedMessage]. */
    fun messageHash(message: String): ByteArray = Hash.sha3(prefixedMessage(message))

    /**
     * The 65-byte personal_sign signature r || s || v, with v = 27 + recoveryId, from the 64-byte
     * card signature and the recovery ID found by [TransactionSigner.resolveSignature].
     */
    fun toPersonalSignature(signature: ByteArray, recoveryId: Int): ByteArray {
        require(signature.size == 64) { "Expected 64-byte signature, got ${signature.size}" }
        require(recoveryId == 0 || recoveryId == 1) { "Recovery ID must be 0 or 1, got $recoveryId" }
        return signature + (27 + recoveryId).toByte()
    }

    /**
     * The address (0x, lowercase) that signed [message], recovered from a 65-byte personal_sign
     * signature. Throws if the signature is malformed or no key can be recovered.
     */
    fun recoverAddress(message: String, signature: ByteArray): String {
        require(signature.size == 65) { "Expected 65-byte signature, got ${signature.size}" }
        val v = signature[64]
        require(v == 27.toByte() || v == 28.toByte()) { "v must be 27 or 28, got $v" }
        val signatureData = Sign.SignatureData(
            v,
            signature.copyOfRange(0, 32),
            signature.copyOfRange(32, 64)
        )
        val publicKey = Sign.signedMessageHashToKey(messageHash(message), signatureData)
        return "0x" + Keys.getAddress(publicKey)
    }

    /** True if [signature] over [message] recovers [expectedAddress] (case-insensitive). */
    fun verify(message: String, signature: ByteArray, expectedAddress: String): Boolean =
        runCatching { recoverAddress(message, signature) }
            .map { it.equals(expectedAddress, ignoreCase = true) }
            .getOrDefault(false)
}
