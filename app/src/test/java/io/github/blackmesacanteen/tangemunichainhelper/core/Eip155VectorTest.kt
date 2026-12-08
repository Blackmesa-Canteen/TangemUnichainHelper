package io.github.blackmesacanteen.tangemunichainhelper.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionEncoder
import org.web3j.utils.Numeric
import java.math.BigInteger

/**
 * Pins the legacy-transaction signing path against the published example in EIP-155
 * (https://eips.ethereum.org/EIPS/eip-155#example), so that a library upgrade that changes
 * RLP encoding, the EIP-155 signing hash, signature encoding or public key recovery fails here
 * instead of on a real card.
 *
 * It exercises the same calls the app makes: TransactionEncoder.encode(rawTx, chainId) +
 * Hash.sha3 (Web3Manager.getTransactionHashForTangemSigning), TransactionSigner.findRecoveryId
 * and TransactionSigner.encodeSignedTransaction.
 */
class Eip155VectorTest {

    // Transaction from the EIP-155 example: nonce = 9, gasprice = 20 * 10**9, startgas = 21000,
    // to = 0x3535...35, value = 10**18, data = '', chainId = 1
    private val rawTransaction = RawTransaction.createEtherTransaction(
        BigInteger.valueOf(9),
        BigInteger.valueOf(20_000_000_000),
        BigInteger.valueOf(21_000),
        "0x3535353535353535353535353535353535353535",
        BigInteger.valueOf(1_000_000_000_000_000_000)
    )
    private val chainId = 1L

    private val expectedSigningData =
        "0xec098504a817c800825208943535353535353535353535353535353535353535880de0b6b3a764000080018080"
    private val expectedSigningHash =
        "0xdaf5a779ae972f972197303d7b574746c7ef83eadac0f2791ad23db92e4c8e53"
    private val privateKey =
        BigInteger("4646464646464646464646464646464646464646464646464646464646464646", 16)
    private val r =
        BigInteger("18515461264373351373200002665853028612451056578545711640558177340181847433846")
    private val s =
        BigInteger("46948507304638947509940763649030358759909902576025900602547168820602576006531")
    private val expectedSignedTransaction =
        "0xf86c098504a817c800825208943535353535353535353535353535353535353535880de0b6b3a76400008025" +
            "a028ef61340bd939bc2195fe537567866003e1a15d3c71ff63e1590620aa636276" +
            "a067cbe9d8997f761aecb703304b3800ccf555c9f3dc64214b297fb1966a3b6d83"

    @Test
    fun `EIP-155 signing data and signing hash match the published example`() {
        val signingData = TransactionEncoder.encode(rawTransaction, chainId)
        assertEquals(expectedSigningData, Numeric.toHexString(signingData))

        val signingHash = Hash.sha3(signingData)
        assertEquals(expectedSigningHash, Numeric.toHexString(signingHash))
    }

    @Test
    fun `recovery id and signed transaction match the published example`() {
        // 64-byte r || s, the format the Tangem card returns
        val signature = Numeric.toBytesPadded(r, 32) + Numeric.toBytesPadded(s, 32)
        val publicKey = Numeric.toBytesPadded(ECKeyPair.create(privateKey).publicKey, 64)
        assertEquals(
            "9d8a62f656a8d1615c1294fd71e9cfb3e4855a4f",
            Keys.getAddress(Numeric.toHexStringNoPrefix(publicKey))
        )

        val signingHash = Numeric.hexStringToByteArray(expectedSigningHash)
        // v = 37 = chainId * 2 + 35 + recoveryId  =>  recoveryId = 0
        val recoveryId = TransactionSigner.findRecoveryId(signingHash, signature, publicKey)
        assertEquals(0, recoveryId)

        val signed = TransactionSigner.encodeSignedTransaction(rawTransaction, signature, recoveryId, chainId)
        assertArrayEquals(Numeric.hexStringToByteArray(expectedSignedTransaction), signed)
    }
}
