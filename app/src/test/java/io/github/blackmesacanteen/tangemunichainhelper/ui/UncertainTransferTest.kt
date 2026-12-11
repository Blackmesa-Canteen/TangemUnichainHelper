package io.github.blackmesacanteen.tangemunichainhelper.ui

import io.github.blackmesacanteen.tangemunichainhelper.core.Chain
import io.github.blackmesacanteen.tangemunichainhelper.core.TransactionLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/** What prepareTransfer does after a broadcast whose outcome was unknown (UncertainTransfers.decide). */
class UncertainTransferTest {

    private val hash = "0x33469b22e9f636356c4160a87eb19df52b7412e8eac32a4a55ffe88ea8350788"
    private val sender = "0x742d35Cc6634C0532925a3b844Bc454e4438f44e"
    private val uncertain = UncertainTransfer(hash, BigInteger.valueOf(7), sender, Chain.Unichain)

    @Test
    fun `applies only to the same sender and chain`() {
        assertTrue(uncertain.appliesTo(sender.lowercase(), Chain.Unichain))
        assertFalse(uncertain.appliesTo(sender, Chain.Sepolia))
        assertFalse(uncertain.appliesTo("0x0000000000000000000000000000000000000001", Chain.Unichain))
    }

    @Test
    fun `found means it was sent - refuse with hash and link, then forget it`() {
        val decision = UncertainTransfers.decide(uncertain, TransactionLookup.FOUND, BigInteger.valueOf(8))
        decision as UncertainTransferDecision.Refuse
        assertTrue(decision.forget)
        assertTrue(decision.message.startsWith(UncertainTransfers.PREVIOUS_SENT_PREFIX))
        assertTrue(decision.message.contains(hash))
        assertTrue(decision.message.contains("https://uniscan.xyz/tx/$hash"))
    }

    @Test
    fun `not found with the nonce unused means it was dropped - proceed and forget`() {
        assertEquals(
            UncertainTransferDecision.ProceedAndForget,
            UncertainTransfers.decide(uncertain, TransactionLookup.NOT_FOUND, BigInteger.valueOf(7))
        )
    }

    @Test
    fun `not found but the nonce moved on - refuse and keep it`() {
        val decision = UncertainTransfers.decide(uncertain, TransactionLookup.NOT_FOUND, BigInteger.valueOf(8))
        decision as UncertainTransferDecision.Refuse
        assertFalse(decision.forget)
        assertTrue(decision.message.startsWith(UncertainTransfers.STATUS_UNKNOWN_PREFIX))
        assertTrue(decision.message.contains("https://uniscan.xyz/tx/$hash"))
    }

    @Test
    fun `lookup failure or a lower nonce - refuse and keep it`() {
        listOf(
            UncertainTransfers.decide(uncertain, TransactionLookup.FAILED, BigInteger.valueOf(7)),
            UncertainTransfers.decide(uncertain, TransactionLookup.NOT_FOUND, BigInteger.valueOf(6))
        ).forEach { decision ->
            decision as UncertainTransferDecision.Refuse
            assertFalse(decision.forget)
            assertTrue(decision.message.startsWith(UncertainTransfers.STATUS_UNKNOWN_PREFIX))
        }
    }

    @Test
    fun `the unknown-status message is not retryable and does not say try again`() {
        val info = ErrorInfo.fromMessage(UncertainTransfers.statusUnknownMessage(hash, Chain.Unichain.txExplorerUrl(hash)))
        assertEquals("Transaction Status Unknown", info.title)
        assertFalse(info.isRetryable)
        assertTrue(info.message.contains(hash))
        assertFalse(info.suggestion!!.contains("try again", ignoreCase = true))

        val sent = ErrorInfo.fromMessage(UncertainTransfers.previousSentMessage(hash, Chain.Unichain.txExplorerUrl(hash)))
        assertEquals("Previous Transfer Sent", sent.title)
        assertFalse(sent.isRetryable)
    }
}
