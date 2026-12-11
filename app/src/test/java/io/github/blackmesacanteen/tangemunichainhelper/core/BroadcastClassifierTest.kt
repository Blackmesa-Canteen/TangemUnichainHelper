package io.github.blackmesacanteen.tangemunichainhelper.core

import io.github.blackmesacanteen.tangemunichainhelper.core.EndpointAnswer.Accepted
import io.github.blackmesacanteen.tangemunichainhelper.core.EndpointAnswer.RpcError
import io.github.blackmesacanteen.tangemunichainhelper.core.EndpointAnswer.TransportFailure
import io.github.blackmesacanteen.tangemunichainhelper.core.TransactionLookup.FAILED
import io.github.blackmesacanteen.tangemunichainhelper.core.TransactionLookup.FOUND
import io.github.blackmesacanteen.tangemunichainhelper.core.TransactionLookup.NOT_FOUND
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric

/**
 * Broadcast classification (BroadcastClassifier). Before it, a transport failure on one endpoint
 * followed by "already known" from the next was reported as a failed send with "try again".
 */
class BroadcastClassifierTest {

    private val hash = "0x33469b22e9f636356c4160a87eb19df52b7412e8eac32a4a55ffe88ea8350788"
    private val a = "https://a.example"
    private val b = "https://b.example"

    @Test
    fun `local hash is keccak256 of the signed bytes`() {
        assertEquals(
            "0xc5d2460186f7233c927e7db2dcc703c0e500b653ca82273b7bfad8045d85a470",
            BroadcastClassifier.localTxHash(ByteArray(0))
        )
        // The signed transaction of the EIP-155 example and its well-known hash
        val signed = Numeric.hexStringToByteArray(
            "0xf86c098504a817c800825208943535353535353535353535353535353535353535880de0b6b3a76400008025" +
                "a028ef61340bd939bc2195fe537567866003e1a15d3c71ff63e1590620aa636276" +
                "a067cbe9d8997f761aecb703304b3800ccf555c9f3dc64214b297fb1966a3b6d83"
        )
        assertEquals(hash, BroadcastClassifier.localTxHash(signed))
    }

    @Test
    fun `accepted is sent with the local hash, not the hash the node returned`() {
        val outcome = BroadcastClassifier.classify(hash, listOf(Accepted(a, "0xdeadbeef")), null)
        assertEquals(BroadcastOutcome.Sent(hash), outcome)
    }

    @Test
    fun `transport failure then already known is sent`() {
        // The double-payment case: endpoint a took it and timed out, endpoint b already had it
        val answers = listOf(TransportFailure(a, "timeout"), RpcError(b, "already known"))
        assertTrue(BroadcastClassifier.isSentWithoutLookup(answers))
        assertEquals(BroadcastOutcome.Sent(hash), BroadcastClassifier.classify(hash, answers, null))
    }

    @Test
    fun `already known is recognised in the wordings of common clients`() {
        listOf(
            "already known",
            "ALREADY_EXISTS: already known",
            "known transaction: 33469b22",
            "AlreadyKnown",
            "Transaction with the same hash was already imported."
        ).forEach { assertTrue(it, BroadcastClassifier.isAlreadyKnown(it)) }
        listOf("nonce too low", "insufficient funds for gas * price + value", "invalid sender")
            .forEach { assertFalse(it, BroadcastClassifier.isAlreadyKnown(it)) }
    }

    @Test
    fun `every endpoint refusing and the lookup finding nothing is rejected`() {
        val answers = listOf(RpcError(a, "insufficient funds"), RpcError(b, "nonce too low"))
        val outcome = BroadcastClassifier.classify(hash, answers, NOT_FOUND)
        assertEquals(BroadcastOutcome.Rejected(hash, "nonce too low"), outcome)
    }

    @Test
    fun `refused everywhere but found by the lookup is sent`() {
        val answers = listOf(RpcError(a, "nonce too low"), RpcError(b, "nonce too low"))
        assertEquals(BroadcastOutcome.Sent(hash), BroadcastClassifier.classify(hash, answers, FOUND))
    }

    @Test
    fun `a transport failure without the lookup finding it is unknown, never rejected`() {
        val answers = listOf(TransportFailure(a, "timeout"), RpcError(b, "nonce too low"))
        val outcome = BroadcastClassifier.classify(hash, answers, NOT_FOUND)
        assertTrue(outcome is BroadcastOutcome.Unknown)
        assertEquals(hash, outcome.txHash)

        val allDown = listOf(TransportFailure(a, "timeout"), TransportFailure(b, "connection reset"))
        assertTrue(BroadcastClassifier.classify(hash, allDown, NOT_FOUND) is BroadcastOutcome.Unknown)
        assertTrue(BroadcastClassifier.classify(hash, allDown, FAILED) is BroadcastOutcome.Unknown)
    }

    @Test
    fun `a transport failure found by the lookup is sent`() {
        val answers = listOf(TransportFailure(a, "timeout"), TransportFailure(b, "timeout"))
        assertEquals(BroadcastOutcome.Sent(hash), BroadcastClassifier.classify(hash, answers, FOUND))
    }

    @Test
    fun `refused everywhere but the lookup failing is unknown`() {
        val answers = listOf(RpcError(a, "nonce too low"), RpcError(b, "nonce too low"))
        assertTrue(BroadcastClassifier.classify(hash, answers, FAILED) is BroadcastOutcome.Unknown)
        // No lookup made, although one was needed: unknown, not rejected
        assertTrue(BroadcastClassifier.classify(hash, answers, null) is BroadcastOutcome.Unknown)
        // Nothing tried at all
        assertTrue(BroadcastClassifier.classify(hash, emptyList(), NOT_FOUND) is BroadcastOutcome.Unknown)
    }

    @Test
    fun `lookups combine to found, not found or failed`() {
        assertEquals(FOUND, BroadcastClassifier.combineLookups(listOf(FAILED, FOUND, NOT_FOUND)))
        assertEquals(NOT_FOUND, BroadcastClassifier.combineLookups(listOf(NOT_FOUND, NOT_FOUND)))
        assertEquals(FAILED, BroadcastClassifier.combineLookups(listOf(NOT_FOUND, FAILED)))
        assertEquals(FAILED, BroadcastClassifier.combineLookups(emptyList()))
    }
}
